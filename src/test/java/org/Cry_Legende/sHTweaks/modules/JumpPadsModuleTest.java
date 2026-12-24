package org.Cry_Legende.sHTweaks.modules;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JumpPadsModuleTest {

    @Test
    void onlyRealNumbersAreAccepted() {
        assertEquals(12.5, JumpPadsModule.number("12.5"));
        assertEquals(-3.0, JumpPadsModule.number("-3"));
        assertNull(JumpPadsModule.number("NaN"));
        assertNull(JumpPadsModule.number("Infinity"));
        assertNull(JumpPadsModule.number("1e999"));
        assertNull(JumpPadsModule.number("dix"));
    }
}
