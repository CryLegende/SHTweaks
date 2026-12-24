package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.entity.EntityType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Regroupe des animaux proches, sur des clichés pris à l'avance : aucun appel au serveur, tout se fait hors des fils
 * de jeu. Un groupe est une chaîne : un animal en fait partie dès qu'un membre est à moins de « distance » blocs
 * de lui (distance de Chebyshev, la plus grande des trois différences de coordonnées), la chaîne pouvant courir sur
 * des centaines de blocs.
 */
final class ElevageGroups {

    private ElevageGroups() {
    }

    /** Première place de la tranche « slice » d'une liste de « size » éléments coupée en « slices » tranches égales. */
    static int sliceStart(int size, int slices, int slice) {
        return (int) ((long) size * slice / slices);
    }

    /** Chunks où se trouvent ces animaux. */
    static int chunks(List<Snap> all) {
        Set<Long> chunks = new HashSet<>();
        for (Snap s : all) {
            chunks.add(pack(s.x >> 4, 0, s.z >> 4));
        }
        return chunks.size();
    }

    /** Cliché d'un animal. */
    static final class Snap {
        final org.bukkit.entity.Mob mob;
        final EntityType type;
        final int x;
        final int y;
        final int z;
        final int ticks;
        final boolean excluded;
        /** Actions déjà posées : bits de {@link ElevageModule}. */
        final int marks;
        /** Pousse encore les autres. */
        final boolean collidable;
        /** Actions voulues ce cycle. */
        int wanted;
        boolean kill;

        Snap(org.bukkit.entity.Mob mob, EntityType type, int x, int y, int z, int ticks, boolean excluded, int marks,
                boolean collidable) {
            this.mob = mob;
            this.type = type;
            this.x = x;
            this.y = y;
            this.z = z;
            this.ticks = ticks;
            this.excluded = excluded;
            this.marks = marks;
            this.collidable = collidable;
        }

        /**
         * Vrai si l'animal a retrouvé ce que ses marques disent retiré : le jeu lui rend ses déplacements et ses collisions
         * quand son chunk est rechargé.
         *
         * @param movementHeld ses objectifs de déplacement sont bien gardés de côté
         */
        boolean lost(boolean movementHeld) {
            return ((wanted & ElevageModule.REMOVE_MOVE) != 0 && !movementHeld)
                    || ((wanted & ElevageModule.NO_COLLIDE) != 0 && collidable);
        }

        boolean visited;
    }

    /**
     * Les groupes de la liste qui comptent au moins « count » animaux. {@code sameChunk} : un groupe par chunk ;
     * {@code pure} : une seule espèce par groupe.
     */
    static List<List<Snap>> groups(List<Snap> all, int count, int distance, boolean sameChunk, boolean pure) {
        List<List<Snap>> result = new ArrayList<>();
        if (all.size() < count) {
            return result;
        }
        if (pure) {
            Map<EntityType, List<Snap>> byType = new EnumMap<>(EntityType.class);
            for (Snap s : all) {
                byType.computeIfAbsent(s.type, t -> new ArrayList<>()).add(s);
            }
            for (List<Snap> same : byType.values()) {
                if (same.size() >= count) {
                    split(same, count, distance, sameChunk, result);
                }
            }
        } else {
            split(all, count, distance, sameChunk, result);
        }
        return result;
    }

    private static void split(List<Snap> list, int count, int distance, boolean sameChunk, List<List<Snap>> out) {
        if (sameChunk) {
            Map<Long, List<Snap>> chunks = new HashMap<>();
            for (Snap s : list) {
                chunks.computeIfAbsent(pack(s.x >> 4, 0, s.z >> 4), k -> new ArrayList<>()).add(s);
            }
            for (List<Snap> chunk : chunks.values()) {
                if (chunk.size() >= count) {
                    out.add(chunk);
                }
            }
            return;
        }
        int cell = Math.max(1, distance);
        Map<Long, List<Snap>> grid = new HashMap<>();
        for (Snap s : list) {
            s.visited = false;
            grid.computeIfAbsent(pack(Math.floorDiv(s.x, cell), Math.floorDiv(s.y, cell), Math.floorDiv(s.z, cell)),
                    k -> new ArrayList<>()).add(s);
        }
        ArrayDeque<Snap> queue = new ArrayDeque<>();
        for (Snap start : list) {
            if (start.visited) {
                continue;
            }
            start.visited = true;
            List<Snap> group = new ArrayList<>();
            queue.add(start);
            while (!queue.isEmpty()) {
                Snap s = queue.poll();
                group.add(s);
                int cx = Math.floorDiv(s.x, cell);
                int cy = Math.floorDiv(s.y, cell);
                int cz = Math.floorDiv(s.z, cell);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            List<Snap> near = grid.get(pack(cx + dx, cy + dy, cz + dz));
                            if (near == null) {
                                continue;
                            }
                            for (int i = near.size() - 1; i >= 0; i--) {
                                Snap o = near.get(i);
                                if (o.visited) {
                                    near.remove(i);
                                } else if (Math.max(Math.abs(o.x - s.x), Math.max(Math.abs(o.y - s.y), Math.abs(o.z - s.z))) <= distance) {
                                    o.visited = true;
                                    near.remove(i);
                                    queue.add(o);
                                }
                            }
                        }
                    }
                }
            }
            if (group.size() >= count) {
                out.add(group);
            }
        }
    }

    private static long pack(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }
}
