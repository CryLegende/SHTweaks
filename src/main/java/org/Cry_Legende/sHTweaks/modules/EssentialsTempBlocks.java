package org.Cry_Legende.sHTweaks.modules;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHTweaks.NomsJeu;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;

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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dans les régions WorldGuard listées, un bloc posé n'est pas consommé : il disparaît après {@code delay} secondes,
 * sans drop, avec un hologramme de compte à rebours. Les blocs de {@code blacklist} ne peuvent pas être posés, ni, sauf
 * {@code falling-blocks}, ceux qui tombent : un bloc tombé n'est plus à l'endroit suivi et resterait pour toujours.
 * <p>
 * Les blocs encore en place à l'arrêt (ou au rechargement) sont retirés tout de suite ; ceux qu'un arrêt brutal a
 * laissés, notés dans tempblocks.yml, le sont au démarrage suivant. Les poses arrivent de plusieurs fils de région :
 * chaque bloc a sa tâche sur le fil de sa région, la liste des blocs est concurrente et le fichier s'écrit hors des
 * fils de jeu, d'un seul coup pour plusieurs changements rapprochés.
 */
final class EssentialsTempBlocks extends EssentialsFeature {

    /** Fichier des blocs en attente, dans le dossier du plugin. */
    static final String DATA = "tempblocks.yml";

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    /** Réglages de la section, remplacés d'un bloc. */
    private record Settings(int delay, String format, double height, Color background, boolean shadow, boolean seeThrough,
                            Map<String, Set<String>> regions, Set<Material> blacklist, boolean fallingBlocks) {
    }

    /** Un bloc posé en attente de disparition. */
    private static final class Pending {
        final Block block;
        final String key;
        final Material type;
        volatile TextDisplay hologram;
        volatile ScheduledTask countdown;
        int timeLeft;

        Pending(Block block, String key, Material type, int timeLeft) {
            this.block = block;
            this.key = key;
            this.type = type;
            this.timeLeft = timeLeft;
        }
    }

    private volatile Settings settings;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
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
        for (Pending block : new ArrayList<>(pending.values())) {
            remove(block);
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
        // Un bloc déjà suivi à cet endroit (cassé puis reposé) cède la place
        Pending previous = pending.remove(key);
        if (previous != null) {
            remove(previous);
        }
        // Le bloc est posé un tick après, une fois l'annulation passée
        plugin.getServer().getRegionScheduler().runDelayed(plugin, location, task -> block.setType(type), 1L);

        Pending entry = new Pending(block, key, type, s.delay());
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
        entry.countdown = track(plugin.getServer().getRegionScheduler().runAtFixedRate(plugin, location,
                task -> tick(entry, task), 20L, 20L));
    }

    /** Une seconde de moins ; à zéro, le bloc et son hologramme disparaissent, sans drop. */
    private void tick(Pending entry, ScheduledTask task) {
        if (pending.get(entry.key) != entry) {
            task.cancel();
            return;
        }
        entry.timeLeft--;
        if (entry.timeLeft <= 0) {
            task.cancel();
            pending.remove(entry.key, entry);
            remove(entry);
            markDirty();
        } else {
            TextDisplay hologram = entry.hologram;
            if (hologram != null && !hologram.isDead()) {
                hologram.text(text(settings, entry.timeLeft));
            }
        }
    }

    private static Component text(Settings s, int timeLeft) {
        return LEGACY.deserialize(s.format().replace("%time%", String.valueOf(timeLeft)));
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

    /** Retire le bloc et son hologramme sur le fil de leur région. */
    private void remove(Pending entry) {
        ScheduledTask countdown = entry.countdown;
        if (countdown != null) {
            countdown.cancel();
        }
        runOwned(entry.block.getLocation(), () -> {
            // Même type qu'à la pose : un autre bloc posé là depuis n'est pas touché
            if (entry.block.getType() == entry.type) {
                entry.block.setType(Material.AIR);
            }
            TextDisplay hologram = entry.hologram;
            if (hologram != null && !hologram.isDead()) {
                hologram.remove();
            }
        });
    }

    /** Lance l'action sur le fil qui possède cet endroit : tout de suite s'il le possède, sinon à son prochain tick. */
    private void runOwned(Location location, Runnable action) {
        if (Bukkit.isOwnedByCurrentRegion(location) || !plugin.isEnabled()) {
            // Arrêt du serveur : plus de région à attendre, comme l'ancien plugin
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
    private void writeNow() {
        savePlanned.set(false);
        YamlConfiguration yaml = new YamlConfiguration();
        for (Pending entry : pending.values()) {
            String key = entry.key;
            yaml.set(key + ".world", entry.block.getWorld().getName());
            yaml.set(key + ".x", entry.block.getX());
            yaml.set(key + ".y", entry.block.getY());
            yaml.set(key + ".z", entry.block.getZ());
            TextDisplay hologram = entry.hologram;
            if (hologram != null) {
                yaml.set(key + ".hologram", hologram.getUniqueId().toString());
            }
        }
        try {
            yaml.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().warning("essentials : écriture de " + DATA + " impossible : " + e.getMessage());
        }
    }

    /** Retire les blocs et hologrammes qu'un arrêt brutal a laissés, notés dans le fichier. */
    private void cleanUp() {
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
        int removed = 0;
        for (String key : yaml.getKeys(false)) {
            World world = plugin.getServer().getWorld(String.valueOf(yaml.getString(key + ".world")));
            if (world == null) {
                continue;
            }
            Location at = new Location(world, yaml.getInt(key + ".x"), yaml.getInt(key + ".y"), yaml.getInt(key + ".z"));
            String hologram = yaml.getString(key + ".hologram");
            runOwned(at, () -> {
                at.getBlock().setType(Material.AIR);
                if (hologram != null) {
                    try {
                        Entity found = world.getEntity(UUID.fromString(hologram));
                        if (found != null) {
                            found.remove();
                        }
                    } catch (IllegalArgumentException ignored) {
                        // UUID abîmé : rien à retirer
                    }
                }
            });
            removed++;
        }
        if (removed > 0) {
            plugin.getLogger().info("essentials : " + removed + " bloc(s) temporaire(s) laissé(s) par l'arrêt précédent retiré(s)");
        }
        writeNow();
    }
}
