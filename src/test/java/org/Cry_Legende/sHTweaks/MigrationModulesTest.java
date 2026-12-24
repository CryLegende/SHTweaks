package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.socle.FusionYaml;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MigrationModulesTest {

    private static final Path RESOURCES = Path.of("src/main/resources");

    /** Sections de contenu de chaque module, comme dans SHTweaks. */
    private static final Map<String, List<String>> CONTENTS = Map.of(
            "redstonelimit", List.of("per-block-types"), "ambientsounds", List.of("sounds"),
            "void", List.of("worlds"), "mobmoney", List.of("mobs"),
            "elevage", List.of("profiles", "worlds", "exclusions"), "eggs", List.of("worlds"));

    private static Map<String, String> jarModules() throws IOException {
        Map<String, String> modules = new HashMap<>();
        try (Stream<Path> files = Files.list(RESOURCES.resolve("modules"))) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                modules.put(name.substring(0, name.length() - 4), Files.readString(file, StandardCharsets.UTF_8));
            }
        }
        // Modules devenus fonctions d'essentials : plus de fichier dans le jar, la 2.0 doit pourtant les déplacer
        for (String id : MigrationModules.OLD_MODULES) {
            modules.putIfAbsent(id, "# =====\n#  SHTweaks · module " + id + "\n# =====\n\nenabled: true\n");
        }
        return modules;
    }

    private static String jarConfig() throws IOException {
        return Files.readString(RESOURCES.resolve("config.yml"), StandardCharsets.UTF_8);
    }

    private static YamlConfiguration yaml(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    @Test
    void movesEachSectionWithItsCommentsAndLeavesOnlyTheCommonPart() throws Exception {
        String config = String.join("\n",
                "# vieil en-tête",
                "modules:",
                "",
                "  items:",
                "    enabled: true",
                "    # Items qui restent destructibles.",
                "    excluded:",
                "      - CACTUS",
                "",
                "  # Remarque du staff sur les enclumes",
                "  anvils:",
                "    enabled: false",
                "    worlds:",
                "    - spawn",
                "  ambientsounds:",
                "    sounds:",
                "      a:",
                "        sound: \"X\"",
                "        replayEvery: 750 # 37,5 secondes",
                "");
        MigrationModules.Plan plan = MigrationModules.plan(config, jarConfig(), jarModules());
        assertNotNull(plan);
        assertEquals(List.of("items", "anvils", "ambientsounds"), plan.moved());

        String items = plan.files().get("items");
        assertTrue(items.startsWith("# ====="), "en-tête du jar");
        assertTrue(items.contains("enabled: true\n# Items qui restent destructibles.\nexcluded:\n  - CACTUS\n"), items);

        String anvils = plan.files().get("anvils");
        assertTrue(anvils.contains("# Remarque du staff sur les enclumes\nenabled: false\nworlds:\n- spawn\n"), anvils);
        assertFalse(yaml(anvils).getBoolean("enabled"));

        // Section sans enabled : il est écrit avec l'état d'avant (ambientsounds tournait sans)
        String sounds = plan.files().get("ambientsounds");
        assertTrue(sounds.contains("enabled: true\nsounds:\n  a:\n    sound: \"X\"\n    replayEvery: 750 # 37,5 secondes\n"), sounds);

        // Modules sans section : coupés, sauf ceux qui tournaient avec les réglages du jar
        assertFalse(yaml(plan.files().get("crops")).getBoolean("enabled"));
        assertTrue(yaml(plan.files().get("void")).getBoolean("enabled"));
        assertEquals(MigrationModules.OLD_MODULES.size(), plan.files().size());
        assertFalse(plan.files().containsKey("cropsloots"), "un module nouveau n'est pas déplacé");

        assertEquals(jarConfig(), plan.config());
        assertFalse(yaml(plan.config()).contains("modules"));
    }

    @Test
    void keepsWindowsLineEndingsAndOtherTopLevelKeys() throws Exception {
        String config = "modules:\r\n  items:\r\n    enabled: true\r\nautre: 3\r\n";
        MigrationModules.Plan plan = MigrationModules.plan(config, jarConfig(), jarModules());
        assertNotNull(plan);
        assertTrue(plan.files().get("items").contains("enabled: true\r\n"));
        assertEquals("autre: 3\r\n", plan.config());
    }

    @Test
    void nothingToDoWithoutModulesSection() throws Exception {
        assertNull(MigrationModules.plan(jarConfig(), jarConfig(), jarModules()));
        assertFalse(MigrationModules.pending(jarConfig()));
    }

    @Test
    void refusesAModuleWrittenOnOneLine() {
        String config = "modules:\n  items: {enabled: true}\n";
        assertThrows(MigrationModules.Echec.class, () -> MigrationModules.plan(config, jarConfig(), jarModules()));
    }

    @Test
    void writesEverythingThenConfigLast(@org.junit.jupiter.api.io.TempDir Path folder) throws Exception {
        Files.writeString(folder.resolve("config.yml"), "modules:\n  items:\n    enabled: false\n");
        MigrationModules.Plan plan = MigrationModules.plan(Files.readString(folder.resolve("config.yml")), jarConfig(), jarModules());
        MigrationModules.apply(folder, plan);
        assertEquals(plan.config(), Files.readString(folder.resolve("config.yml")));
        assertFalse(yaml(Files.readString(folder.resolve("modules/items.yml"))).getBoolean("enabled"));
        try (Stream<Path> left = Files.list(folder.resolve("modules"))) {
            assertTrue(left.noneMatch(path -> path.toString().endsWith(".migration")));
        }
        // Une seconde fois : plus rien à faire
        assertNull(MigrationModules.plan(Files.readString(folder.resolve("config.yml")), jarConfig(), jarModules()));
    }

    @Test
    void aSectionBackInConfigNeverOverwritesModuleFiles(@org.junit.jupiter.api.io.TempDir Path folder) throws Exception {
        String old = "modules:\n  items:\n    enabled: false\n  void:\n    enabled: true\n    below: -60\n";
        Files.writeString(folder.resolve("config.yml"), old);
        MigrationModules.Plan first = MigrationModules.plan(old, jarConfig(), jarModules());
        MigrationModules.apply(folder, first);
        // Arrêt au milieu : config.yml a encore sa section, les fichiers sont ceux qu'on écrirait, on peut refaire
        assertTrue(MigrationModules.conflicts(folder, first).isEmpty());
        // Un outil remet une section dans le nouveau config.yml : aucun fichier de module ne doit être réécrit
        String back = Files.readString(folder.resolve("config.yml")) + "modules:\n  void:\n    worlds:\n      events:\n        position: \"0/1/0\"\n";
        MigrationModules.Plan again = MigrationModules.plan(back, jarConfig(), jarModules());
        assertNotNull(again);
        assertFalse(MigrationModules.conflicts(folder, again).isEmpty());
        assertEquals(-60, yaml(Files.readString(folder.resolve("modules/void.yml"))).getInt("below"));
    }

    /**
     * Sur des copies des config.yml de prod (-Dshtweaks.prod=dossier avec &lt;serveur&gt;/config.yml,
     * -Dshtweaks.oldjar=config.yml du jar d'avant, -Dshtweaks.out=dossier où écrire le résultat) : chaque valeur lue
     * avant (fichier du serveur, valeurs du jar d'avant pour ce qui manque) se lit à l'identique après (fichier du
     * module complété comme au démarrage, valeurs du jar pour ce qui manque, hors sections de contenu).
     */
    @Test
    @EnabledIfSystemProperty(named = "shtweaks.prod", matches = ".+")
    void prodCopiesReadTheSameValues() throws Exception {
        Path prod = Path.of(System.getProperty("shtweaks.prod"));
        YamlConfiguration oldJar = yaml(Files.readString(Path.of(System.getProperty("shtweaks.oldjar")), StandardCharsets.UTF_8));
        Map<String, String> jarModules = jarModules();
        List<Path> servers;
        try (Stream<Path> list = Files.list(prod)) {
            servers = list.filter(path -> Files.exists(path.resolve("config.yml"))).sorted().toList();
        }
        assertFalse(servers.isEmpty());
        for (Path server : servers) {
            String text = Files.readString(server.resolve("config.yml"), StandardCharsets.UTF_8);
            MigrationModules.Plan plan = MigrationModules.plan(text, jarConfig(), jarModules);
            assertNotNull(plan, server.toString());
            YamlConfiguration before = yaml(text);
            before.setDefaults(oldJar);
            int compared = 0;
            for (Map.Entry<String, String> file : plan.files().entrySet()) {
                String id = file.getKey();
                List<String> contents = CONTENTS.getOrDefault(id, List.of());
                FusionYaml.Resultat merged = FusionYaml.completer(file.getValue(), jarModules.get(id), contents);
                assertNull(merged.erreur, id + " : " + merged.erreur);
                assertTrue(merged.ajouts.isEmpty(), server.getFileName() + " " + id + " : options ajoutées " + merged.ajouts);
                YamlConfiguration after = yaml(merged.texte);
                YamlConfiguration jar = yaml(jarModules.get(id));
                for (String content : contents) {
                    jar.set(content, null);
                }
                after.setDefaults(jar);
                ConfigurationSection old = before.getConfigurationSection("modules." + id);
                ConfigurationSection oldDefaults = oldJar.getConfigurationSection("modules." + id);
                Set<String> paths = new LinkedHashSet<>(old.getKeys(true));
                paths.addAll(oldDefaults.getKeys(true));
                paths.addAll(after.getKeys(true));
                paths.addAll(yaml(jarModules.get(id)).getKeys(true));
                for (String path : paths) {
                    if (unread(path, contents, old)) {
                        continue;
                    }
                    Object a = old.get(path);
                    Object b = after.get(path);
                    if (a instanceof ConfigurationSection && b instanceof ConfigurationSection) {
                        continue;
                    }
                    assertTrue(Objects.equals(a, b), server.getFileName() + " " + id + " › " + path + " : " + a + " ≠ " + b);
                    compared++;
                }
            }
            System.out.println(server.getFileName() + " : " + plan.moved().size() + " module(s) déplacés, "
                    + compared + " valeur(s) relues à l'identique");
            String out = System.getProperty("shtweaks.out");
            if (out != null) {
                Path target = Path.of(out).resolve(server.getFileName().toString());
                Files.createDirectories(target);
                Files.writeString(target.resolve("config.yml"), text, StandardCharsets.UTF_8);
                MigrationModules.apply(target, plan);
            }
        }
    }

    /**
     * Chemin qu'aucun module ne lit : une entrée de contenu que le serveur n'a pas (les modules ne parcourent que
     * les entrées du fichier).
     */
    private static boolean unread(String path, List<String> contents, ConfigurationSection server) {
        for (String content : contents) {
            if (path.startsWith(content + ".")) {
                String entry = path.substring(content.length() + 1).split("\\.")[0];
                ConfigurationSection own = server.getConfigurationSection(content);
                return own == null || !own.getKeys(false).contains(entry);
            }
        }
        return false;
    }
}
