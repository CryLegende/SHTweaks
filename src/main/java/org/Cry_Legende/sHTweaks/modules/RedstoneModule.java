package org.Cry_Legende.sHTweaks.modules;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.handlers.GridManager;
import com.bgsoftware.superiorskyblock.api.island.Island;
import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.sHTweaks.modules.RedstoneBlocks.ChunkRef;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Relance la redstone que SuperiorSkyblock2 a refusée pendant qu'aucun membre de l'île n'était connecté
 * (disable-redstone-offline). Le jeu ne retente jamais un allumage refusé : un répéteur reste éteint alors que
 * le courant arrive, une horloge perd son impulsion et s'arrête, jusqu'à ce qu'un joueur casse et repose le bloc.
 * <p>
 * Chaque bloc refusé est noté, avec les données du chunk quand celui-ci se décharge (la liste survit aux
 * redémarrages), puis rejoué dès que son île a de nouveau un membre connecté et que son chunk tourne. Le module
 * redstonelimit lui confie aussi les blocs qu'il a refusés dans un chunk qui se décharge avant leur relance.
 */
public final class RedstoneModule extends Module {

    /** Courant demandé avant le passage des autres plugins, relu en MONITOR (un par thread de monde). */
    private static final class Requested {
        BlockRedstoneEvent event;
        int current;
    }

    private final ThreadLocal<Requested> requested = ThreadLocal.withInitial(Requested::new);
    /** Blocs refusés des chunks chargés, positions compactées dans le chunk. */
    private final Map<ChunkRef, Set<Integer>> pending = new ConcurrentHashMap<>();

    private NamespacedKey key;
    private GridManager grid;
    private int maxPerChunk;
    private boolean log;
    private BukkitTask sweep;

    @Override
    protected void load(ConfigurationSection config) {
        key = new NamespacedKey(plugin, "redstone_pending");
        grid = SuperiorSkyblockAPI.getGrid();
        maxPerChunk = Math.max(1, config.getInt("max-per-chunk", 1024));
        long interval = Math.max(1, config.getLong("interval-ticks", 20));
        log = config.getBoolean("log", true);
        // Rechargement : relit les chunks déjà chargés
        for (World world : plugin.getServer().getWorlds()) {
            if (!grid.isIslandsWorld(world)) {
                continue;
            }
            for (Chunk chunk : world.getLoadedChunks()) {
                readChunk(chunk);
            }
        }
        sweep = plugin.getServer().getScheduler().runTaskTimer(plugin, this::sweepActiveIslands, interval, interval);
    }

    @Override
    protected void unload() {
        if (sweep != null) {
            sweep.cancel();
            sweep = null;
        }
        for (Map.Entry<ChunkRef, Set<Integer>> entry : pending.entrySet()) {
            ChunkRef ref = entry.getKey();
            World world = plugin.getServer().getWorld(ref.world());
            if (world != null && world.isChunkLoaded(ref.x(), ref.z())) {
                writeChunk(world.getChunkAt(ref.x(), ref.z()), entry.getValue());
            }
        }
        pending.clear();
    }

    /** Vrai pour le monde des îles, le seul où ce module garde et relance des blocs. */
    boolean handles(World world) {
        return grid.isIslandsWorld(world);
    }

    /**
     * Garde des blocs refusés d'un chunk d'île qui se décharge : ils sont écrits avec le chunk et relancés quand
     * l'île sera active. Ailleurs que dans le monde des îles, rien n'est gardé.
     */
    void keep(Chunk chunk, Collection<Integer> blocks) {
        if (blocks.isEmpty() || !grid.isIslandsWorld(chunk.getWorld())) {
            return;
        }
        Set<Integer> kept = pending.computeIfAbsent(ChunkRef.of(chunk), ref -> ConcurrentHashMap.newKeySet());
        for (Integer packed : blocks) {
            if (kept.size() >= maxPerChunk) {
                break;
            }
            kept.add(packed);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRedstoneRequested(BlockRedstoneEvent event) {
        Requested r = requested.get();
        r.event = event;
        r.current = event.getNewCurrent();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRedstoneApplied(BlockRedstoneEvent event) {
        Requested r = requested.get();
        if (r.event != event) {
            return;
        }
        r.event = null;
        if (event.getNewCurrent() >= r.current) {
            return;
        }
        Block block = event.getBlock();
        if (!RedstoneBlocks.replayable(block)) {
            return;
        }
        Island island = SuperiorSkyblockAPI.getIslandAt(block.getLocation());
        if (island == null || island.isSpawn() || island.isCurrentlyActive()) {
            return;
        }
        Set<Integer> blocks = pending.computeIfAbsent(ChunkRef.of(block), ref -> ConcurrentHashMap.newKeySet());
        if (blocks.size() < maxPerChunk) {
            blocks.add(RedstoneBlocks.pack(block));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!event.isNewChunk() && grid.isIslandsWorld(event.getWorld())) {
            readChunk(event.getChunk());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        if (!grid.isIslandsWorld(event.getWorld())) {
            return;
        }
        Set<Integer> blocks = pending.remove(ChunkRef.of(event.getChunk()));
        writeChunk(event.getChunk(), blocks);
    }

    /** Charge en mémoire les blocs notés dans le chunk. */
    private void readChunk(Chunk chunk) {
        int[] stored = chunk.getPersistentDataContainer().get(key, PersistentDataType.INTEGER_ARRAY);
        if (stored == null || stored.length == 0) {
            return;
        }
        Set<Integer> blocks = pending.computeIfAbsent(ChunkRef.of(chunk), ref -> ConcurrentHashMap.newKeySet());
        for (int packed : stored) {
            blocks.add(packed);
        }
    }

    private void writeChunk(Chunk chunk, Set<Integer> blocks) {
        PersistentDataContainer data = chunk.getPersistentDataContainer();
        if (blocks == null || blocks.isEmpty()) {
            if (data.has(key)) {
                data.remove(key);
            }
            return;
        }
        data.set(key, PersistentDataType.INTEGER_ARRAY, blocks.stream().mapToInt(Integer::intValue).toArray());
    }

    /**
     * Rejoue les blocs notés dont l'île a de nouveau un membre connecté. Thread principal, pendant que les mondes
     * ne tournent pas. Un chunk en bordure de chargement attend de tourner : ses voisins doivent être là.
     */
    private void sweepActiveIslands() {
        if (pending.isEmpty()) {
            return;
        }
        int replayed = 0;
        for (ChunkRef ref : List.copyOf(pending.keySet())) {
            Set<Integer> blocks = pending.get(ref);
            World world = plugin.getServer().getWorld(ref.world());
            if (blocks == null || world == null || !world.isChunkLoaded(ref.x(), ref.z())) {
                continue;
            }
            Chunk chunk = world.getChunkAt(ref.x(), ref.z());
            Chunk.LoadLevel level = chunk.getLoadLevel();
            if (level != Chunk.LoadLevel.TICKING && level != Chunk.LoadLevel.ENTITY_TICKING) {
                continue;
            }
            int before = blocks.size();
            for (Integer packed : List.copyOf(blocks)) {
                Block block = RedstoneBlocks.unpack(world, ref, packed);
                Island island = SuperiorSkyblockAPI.getIslandAt(block.getLocation());
                if (island != null && !island.isCurrentlyActive()) {
                    continue;
                }
                blocks.remove(packed);
                if (island != null && RedstoneBlocks.replay(block)) {
                    replayed++;
                }
            }
            if (blocks.size() != before) {
                if (blocks.isEmpty()) {
                    pending.remove(ref, blocks);
                }
                writeChunk(chunk, blocks);
            }
        }
        if (log && replayed > 0) {
            plugin.getLogger().info("Redstone relancée sur les îles actives : " + replayed + " bloc(s).");
        }
    }
}
