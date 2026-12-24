package org.Cry_Legende.sHTweaks.modules;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RaccourcisModuleTest {

    private static final UnaryOperator<String> COMBAT = text -> text.replace("%combat%", "Oui").replace("%vide%", "");

    @Test
    void comparesWithoutCase() {
        assertTrue(RaccourcisModule.holds("%combat% == oui", COMBAT));
        assertFalse(RaccourcisModule.holds("%combat% != oui", COMBAT));
        assertTrue(RaccourcisModule.holds("%vide% != oui", COMBAT));
        assertTrue(RaccourcisModule.holds("%vide% == ", COMBAT));
    }

    @Test
    void unreadableIsFalse() {
        assertFalse(RaccourcisModule.holds("%combat%", COMBAT));
        assertFalse(RaccourcisModule.holds("%combat%=oui", COMBAT));
    }

    @Test
    void theMenuStartsAtMidnightInParis() {
        assertEquals(Instant.parse("2026-11-29T23:00:00Z").toEpochMilli(), RaccourcisModule.startOf("2026-11-30"));
        assertEquals(Instant.parse("2026-06-30T22:00:00Z").toEpochMilli(), RaccourcisModule.startOf(" 2026-07-01 "));
        assertEquals(Long.MIN_VALUE, RaccourcisModule.startOf(""), "sans date, le menu est pour tous");
        assertNull(RaccourcisModule.startOf("30/11/2026"));
    }
}
