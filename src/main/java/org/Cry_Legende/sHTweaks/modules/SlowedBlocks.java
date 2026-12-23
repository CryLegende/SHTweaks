package org.Cry_Legende.sHTweaks.modules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Les blocs freinés à montrer à un joueur : ceux qui sont à sa portée, les plus actifs d'abord, et ce qu'il en reste
 * ailleurs.
 *
 * @param near    blocs à entourer, les plus actifs d'abord
 * @param rest    blocs freinés qui ne sont pas entourés : trop loin, ou en trop
 * @param nearest le plus proche de ceux-là, null s'il n'y en a pas
 */
record SlowedBlocks(List<Slowed> near, int rest, Slowed nearest) {

    /**
     * Un bloc freiné.
     *
     * @param tries    allumages demandés pendant les périodes regardées, refusés compris
     * @param distance distance au joueur, en blocs
     */
    record Slowed(int x, int y, int z, int tries, double distance) {
    }

    /** Les plus actifs d'abord ; à égalité, les plus proches. */
    private static final Comparator<Slowed> ORDER = Comparator.comparingInt(Slowed::tries).reversed()
            .thenComparingDouble(Slowed::distance);

    /** Range les blocs freinés trouvés : au plus {@code max} à moins de {@code radius} blocs, les autres dans le reste. */
    static SlowedBlocks sort(List<Slowed> found, double radius, int max) {
        List<Slowed> near = new ArrayList<>();
        List<Slowed> others = new ArrayList<>();
        for (Slowed block : found) {
            (block.distance() <= radius ? near : others).add(block);
        }
        near.sort(ORDER);
        if (near.size() > max) {
            List<Slowed> extra = near.subList(max, near.size());
            others.addAll(extra);
            extra.clear();
        }
        return new SlowedBlocks(near, others.size(), others.stream().min(Comparator.comparingDouble(Slowed::distance)).orElse(null));
    }
}
