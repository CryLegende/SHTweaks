package org.Cry_Legende.sHTweaks.modules;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.world.WorldLoadEvent;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dans les régions WorldGuard listées, un bloc posé n'est pas consommé : il disparaît après {@code delay} secondes,
 * sans drop, avec un hologramme de compte à rebours, et ce qu'il y avait à sa place revient (herbe, neige, eau, dalle du
 * décor...), même si le bloc posé a changé entre-temps (glace fondue, cuivre oxydé). Les blocs de {@code blacklist} ne
 * peuvent pas être posés, ni, sauf {@code falling-blocks}, ceux qui tombent : un bloc tombé n'est plus à l'endroit suivi
 * et resterait pour toujours.
 * <p>
 * Les blocs encore en place à l'arrêt (ou au rechargement) sont retirés tout de suite ; ceux qu'un arrêt brutal a
 * laissés, notés dans tempblocks.yml, le sont au démarrage suivant. Les poses arrivent de plusieurs fils de région :
 * chaque bloc a sa tâche sur le fil de sa région, la liste des blocs est concurrente et le fichier s'écrit hors des
 * fils de jeu, d'un seul coup pour plusieurs changements rapprochés.
 */
final class EssentialsTempBlocks extends EssentialsFeature {

    /** Fichier des blocs en attente, dans le dossier du plugin. */
    static final String DATA = "tempblocks.yml";

    /** Réglages de la section, remplacés d'un bloc. */
    private record Settings(int delay, String format, double height, Color background, boolean shadow, boolean seeThrough,
                            Map<String, Set<String>> regions, Set<Material> blacklist, boolean fallingBlocks) {
    }

    /** Un bloc posé en attente de disparition. */
    private static final class Pending {
        final Block block;
        final String key;
        /** Ce qu'il y avait à cet endroit avant la pose. */
        final BlockData before;
        volatile TextDisplay hologram;
        volatile ScheduledTask countdown;
        int timeLeft;

        Pending(Block block, String key, BlockData before, int timeLeft) {
            this.block = block;
            this.key = key;
            this.before = before;
            this.timeLeft = timeLeft;
        }
    }

    /** Un bloc laissé par un arrêt brutal, tel que le fichier le décrit. */
    private record Left(String world, int x, int y, int z, String before) {
    }

    private volatile Settings settings;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    /** Blocs laissés dans un monde qui n'est pas encore chargé : ils attendent le leur. */
    private final List<Left> left = new CopyOnWriteArrayList<>();
    private final AtomicBoolean savePlanned = new AtomicBoolean();
    private File dataFile;

    @Override
    protected void load(ConfigurationSection config) {
        List<String> names = config.getStringList("blacklist");
        Set<Material> blocked = EnumSet.noneOf(Material.class);
        for (String name : names) {
            Material material = NomsJeu.materiau(name, plugin.getLogger(), path("blacklist"));
            if (material != null) {
                blocked.add(material);
            }
        }
        Map<String, Set<String>> regions = new HashMap<>();
        for (String spec : config.getStringList("regions")) {
            // « monde:région »
            String[] parts = spec.split(":");
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                warn("regions", "« " + spec + " » n'est pas de la forme monde:région, ignoré.");
                continue;
            }
            regions.computeIfAbsent(parts[0].strip().toLowerCase(Locale.ROOT), world -> new HashSet<>())
                    .add(parts[1].strip().toLowerCase(Locale.ROOT));
        }
        settings = new Settings(Math.max(1, config.getInt("delay", 15)), config.getString("hologram-format", "&d⚠ %time%s"),
                config.getDouble("hologram-height", 0.5), color(config.getString("hologram-background")),
                config.getBoolean("hologram-shadow", true), config.getBoolean("hologram-see-through", true),
                regions, Collections.unmodifiableSet(blocked), config.getBoolean("falling-blocks", false));
        dataFile = new File(plugin.getDataFolder(), DATA);
        cleanUp();
    }

    /** Couleur #AARRGGBB (ou #RRGGBB, opaque) ; illisible, le fond reste transparent avec un avertissement. */
    private Color color(String text) {
        if (text != null) {
            String hex = text.strip();
            if (hex.startsWith("#")) {
                hex = hex.substring(1);
            }
            try {
                if (hex.length() == 8) {
                    return Color.fromARGB((int) Long.parseLong(hex, 16));
                }
                if (hex.length() == 6) {
                    return Color.fromRGB(Integer.parseInt(hex, 16));
                }
            } catch (NumberFormatException ignored) {
                // avertissement ci-dessous
            }
        }
        warn("hologram-background", "couleur « " + text + " » illisible (attendu #AARRGGBB), fond transparent.");
        return Color.fromARGB(0x00000000);
    }

    @Override
    protected void unload() {
        for (Pending entry : new ArrayList<>(pending.values())) {
            runOwned(entry.block.getLocation(), () -> putBack(entry));
        }
        pending.clear();
        writeNow();
    }

    // ------------------------------------------------------------------------------------------------ évènements

    // Annule le drop des items lorsque le bloc est cassé par la fonction
    @EventHandler
    public void onBlockDrop(BlockDropItemEvent event) {
        if (pending.containsKey(key(event.getBlock()))) {
            event.setCancelled(true);
        }
    }

    // Un bloc suivi qui perd son support (torche, rail, tapis...) disparaît sans rien laisser tomber : il n'a rien coûté
    @EventHandler
    public void onDestroy(BlockDestroyEvent event) {
        if (pending.containsKey(key(event.getBlock()))) {
            event.setWillDrop(false);
        }
    }

    // Intercepte la pose d'un bloc dans une région listée
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockPlace(BlockPlaceEvent event) {
        Settings s = settings;
        Block block = event.getBlock();
        Location location = block.getLocation();
        if (!inListedRegion(s, location)) {
            return;
        }
        Material type = event.getBlockPlaced().getType();
        // Annulé : le bloc n'est pas consommé
        event.setCancelled(true);
        if (s.blacklist().contains(type) || !s.fallingBlocks() && type.hasGravity()) {
            return;
        }
        String key = key(block);
        BlockData placed = event.getBlockPlaced().getBlockData();
        // Un bloc déjà suivi à cet endroit (cassé puis reposé) cède la place : ce qu'il y avait avant lui reste à remettre
        Pending previous = pending.remove(key);
        if (previous != null) {
            forget(previous);
        }
        BlockData before = previous != null ? previous.before : event.getBlockReplacedState().getBlockData();
        Pending entry = new Pending(block, key, before, s.delay());
        Location holoLocation = location.clone().add(0.5, s.height(), 0.5);
        TextDisplay hologram = block.getWorld().spawn(holoLocation, TextDisplay.class, display -> {
            display.setBillboard(Display.Billboard.CENTER);
            display.setShadowed(s.shadow());
            display.setSeeThrough(s.seeThrough());
            display.setBackgroundColor(s.background());
            display.text(text(s, s.delay()));
            // Un arrêt brutal ne doit pas la laisser dans le monde
            display.setPersistent(false);
        });
        entry.hologram = hologram;
        pending.put(key, entry);
        markDirty();
        // Le bloc est posé un tick après, une fois l'annulation passée
        plugin.getServer().getRegionScheduler().runDelayed(plugin, location, task -> {
            if (pending.get(key) == entry) {
                block.setBlockData(placed);
            }
        }, 1L);
        // La tâche est tenue par le bloc, qui l'arrête en partant
        entry.countdown = plugin.getServer().getRegionScheduler().runAtFixedRate(plugin, location, task -> tick(entry, task), 20L, 20L);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        restoreLeft();
    }

    /** Une seconde de moins ; à zéro, le bloc et son hologramme disparaissent, sans drop. */
    private void tick(Pending entry, ScheduledTask task) {
        if (pending.get(entry.key) != entry) {
            task.cancel();
            return;
        }
        entry.timeLeft--;
        if (entry.timeLeft <= 0) {
            putBack(entry);
            pending.remove(entry.key, entry);
            markDirty();
        } else {
            TextDisplay hologram = entry.hologram;
            if (hologram != null && !hologram.isDead()) {
                hologram.text(text(settings, entry.timeLeft));
            }
        }
    }

    private static Component text(Settings s, int timeLeft) {
        return Couleurs.composant(s.format().replace("%time%", String.valueOf(timeLeft)));
    }

    private static String key(Block block) {
        return block.getWorld().getName() + "_" + block.getX() + "_" + block.getY() + "_" + block.getZ();
    }

    /** Le bloc est-il dans une des régions listées de son monde ? */
    private static boolean inListedRegion(Settings s, Location location) {
        World world = location.getWorld();
        Set<String> listed = s.regions().get(world.getName().toLowerCase(Locale.ROOT));
        if (listed == null) {
            return false;
        }
        RegionManager manager = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(world));
        if (manager == null) {
            return false;
        }
        for (ProtectedRegion region : manager.getApplicableRegions(
                BlockVector3.at(location.getBlockX(), location.getBlockY(), location.getBlockZ()))) {
            if (listed.contains(region.getId().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------ retrait

    /** Retire le bloc et son hologramme, et remet ce qu'il y avait à leur place. À appeler sur le fil de sa région. */
    private static void putBack(Pending entry) {
        forget(entry);
        entry.block.setBlockData(entry.before);
    }

    /** Arrête le compte à rebours et enlève l'hologramme, sans toucher au bloc. À appeler sur le fil de sa région. */
    private static void forget(Pending entry) {
        ScheduledTask countdown = entry.countdown;
        if (countdown != null) {
            countdown.cancel();
        }
        TextDisplay hologram = entry.hologram;
        if (hologram != null && !hologram.isDead()) {
            hologram.remove();
        }
    }

    /** Lance l'action sur le fil qui possède cet endroit : tout de suite s'il le possède, sinon à son prochain tick. */
    private void runOwned(Location location, Runnable action) {
        if (Bukkit.isOwnedByCurrentRegion(location) || !plugin.isEnabled()) {
            // Arrêt du serveur : plus de région à attendre
            action.run();
        } else {
            plugin.getServer().getRegionScheduler().run(plugin, location, task -> action.run());
        }
    }

    // ------------------------------------------------------------------------------------------------ fichier

    private void markDirty() {
        if (savePlanned.compareAndSet(false, true) && plugin.isEnabled()) {
            plugin.getServer().getAsyncScheduler().runDelayed(plugin, task -> writeNow(), 1, TimeUnit.SECONDS);
        }
    }

    /** Écrit les blocs en attente (un arrêt brutal les retrouve au démarrage suivant). */
    private synchronized void writeNow() {
        savePlanned.set(false);
        List<Left> all = new ArrayList<>(left);
        for (Pending entry : pending.values()) {
            Block block = entry.block;
            all.add(new Left(block.getWorld().getName(), block.getX(), block.getY(), block.getZ(), entry.before.getAsString()));
        }
        YamlConfiguration yaml = new YamlConfiguration();
        for (int i = 0; i < all.size(); i++) {
            Left entry = all.get(i);
            ConfigurationSection section = yaml.createSection("bloc-" + (i + 1));
            section.set("world", entry.world());
            section.set("x", entry.x());
            section.set("y", entry.y());
            section.set("z", entry.z());
            section.set("before", entry.before());
        }
        try {
            DataFiles.write(dataFile.toPath(), yaml.saveToString());
        } catch (IOException e) {
            plugin.getLogger().warning("essentials : écriture de " + DATA + " impossible : " + e.getMessage());
        }
    }

    /** Relit les blocs qu'un arrêt brutal a laissés et remet ce qu'il y avait à leur place. */
    private void cleanUp() {
        left.clear();
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(dataFile);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("essentials : " + DATA + " illisible, blocs en attente non retirés : "
                    + e.getMessage().lines().findFirst().orElse(""));
            return;
        }
        for (String key : yaml.getKeys(false)) {
            ConfigurationSection section = yaml.getConfigurationSection(key);
            if (section != null && section.isString("world")) {
                left.add(new Left(section.getString("world"), section.getInt("x"), section.getInt("y"), section.getInt("z"),
                        section.getString("before")));
            }
        }
        restoreLeft();
    }

    /** Retire les blocs laissés dont le monde est chargé ; les autres attendent le leur, et restent notés. */
    private void restoreLeft() {
        int removed = 0;
        for (Left entry : left) {
            World world = plugin.getServer().getWorld(entry.world());
            if (world == null) {
                continue;
            }
            left.remove(entry);
            Location at = new Location(world, entry.x(), entry.y(), entry.z());
            BlockData before = before(entry.before());
            runOwned(at, () -> at.getBlock().setBlockData(before));
            removed++;
        }
        if (removed > 0) {
            plugin.getLogger().info("essentials : " + removed + " bloc(s) temporaire(s) laissé(s) par l'arrêt précédent retiré(s)");
            markDirty();
        }
    }

    /** Ce qu'il y avait à la place du bloc ; de l'air quand le fichier ne le dit pas ou que le jeu ne le connaît plus. */
    private static BlockData before(String text) {
        try {
            return text == null ? Material.AIR.createBlockData() : Bukkit.createBlockData(text);
        } catch (IllegalArgumentException e) {
            return Material.AIR.createBlockData();
        }
    }
}
