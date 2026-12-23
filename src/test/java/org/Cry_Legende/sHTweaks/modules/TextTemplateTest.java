package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextTemplateTest {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private static String filled(String message, Component item, String count) {
        return LEGACY.serialize(new TextTemplate(LEGACY.deserialize(message)).fill("item", item, "count", Component.text(count)));
    }

    @Test
    void variablesTakeTheColourAroundThem() {
        assertEquals("&ePierre taillée &7: il en reste &e1 240",
                filled("&e{item} &7: il en reste &e{count}", Component.text("Pierre taillée"), "1 240"));
    }

    @Test
    void aValueIsNeverReadAsColourCodes() {
        Component text = new TextTemplate(LEGACY.deserialize("&e{item} &7: {count}")).fill("item", Component.text("&cMa {count} pierre"),
                "count", Component.text("3"));
        assertEquals("&cMa {count} pierre", ((net.kyori.adventure.text.TextComponent) text.children().get(0)).content());
        assertEquals(NamedTextColor.YELLOW, text.children().get(0).color());
    }

    @Test
    void aColouredNameKeepsItsColour() {
        assertEquals("&cRubis&6 &7: plus que &63", filled("&6{item} &7: plus que &6{count}", Component.text("Rubis", NamedTextColor.RED), "3"));
    }

    @Test
    void unknownVariablesAndLoneBracesStay() {
        assertEquals("{autre} 3 {", filled("{autre} {count} {", Component.empty(), "3"));
        assertTrue(new TextTemplate(Component.empty()).isEmpty());
        assertFalse(new TextTemplate(Component.text("a")).isEmpty());
    }

    @Test
    void numbersAreGroupedByThousands() {
        assertEquals("0", TextTemplate.grouped(0));
        assertEquals("999", TextTemplate.grouped(999));
        assertEquals("1 240", TextTemplate.grouped(1240));
        assertEquals("123 456 789", TextTemplate.grouped(123456789));
        assertEquals("-12 000", TextTemplate.grouped(-12000));
        assertEquals("-123 000", TextTemplate.grouped(-123000));
    }
}
