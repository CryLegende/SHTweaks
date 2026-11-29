package org.Cry_Legende.sHTweaks.modules;

/** Règle du module kothrecord, sans rien de Bukkit : le score d'un KoTH face au record du joueur. */
final class KothRecordRules {

    enum Kind {
        /** Pas encore de record : le score devient le record. */
        FIRST,
        /** Score plus haut que le record. */
        BEATEN,
        /** Record pas battu (égalité comprise), il ne change pas. */
        KEPT
    }

    /** @param record record du joueur après ce KoTH */
    record Result(Kind kind, int record) {
    }

    private KothRecordRules() {
    }

    /**
     * @param previous record gardé, null si le joueur n'en a pas encore
     * @param score    points marqués dans le KoTH qui vient de finir (plus de 0)
     */
    static Result decide(Integer previous, int score) {
        if (previous == null || previous < 1) {
            return new Result(Kind.FIRST, score);
        }
        return score > previous ? new Result(Kind.BEATEN, score) : new Result(Kind.KEPT, previous);
    }
}
