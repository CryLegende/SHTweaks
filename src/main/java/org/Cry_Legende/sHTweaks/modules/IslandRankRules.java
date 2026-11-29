package org.Cry_Legende.sHTweaks.modules;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.Collection;

/**
 * Règles du module islandrank, sans rien de Bukkit : à partir de la place annoncée au joueur (sa base) et de la place
 * actuelle de son île, dit s'il y a quelque chose à lui annoncer. Les places commencent à 1 (1 = la 1er île).
 * Le délai entre deux annonces n'est pas regardé ici.
 */
final class IslandRankRules {

    enum Kind {
        /** Rien à dire, la base ne change pas. */
        NONE,
        /** Montée : « Votre île monte à la 412e place ». */
        CLIMB,
        /** Entrée dans un palier : « Votre île entre dans le top 100 » ; {@link Decision#tier()} = le palier. */
        TIER,
        /** Île du haut du classement dépassée : seule baisse annoncée. */
        OVERTAKEN,
        /** Grosse baisse hors du haut du classement : la base suit la nouvelle place, sans message ni délai. */
        REBASE
    }

    /** Ce qu'il faut faire ; {@code tier} n'a de sens que pour {@link Kind#TIER}. */
    record Decision(Kind kind, int tier) {

        static final Decision NONE = new Decision(Kind.NONE, 0);
        static final Decision CLIMB = new Decision(Kind.CLIMB, 0);
        static final Decision OVERTAKEN = new Decision(Kind.OVERTAKEN, 0);
        static final Decision REBASE = new Decision(Kind.REBASE, 0);

        /** Vrai si un message part (avec le délai entre deux annonces respecté). */
        boolean announces() {
            return kind == Kind.CLIMB || kind == Kind.TIER || kind == Kind.OVERTAKEN;
        }
    }

    private final double percent;
    private final int minPlaces;
    /** Paliers du plus petit au plus grand (1, 3, 10...), sans doublon ni valeur sous 1. */
    private final int[] tiers;
    private final int everyPlaceTop;
    private final int overtakenTop;

    /**
     * @param percent       part de la place annoncée à gagner pour une montée (25 : 4 000e → 3 000e)
     * @param minPlaces     places à gagner au minimum pour une montée
     * @param tiers         paliers (top 1 000, 500...), dans n'importe quel ordre
     * @param everyPlaceTop dans ce top, chaque place gagnée est annoncée (0 : jamais)
     * @param overtakenTop  île qui était dans ce top et qui recule : annoncée comme dépassée (0 : jamais)
     */
    IslandRankRules(double percent, int minPlaces, Collection<Integer> tiers, int everyPlaceTop, int overtakenTop) {
        this.percent = Math.max(0.0, percent);
        this.minPlaces = Math.max(1, minPlaces);
        this.tiers = tiers.stream().filter(tier -> tier != null && tier >= 1).mapToInt(Integer::intValue)
                .distinct().sorted().toArray();
        this.everyPlaceTop = Math.max(0, everyPlaceTop);
        this.overtakenTop = Math.max(0, overtakenTop);
    }

    /**
     * Niveaux à gagner pour repasser devant l'île qui vient de dépasser le joueur : de quoi avoir strictement plus
     * qu'elle (à niveau égal, l'ordre des noms départage), 1 au moins.
     */
    static BigInteger levelsNeeded(BigDecimal ahead, BigDecimal mine) {
        return ahead.subtract(mine).setScale(0, RoundingMode.FLOOR).toBigInteger().add(BigInteger.ONE).max(BigInteger.ONE);
    }

    /**
     * @param base    place annoncée au joueur (ou notée à sa première vérification)
     * @param current place actuelle de son île
     */
    Decision decide(int base, int current) {
        if (current == base || base < 1 || current < 1) {
            return Decision.NONE;
        }
        if (current < base) {
            int tier = enteredTier(base, current);
            if (tier > 0) {
                return new Decision(Kind.TIER, tier);
            }
            if (current <= everyPlaceTop || isLarge(base - current, base)) {
                return Decision.CLIMB;
            }
            return Decision.NONE;
        }
        if (base <= overtakenTop) {
            return Decision.OVERTAKEN;
        }
        return isLarge(current - base, base) ? Decision.REBASE : Decision.NONE;
    }

    /** Plus haut palier dans lequel l'île vient d'entrer (current dedans, base dehors), 0 s'il n'y en a pas. */
    int enteredTier(int base, int current) {
        for (int tier : tiers) {
            if (current <= tier && tier < base) {
                return tier;
            }
        }
        return 0;
    }

    /** Écart d'au moins min-places et d'au moins percent % de la place annoncée. */
    private boolean isLarge(int places, int base) {
        return places >= minPlaces && places * 100.0 >= percent * base;
    }
}
