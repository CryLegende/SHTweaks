package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Hauteur du toit de chaque colonne, une table de 256 colonnes par chunk. Les tables sont construites sur le fil du
 * serveur, où le monde se lit, et ne changent plus ensuite : une {@link RoofGrid} faite de ces tables se lit depuis
 * n'importe quel fil. Le cache lui-même n'est touché que par la tâche de neige, sur le fil du serveur.
 */
final class SnowRoofs {

    private final Map<String, Map<Long, Table>> worlds = new HashMap<>();
    private Set<Material> ignored = Set.of();
    private int lifetimeTicks = 200;
    private int purgedAt;

    SnowRoofs(Set<Material> ignored, int lifetimeTicks) {
        this.ignored = ignored;
        this.lifetimeTicks = lifetimeTicks;
    }

    /** Oublie les tables que personne n'a demandées depuis leur expiration (chunks quittés, mondes déchargés). */
    void purge(int currentTick) {
        if (currentTick - purgedAt < lifetimeTicks) {
            return;
        }
        purgedAt = currentTick;
        worlds.values().forEach(tables -> tables.values().removeIf(table -> table.expiresAt() <= currentTick));
        worlds.values().removeIf(Map::isEmpty);
    }

    /** Tables de chaque chunk à moins de {@code radius} blocs de (x, z) sur chaque axe. */
    RoofGrid around(World world, double x, double z, double radius, int currentTick) {
        Map<Long, Table> tables = worlds.computeIfAbsent(world.getName(), name -> new HashMap<>());
        int minChunkX = (int) Math.floor(x - radius) >> 4;
        int minChunkZ = (int) Math.floor(z - radius) >> 4;
        int width = ((int) Math.floor(x + radius) >> 4) - minChunkX + 1;
        int depth = ((int) Math.floor(z + radius) >> 4) - minChunkZ + 1;
        int[][] grid = new int[width * depth][];
        for (int dx = 0; dx < width; dx++) {
            for (int dz = 0; dz < depth; dz++) {
                grid[dx * depth + dz] = table(world, tables, minChunkX + dx, minChunkZ + dz, currentTick);
            }
        }
        return new RoofGrid(minChunkX, minChunkZ, depth, grid);
    }

    private int[] table(World world, Map<Long, Table> tables, int chunkX, int chunkZ, int currentTick) {
        long key = (chunkX & 0xFFFFFFFFL) | ((long) chunkZ << 32);
        Table table = tables.get(key);
        if (table != null && currentTick < table.expiresAt()) {
            return table.roofs();
        }
        // Lire un chunk déchargé le chargerait : pas de table, donc pas de flocon là
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            tables.remove(key);
            return null;
        }
        int[] roofs = build(world, chunkX << 4, chunkZ << 4);
        // Les reconstructions sont étalées : des chunks vus ensemble n'expirent pas à la même vague
        int lifetime = lifetimeTicks / 2 + ThreadLocalRandom.current().nextInt(lifetimeTicks / 2 + 1);
        tables.put(key, new Table(roofs, currentTick + lifetime));
        return roofs;
    }

    private int[] build(World world, int baseX, int baseZ) {
        int[] roofs = new int[256];
        int minY = world.getMinHeight();
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = baseX + dx;
                int z = baseZ + dz;
                int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
                while (y >= minY) {
                    Material type = world.getType(x, y, z);
                    if (!type.isAir() && !ignored.contains(type)) {
                        break;
                    }
                    y--;
                }
                roofs[dz << 4 | dx] = Math.max(y, minY - 1);
            }
        }
        return roofs;
    }

    private record Table(int[] roofs, int expiresAt) {
    }

    /** Tables de toit autour d'un joueur, lisibles depuis n'importe quel fil. */
    record RoofGrid(int minChunkX, int minChunkZ, int depth, int[][] tables) {

        /** Rendu pour une colonne dont le chunk n'est pas chargé : aucun flocon n'y apparaît. */
        static final int UNLOADED = Integer.MAX_VALUE;

        /** Y du bloc le plus haut de la colonne qui n'est ni de l'air ni ignoré, ou {@link #UNLOADED}. */
        int roofY(int x, int z) {
            int dx = (x >> 4) - minChunkX;
            int dz = (z >> 4) - minChunkZ;
            if (dx < 0 || dz < 0 || dz >= depth || dx * depth + dz >= tables.length) {
                return UNLOADED;
            }
            int[] roofs = tables[dx * depth + dz];
            return roofs == null ? UNLOADED : roofs[(z & 15) << 4 | (x & 15)];
        }
    }
}
