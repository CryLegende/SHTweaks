package org.Cry_Legende.sHTweaks.modules;

import org.junit.jupiter.api.Test;

import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
