package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.socle.FusionYaml;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepriseCropsLootsTest {

    private static String jar() throws Exception {
        return Files.readString(Path.of("src/main/resources/modules/cropsloots.yml"), StandardCharsets.UTF_8);
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    private static final String OLD = String.join("\n",
            "# ======",
            "# SHCropsLoots",
            "# ======",
            "",
            "# Configuration des crops",
            "crops:",
            "  WHEAT:",
            "    enabled: true",
            "    exp: 2",
            "    chanceExp: 20   # % de chance de drop d'orbe d'exp",
            "    chanceItem: 0.08  # % de chance de drop d'item",
            "    drops:",
            "      poche_encre: 32 # poids",
            "      epi_recolte: 110",
            "  COCOA:",
            "    enabled: false",
            "    exp: 6",
            "    chanceExp: 30",
            "    chanceItem: 0.15",
            "",
            "# Message global affiché lors d'un drop",
            "globalMessage: \"&7&l« &bAgriculture &8&l» &7Vous avez trouvé",
            "  quelque chose !\"",
            "",
            "# Cooldown (en secondes) pour les crops spéciaux",
            "specialCooldown: 60",
            "",
            "logs:",
            "  summaryMinutes: 10",
            "  lootLines: true",
            "");

    @Test
    void keepsEveryValueUnderItsNewName() throws Exception {
        RepriseCropsLoots.Plan plan = RepriseCropsLoots.plan(OLD, jar());
        String text = plan.module();
        assertEquals(2, plan.crops());
        assertTrue(text.startsWith("# ====="), "en-tête du module");
        assertFalse(text.contains("SHCropsLoots\n"), "ancien en-tête retiré");
        assertFalse(text.contains("globalMessage"), "option abandonnée retirée");
        assertFalse(text.contains("Message global"), "et son commentaire");
        assertTrue(text.contains("enabled: true\n# Configuration des crops\ncrops:\n"), text);
        assertTrue(text.contains("    chance-exp: 20   # % de chance de drop d'orbe d'exp\n"), text);
        assertTrue(text.contains("# Cooldown (en secondes) pour les crops spéciaux\nspecial-cooldown: 60\n"), text);
        YamlConfiguration module = yaml(text);
        assertEquals(0.08, module.getDouble("crops.WHEAT.chance-item"));
        assertEquals(110, module.getInt("crops.WHEAT.drops.epi_recolte"));
        assertFalse(module.getBoolean("crops.COCOA.enabled"));
        assertEquals(10, module.getInt("logs.summary-minutes"));
        assertTrue(module.getBoolean("logs.loot-lines"));

        // Au démarrage, seule l'option nouvelle du jar s'ajoute (jamais une culture d'exemple)
        FusionYaml.Resultat merged = FusionYaml.completer(text, jar(), List.of("crops"));
        assertNull(merged.erreur);
        assertEquals(List.of("logs.folder"), merged.ajouts);
        assertEquals("SHCropsLoots", yaml(merged.texte).getString("logs.folder"));
    }

    @Test
    void copiesLootsByteForByteAndWritesTheModuleLast(@TempDir Path root) throws Exception {
        Path old = root.resolve("SHCropsLoots");
        Files.createDirectories(old);
        byte[] loots = "loots:\n  a:\n    ==: org.bukkit.inventory.ItemStack\n    v: 3578\n    type: INK_SAC\n".getBytes(StandardCharsets.UTF_8);
        Files.write(old.resolve("loots.yml"), loots);
        Files.writeString(old.resolve("config.yml"), OLD);
        Path data = root.resolve("SHTweaks");
        RepriseCropsLoots.Plan plan = RepriseCropsLoots.plan(OLD, jar());
        RepriseCropsLoots.write(data, plan.module(), old.resolve("loots.yml"), old.resolve("config.yml"));
        assertArrayEquals(loots, Files.readAllBytes(data.resolve("cropsloots/loots.yml")));
        assertEquals(plan.module(), Files.readString(data.resolve("modules/cropsloots.yml")));
        assertFalse(Files.exists(data.resolve("modules/cropsloots.yml.reprise")));
    }

    /** Sur une copie de prod : -Dshtweaks.cropsloots=dossier SHCropsLoots (config.yml). */
    @Test
    @EnabledIfSystemProperty(named = "shtweaks.cropsloots", matches = ".+")
    void prodCopy() throws Exception {
        Path folder = Path.of(System.getProperty("shtweaks.cropsloots"));
        String old = Files.readString(folder.resolve("config.yml"), StandardCharsets.UTF_8);
        RepriseCropsLoots.Plan plan = RepriseCropsLoots.plan(old, jar());
        YamlConfiguration before = yaml(old);
        YamlConfiguration after = yaml(FusionYaml.completer(plan.module(), jar(), List.of("crops")).texte);
        int checked = 0;
        for (String crop : before.getConfigurationSection("crops").getKeys(false)) {
            String a = "crops." + crop + ".";
            assertEquals(before.getBoolean(a + "enabled", false), after.getBoolean(a + "enabled", false));
            assertEquals(before.getInt(a + "exp", 0), after.getInt(a + "exp", 0));
            assertEquals(before.getInt(a + "chanceExp", 0), after.getInt(a + "chance-exp", 0));
            assertEquals(before.getDouble(a + "chanceItem", 0), after.getDouble(a + "chance-item", 0));
            assertEquals(before.isConfigurationSection(a + "drops"), after.isConfigurationSection(a + "drops"));
            if (before.isConfigurationSection(a + "drops")) {
                assertEquals(before.getConfigurationSection(a + "drops").getValues(false),
                        after.getConfigurationSection(a + "drops").getValues(false));
            }
            checked++;
        }
        assertEquals(before.getLong("specialCooldown", 60), after.getLong("special-cooldown", 60));
        assertEquals(before.getLong("logs.summaryMinutes", 10), after.getLong("logs.summary-minutes", 10));
        assertEquals(before.getBoolean("logs.lootLines", true), after.getBoolean("logs.loot-lines", true));
        System.out.println("cropsloots : " + checked + " culture(s) relues à l'identique");
        String out = System.getProperty("shtweaks.out");
        if (out != null) {
            Path target = Path.of(out).resolve("cropsloots.yml");
            Files.createDirectories(target.getParent());
            Files.writeString(target, plan.module(), StandardCharsets.UTF_8);
        }
    }
}
