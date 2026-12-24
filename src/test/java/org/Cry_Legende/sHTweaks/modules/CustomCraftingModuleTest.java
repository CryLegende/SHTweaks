package org.Cry_Legende.sHTweaks.modules;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomCraftingModuleTest {

    @Test
    void onlyShapesTheGameAcceptsAreKept() {
        assertTrue(CustomCraftingModule.rectangular(List.of("F F", "FCF", " F ")));
        assertTrue(CustomCraftingModule.rectangular(List.of("A")));
        assertTrue(CustomCraftingModule.rectangular(List.of("AB", "BA")));
        assertFalse(CustomCraftingModule.rectangular(List.of("FFF", "FF", "FFF")), "lignes de longueurs différentes");
        assertFalse(CustomCraftingModule.rectangular(List.of("FFFF")), "quatre signes");
        assertFalse(CustomCraftingModule.rectangular(List.of("F", "F", "F", "F")), "quatre lignes");
        assertFalse(CustomCraftingModule.rectangular(List.of("", "")));
        assertFalse(CustomCraftingModule.rectangular(List.of()));
    }
}
