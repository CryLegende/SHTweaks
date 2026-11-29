package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.modules.KothRecordRules.Kind;
import org.Cry_Legende.sHTweaks.modules.KothRecordRules.Result;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KothRecordRulesTest {

    @Test
    void firstKothBecomesTheRecord() {
        assertEquals(new Result(Kind.FIRST, 17), KothRecordRules.decide(null, 17));
        // Valeur abîmée dans les données du joueur : traitée comme aucun record
        assertEquals(new Result(Kind.FIRST, 4), KothRecordRules.decide(0, 4));
    }

    @Test
    void higherScoreBeatsTheRecord() {
        assertEquals(new Result(Kind.BEATEN, 18), KothRecordRules.decide(17, 18));
        assertEquals(new Result(Kind.BEATEN, 300), KothRecordRules.decide(1, 300));
    }

    @Test
    void equalOrLowerScoreKeepsTheRecord() {
        assertEquals(new Result(Kind.KEPT, 17), KothRecordRules.decide(17, 17));
        assertEquals(new Result(Kind.KEPT, 17), KothRecordRules.decide(17, 3));
    }
}
