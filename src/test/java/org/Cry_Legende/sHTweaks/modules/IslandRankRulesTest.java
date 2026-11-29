package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.modules.IslandRankRules.Decision;
import org.Cry_Legende.sHTweaks.modules.IslandRankRules.Kind;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IslandRankRulesTest {

    /** Réglages livrés dans config.yml. */
    private final IslandRankRules rules = new IslandRankRules(25, 5, List.of(1000, 500, 100, 50, 20, 10, 3, 1), 20, 10);

    private Kind kind(int base, int current) {
        return rules.decide(base, current).kind();
    }

    @Test
    void sameOrInvalidPlaceSaysNothing() {
        assertEquals(Kind.NONE, kind(412, 412));
        assertEquals(Kind.NONE, kind(0, 12));
        assertEquals(Kind.NONE, kind(12, 0));
    }

    @Test
    void climbOfAQuarterIsAnnounced() {
        // 4 000e -> 3 000e : 1 000 places = 25 % de 4 000
        assertEquals(Kind.CLIMB, kind(4000, 3000));
        assertEquals(Kind.NONE, kind(4000, 3001));
        assertEquals(Kind.CLIMB, kind(450, 337));
        // 800e -> 412e passe aussi le palier 500 : le palier est annoncé
        assertEquals(Kind.TIER, kind(800, 412));
    }

    @Test
    void climbNeedsMinimumPlaces() {
        // 25 % de 22 = 5,5 : 6 places suffisent, 5 non
        assertEquals(Kind.CLIMB, kind(30, 22));
        assertEquals(Kind.NONE, kind(24, 21));
        // Avec un minimum plus haut que le quart
        IslandRankRules strict = new IslandRankRules(25, 10, List.of(), 0, 0);
        assertEquals(Kind.NONE, strict.decide(32, 24).kind());
        assertEquals(Kind.CLIMB, strict.decide(40, 30).kind());
    }

    @Test
    void enteringATierWinsOverAClimb() {
        Decision decision = rules.decide(4000, 900);
        assertEquals(Kind.TIER, decision.kind());
        assertEquals(1000, decision.tier());
        // Plusieurs paliers passés d'un coup : le plus haut
        assertEquals(100, rules.decide(600, 90).tier());
        assertEquals(1, rules.decide(5, 1).tier());
        assertEquals(3, rules.decide(4, 3).tier());
        // Déjà dans le palier à la dernière annonce : pas d'entrée
        assertEquals(Kind.NONE, kind(950, 940));
        assertEquals(0, rules.enteredTier(100, 99));
    }

    @Test
    void tierBoundaryIsInclusive() {
        assertEquals(100, rules.decide(101, 100).tier());
        assertEquals(Kind.NONE, kind(102, 101));
    }

    @Test
    void everyPlaceCountsInTopTwenty() {
        assertEquals(Kind.CLIMB, kind(18, 17));
        assertEquals(Kind.CLIMB, kind(9, 8));
        assertEquals(Kind.TIER, kind(21, 20));
        // Hors du top 20 : un gain d'une place ne dit rien
        assertEquals(Kind.NONE, kind(23, 21));
    }

    @Test
    void overtakenOnlyFromTheTopTen() {
        assertEquals(Kind.OVERTAKEN, kind(3, 4));
        assertEquals(Kind.OVERTAKEN, kind(10, 11));
        assertEquals(Kind.OVERTAKEN, kind(1, 30));
        assertEquals(Kind.NONE, kind(11, 12));
        assertTrue(rules.decide(3, 4).announces());
        IslandRankRules never = new IslandRankRules(25, 5, List.of(), 20, 0);
        assertEquals(Kind.NONE, never.decide(3, 4).kind());
    }

    @Test
    void bigDropElsewhereMovesTheBaseSilently() {
        assertEquals(Kind.REBASE, kind(412, 600));
        assertFalse(rules.decide(412, 600).announces());
        // Petit recul : la base reste, une île qui oscille autour d'un palier n'est pas réannoncée
        assertEquals(Kind.NONE, kind(99, 101));
        assertEquals(Kind.NONE, kind(15, 19));
        assertEquals(Kind.REBASE, kind(18, 23));
    }

    @Test
    void tiersAreCleaned() {
        IslandRankRules messy = new IslandRankRules(25, 5, java.util.Arrays.asList(10, null, 0, -3, 10, 500), 0, 0);
        assertEquals(10, messy.decide(20, 9).tier());
        assertEquals(500, messy.decide(600, 499).tier());
    }

    @Test
    void levelsNeededToPassAgain() {
        assertEquals(BigInteger.valueOf(11), IslandRankRules.levelsNeeded(new BigDecimal("100"), new BigDecimal("90")));
        assertEquals(BigInteger.ONE, IslandRankRules.levelsNeeded(new BigDecimal("100"), new BigDecimal("100")));
        assertEquals(BigInteger.valueOf(11), IslandRankRules.levelsNeeded(new BigDecimal("100.4"), new BigDecimal("90")));
        // Jamais moins d'un niveau, même si l'île de devant a moins (classement pas encore retrié)
        assertEquals(BigInteger.ONE, IslandRankRules.levelsNeeded(new BigDecimal("80"), new BigDecimal("90")));
        assertEquals(new BigInteger("1234568"), IslandRankRules.levelsNeeded(new BigDecimal("2234567"), new BigDecimal("1000000")));
    }
}
