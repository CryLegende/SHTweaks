package org.Cry_Legende.sHTweaks;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigEditTest {

    private static final String CONFIG = """
            # En-tête
            modules:

              kittycannon:
                enabled: true

              void:
                enabled: true
                # Hauteur
                below: -50
                worlds:
                  spawn:
                    position: "0.5/65/0.5"
                    yaw: 90
                  # Arène du lundi
                  arene:
                    position: "-23.5/76/117.5"
                    yaw: -89
                sound:
                  name: ENTITY_ENDERMAN_TELEPORT # son de l'enderman

              anvilcost:
                enabled: true
                max-cost: 39
            """;

    private static final List<String> POINT = List.of("position: \"1/70/2\"", "yaw: 45", "pitch: 0");

    private static YamlConfiguration read(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    @Test
    void replacesAnEntryAndKeepsEverythingElseAsWritten() throws InvalidConfigurationException {
        String result = ConfigEdit.setEntry(CONFIG, "modules.void.worlds", "spawn", POINT);
        assertEquals(CONFIG.replace("""
                      spawn:
                        position: "0.5/65/0.5"
                        yaw: 90
                """, """
                      spawn:
                        position: "1/70/2"
                        yaw: 45
                        pitch: 0
                """), result);
    }

    @Test
    void theCommentAboveTheNextEntryStaysWithIt() throws InvalidConfigurationException {
        String result = ConfigEdit.setEntry(CONFIG, "modules.void.worlds", "spawn", POINT);
        assertTrue(result.contains("    pitch: 0\n      # Arène du lundi\n      arene:"));
    }

    @Test
    void replacesTheLastEntryOfTheSection() throws InvalidConfigurationException {
        String result = ConfigEdit.setEntry(CONFIG, "modules.void.worlds", "arene", POINT);
        YamlConfiguration yaml = read(result);
        assertEquals("1/70/2", yaml.getString("modules.void.worlds.arene.position"));
        assertEquals(0, yaml.getInt("modules.void.worlds.arene.pitch"));
        assertEquals("ENTITY_ENDERMAN_TELEPORT", yaml.getString("modules.void.sound.name"));
        assertTrue(result.contains("      # Arène du lundi\n      arene:\n        position: \"1/70/2\""));
    }

    @Test
    void addsAMissingEntryAtTheEndOfTheSection() throws InvalidConfigurationException {
        String result = ConfigEdit.setEntry(CONFIG, "modules.void.worlds", "Christmas", POINT);
        assertTrue(result.contains("        yaw: -89\n      Christmas:\n        position: \"1/70/2\"\n        yaw: 45\n"
                + "        pitch: 0\n    sound:"));
        assertEquals(45, read(result).getInt("modules.void.worlds.Christmas.yaw"));
    }

    @Test
    void fillsAnEmptySection() throws InvalidConfigurationException {
        String config = CONFIG.replaceAll("(?s)    worlds:\n.*?    sound:", "    worlds: {}\n    sound:");
        String result = ConfigEdit.setEntry(config, "modules.void.worlds", "spawn", POINT);
        assertTrue(result.contains("    worlds:\n      spawn:\n        position: \"1/70/2\""));
        assertEquals(-50, read(result).getInt("modules.void.below"));
    }

    @Test
    void quotesAWorldNameThatIsNotPlain() throws InvalidConfigurationException {
        String result = ConfigEdit.setEntry(CONFIG, "modules.void.worlds", "mon monde", POINT);
        assertEquals("1/70/2", read(result).getString("modules.void.worlds.mon monde.position"));
    }

    @Test
    void anEmojiAcrossABlockOfTheYamlReaderIsNotAnError() throws InvalidConfigurationException {
        // Le lecteur YAML lit par blocs de 1024 caractères : un émoji (deux caractères) peut tomber à cheval sur deux
        for (int before = 1018; before <= 1026; before++) {
            String config = "#" + "x".repeat(before - 1) + "\uD83C\uDF84\n" + CONFIG;
            String result = ConfigEdit.setEntry(config, "modules.void.worlds", "spawn", POINT);
            assertEquals("1/70/2", read(result).getString("modules.void.worlds.spawn.position"), "émoji au caractère " + before);
            assertTrue(ConfigEdit.removeEntry(config, "modules.void.worlds", "spawn").startsWith(config.substring(0, before + 2)));
        }
    }

    @Test
    void refusesAMissingSection() {
        assertThrows(InvalidConfigurationException.class,
                () -> ConfigEdit.setEntry(CONFIG, "modules.nothing.worlds", "spawn", POINT));
    }
}
