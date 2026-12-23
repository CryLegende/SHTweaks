package org.Cry_Legende.sHTweaks.modules;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Allumages d'une période du module redstonelimit, par bloc et par chunk de chaque monde. Une instance par période :
 * la période suivante repart d'une instance neuve. Appelée par plusieurs fils à la fois (mondes et régions).
 */
final class RedstoneLimits {

    /** L'allumage passe. */
    static final int ALLOWED = 0;
    /** Refusé : le bloc s'est déjà allumé trop de fois pendant la période. */
    static final int BLOCK = 1;
    /** Refusé : le chunk a déjà laissé passer trop d'allumages pendant la période. */
    static final int CHUNK = 2;

    private static final class WorldCounts {
        final Map<Long, AtomicInteger> blocks = new ConcurrentHashMap<>();
        final Map<Long, AtomicInteger> chunks = new ConcurrentHashMap<>();
    }

    private final Map<UUID, WorldCounts> worlds = new ConcurrentHashMap<>();

    /**
     * Compte un allumage et dit s'il passe. Un bloc qui s'est déjà allumé plus de blockLimit fois pendant la période
     * est refusé ; un chunk qui a déjà laissé passer plus de chunkLimit allumages refuse tous les suivants.
     * Une limite négative ne refuse jamais.
     *
     * @return {@link #ALLOWED}, {@link #BLOCK} ou {@link #CHUNK}
     */
    int allow(UUID world, int x, int y, int z, int blockLimit, int chunkLimit) {
        if (blockLimit < 0 && chunkLimit < 0) {
            return ALLOWED;
        }
        WorldCounts counts = worlds.computeIfAbsent(world, id -> new WorldCounts());
        if (blockLimit >= 0 && counter(counts.blocks, blockKey(x, y, z)).getAndIncrement() > blockLimit) {
            return BLOCK;
        }
        if (chunkLimit >= 0 && counter(counts.chunks, chunkKey(x >> 4, z >> 4)).getAndIncrement() > chunkLimit) {
            return CHUNK;
        }
        return ALLOWED;
    }

    /** Allumages demandés à ce bloc pendant la période, refusés compris. */
    int tries(UUID world, int x, int y, int z) {
        WorldCounts counts = worlds.get(world);
        AtomicInteger counter = counts == null ? null : counts.blocks.get(blockKey(x, y, z));
        return counter == null ? 0 : counter.get();
    }

    private static AtomicInteger counter(Map<Long, AtomicInteger> map, long key) {
        // get d'abord : pas de verrou ni d'objet créé quand le compteur existe déjà
        AtomicInteger counter = map.get(key);
        return counter != null ? counter : map.computeIfAbsent(key, k -> new AtomicInteger());
    }

    /** Position d'un bloc sur un long : x et z sur 26 bits (±33 millions), y sur 12 bits (-2048 à 2047). */
    static long blockKey(int x, int y, int z) {
        return (x & 0x3FFFFFFL) | (z & 0x3FFFFFFL) << 26 | (y & 0xFFFL) << 52;
    }

    static long chunkKey(int chunkX, int chunkZ) {
        return (chunkX & 0xFFFFFFFFL) | (long) chunkZ << 32;
    }
}
