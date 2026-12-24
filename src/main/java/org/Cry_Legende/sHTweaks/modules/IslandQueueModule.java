package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.events.PreIslandCreateEvent;
import com.bgsoftware.superiorskyblock.api.handlers.GridManager;
import com.bgsoftware.superiorskyblock.api.handlers.SchematicManager;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.schematic.Schematic;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.scheduler.BukkitTask;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/**
 * File d'attente de création d'îles SuperiorSkyblock2 : une création par créneau, les autres joueurs attendent leur
 * tour. La file, le créneau en cours et les joueurs en cours de traitement sont gardés d'un chargement à l'autre du
 * module (/shtweaks reload islandqueue ne touche pas à ceux qui attendent).
 * <p>
 * Les créations arrivent de plusieurs fils à la fois : la file est concurrente, et la décision « créer maintenant ou
 * mettre en file » se prend sous verrou.
 */
public final class IslandQueueModule extends Module {

    /** Un joueur qui attend, reconnu à son identifiant. */
    private record Queued(UUID uuid, String name) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Queued that && Objects.equals(uuid, that.uuid);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(uuid);
        }
    }

    private static final Queue<Queued> QUEUE = new ConcurrentLinkedQueue<>();
    private static final Set<UUID> PROCESSING = ConcurrentHashMap.newKeySet();
    private static final AtomicLong NEXT_SLOT = new AtomicLong();
    private static final Object LOCK = new Object();

    private volatile int intervalSeconds;
    private volatile int timeoutSeconds;
    private volatile String schematicName;

    @Override
    protected void load(ConfigurationSection config) {
        intervalSeconds = Math.max(1, config.getInt("creation-interval-seconds", 10));
        timeoutSeconds = Math.max(1, config.getInt("creation-timeout-seconds", 60));
        schematicName = config.getString("schematic", "normal");
        try {
            if (SuperiorSkyblockAPI.getGrid() == null) {
                throw new IllegalStateException("SuperiorSkyblockAPI.getGrid() a retourné null.");
            }
        } catch (NoClassDefFoundError | Exception e) {
            throw new IllegalStateException("l'API SuperiorSkyblock2 n'a pas pu être chargée : " + e);
        }
        SchematicManager schematics = SuperiorSkyblockAPI.getSchematics();
        List<String> loaded = schematics.getSchematics();
        if (schematics.getSchematic(schematicName) == null && !loaded.isEmpty()) {
            warn("schematic", "le modèle d'île « " + schematicName + " » n'existe pas, « " + loaded.getFirst()
                    + " » est pris à sa place. Modèles chargés : " + String.join(", ", loaded) + ".");
        }
        if (!reloading()) {
            NEXT_SLOT.set(System.currentTimeMillis());
        }
        repeat(this::process, 20L, 20L);
    }

    @Override
    protected void unload() {
        // La file survit au rechargement ; à l'arrêt du serveur elle disparaît avec lui
    }

    // ------------------------------------------------------------------ création demandée par un joueur

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIslandPreCreate(PreIslandCreateEvent event) {
        SuperiorPlayer superiorPlayer = event.getPlayer();
        if (superiorPlayer == null) {
            return;
        }
        Player player = superiorPlayer.asPlayer();
        if (player == null) {
            plugin.getLogger().warning("islandqueue : SuperiorPlayer " + superiorPlayer.getName() + " ("
                    + superiorPlayer.getUniqueId() + ") n'a pas pu être converti en joueur.");
            event.setCancelled(true);
            return;
        }
        if (PROCESSING.contains(player.getUniqueId())) {
            // Création lancée par la file elle-même : autorisée
            return;
        }
        // L'île du joueur, telle que SSB2 la connaît : SSB2 gère le message d'erreur et l'annulation
        if (superiorPlayer.getIsland() != null) {
            return;
        }

        Queued request = new Queued(player.getUniqueId(), player.getName());
        int position;
        long waitSeconds;
        synchronized (LOCK) {
            if (QUEUE.contains(request)) {
                tell(player, "already-in-queue");
                event.setCancelled(true);
                return;
            }
            long now = System.currentTimeMillis();
            if (now >= NEXT_SLOT.get() && QUEUE.isEmpty()) {
                plugin.getLogger().info("islandqueue : " + player.getName() + " crée son île tout de suite, prochain créneau dans "
                        + intervalSeconds + " s.");
                NEXT_SLOT.set(now + intervalSeconds * 1000L);
                return;
            }
            event.setCancelled(true);
            QUEUE.offer(request);
            position = QUEUE.size();
            long until = Math.max(0, NEXT_SLOT.get() - now);
            waitSeconds = (until + (long) (position - 1) * intervalSeconds * 1000L + 500) / 1000L;
        }
        tell(player, "added-to-queue", "time", String.valueOf(waitSeconds), "position", String.valueOf(position));
        plugin.getLogger().info("islandqueue : " + player.getName() + " ajouté à la file, position " + position
                + ", attente estimée " + waitSeconds + " s.");
    }

    // ------------------------------------------------------------------ traitement de la file

    /** Chaque seconde : si le créneau est libre, la création du premier joueur de la file est lancée. */
    private void process() {
        if (QUEUE.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < NEXT_SLOT.get()) {
            return;
        }
        Queued request;
        synchronized (LOCK) {
            request = QUEUE.poll();
        }
        if (request == null) {
            return;
        }
        long nextSlot = now + intervalSeconds * 1000L;
        Player player = Bukkit.getPlayer(request.uuid());
        if (player == null || !player.isOnline()) {
            plugin.getLogger().warning(ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&',
                    text("player-offline", "player", request.name()))));
            NEXT_SLOT.set(nextSlot);
            return;
        }
        SuperiorPlayer superiorPlayer = SuperiorSkyblockAPI.getPlayer(player);
        if (superiorPlayer == null) {
            plugin.getLogger().severe("islandqueue : impossible de convertir le joueur " + player.getName() + " en SuperiorPlayer.");
            tell(player, "creation-failed");
            PROCESSING.remove(player.getUniqueId());
            NEXT_SLOT.set(nextSlot);
            return;
        }
        if (superiorPlayer.getIsland() != null) {
            tell(player, "already-has-island");
            NEXT_SLOT.set(nextSlot);
            return;
        }

        tell(player, "creation-in-progress");
        plugin.getLogger().info("islandqueue : création de l'île de " + player.getName());
        PROCESSING.add(player.getUniqueId());

        SchematicManager schematics = SuperiorSkyblockAPI.getSchematics();
        Schematic schematic = schematics.getSchematic(schematicName);
        if (schematic == null) {
            schematic = schematics.getSchematics().stream()
                    .map(schematics::getSchematic)
                    .filter(Objects::nonNull)
                    .findFirst().orElse(null);
        }
        if (schematic == null) {
            tell(player, "no-default-schematic");
            plugin.getLogger().severe("islandqueue : aucun schematic par défaut ou disponible pour " + player.getName());
            PROCESSING.remove(player.getUniqueId());
            NEXT_SLOT.set(nextSlot);
            return;
        }
        plugin.getLogger().info("islandqueue : schematic « " + schematic.getName() + " » pour " + player.getName());

        String schematicToUse = schematic.getName();
        GridManager grid = SuperiorSkyblockAPI.getGrid();
        // Biome au centre du premier monde chargé (le monde principal), plaines si on ne peut pas le lire
        Biome biome = null;
        if (!Bukkit.getWorlds().isEmpty()) {
            World world = Bukkit.getWorlds().get(0);
            biome = world.getBiome(0, world.getSeaLevel(), 0);
        }
        if (biome == null) {
            biome = Biome.PLAINS;
            plugin.getLogger().warning("islandqueue : biome du monde principal introuvable, plaines pour l'île de " + player.getName());
        }
        Biome islandBiome = biome;
        String islandName = player.getName();
        UUID uuid = player.getUniqueId();
        String playerName = player.getName();

        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                grid.createIsland(superiorPlayer, schematicToUse, BigDecimal.ZERO, BigDecimal.ZERO, islandBiome, islandName, false);
                // SSB2 colle le schematic en asynchrone : l'île n'est enregistrée qu'à la fin
                awaitIsland(superiorPlayer, playerName);
            } catch (Exception e) {
                tell(Bukkit.getPlayer(uuid), "creation-failed");
                plugin.getLogger().log(Level.SEVERE, "islandqueue : exception à la création de l'île de " + playerName, e);
            } finally {
                PROCESSING.remove(uuid);
            }
        });
        NEXT_SLOT.set(nextSlot);
    }

    /** Attend que SSB2 ait enregistré l'île (vérifié chaque seconde) avant d'annoncer le résultat. */
    private void awaitIsland(SuperiorPlayer owner, String playerName) {
        UUID uuid = owner.getUniqueId();
        BukkitTask[] self = new BukkitTask[1];
        int[] attempts = {0};
        self[0] = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            Island island = owner.getIsland();
            Player player = Bukkit.getPlayer(uuid);
            if (island != null) {
                tell(player, "creation-successful");
                plugin.getLogger().info("islandqueue : île créée pour " + playerName);
                self[0].cancel();
            } else if (++attempts[0] >= timeoutSeconds) {
                tell(player, "creation-failed");
                plugin.getLogger().warning("islandqueue : île de " + playerName + " introuvable après " + attempts[0] + " s.");
                self[0].cancel();
            }
        }, 20L, 20L);
    }

    /** Message à un joueur s'il est en ligne ; un message vide n'est pas envoyé. */
    private void tell(Player player, String key, String... replacements) {
        if (player != null && player.isOnline()) {
            send(player, key, replacements);
        }
    }

    // ------------------------------------------------------------------ commande d'administration

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("list")) {
            send(sender, "admin-usage");
            return;
        }
        long untilSlot = Math.max(0L, NEXT_SLOT.get() - System.currentTimeMillis());
        String interval = String.valueOf(intervalSeconds);
        String slot = String.valueOf((untilSlot + 500L) / 1000L);
        List<Queued> waiting = List.copyOf(QUEUE);
        if (waiting.isEmpty()) {
            send(sender, "list-empty", "interval", interval, "slot", slot);
            return;
        }
        send(sender, "list-header", "count", String.valueOf(waiting.size()), "interval", interval, "slot", slot);
        int position = 1;
        for (Queued request : waiting) {
            long waitMillis = untilSlot + (long) (position - 1) * intervalSeconds * 1000L;
            send(sender, "list-line", "position", String.valueOf(position), "player", request.name(),
                    "wait", String.valueOf((waitMillis + 500L) / 1000L));
            position++;
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("list") : List.of();
    }

    /** « position » : le rang du joueur dans la file, 0 s'il n'attend pas. */
    @Override
    protected String placeholder(Player player, String key) {
        if (!key.equals("position")) {
            return null;
        }
        int position = 0;
        for (Queued request : QUEUE) {
            position++;
            if (request.uuid().equals(player.getUniqueId())) {
                return Integer.toString(position);
            }
        }
        return "0";
    }
}
