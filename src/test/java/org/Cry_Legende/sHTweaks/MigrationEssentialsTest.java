package org.Cry_Legende.sHTweaks;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reprise des seize modules et des trois plugins dans essentials.yml, sur les vrais fichiers de backopale et du lobby. */
class MigrationEssentialsTest {

    private static final Path RES = Path.of("src/test/resources/migration-essentials");
    private static final Path JAR = Path.of("src/main/resources/modules/essentials.yml");

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static YamlConfiguration yaml(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    private static MigrationEssentials.Inputs inputs(String server, boolean plugins) throws IOException {
        Map<String, String> modules = new LinkedHashMap<>();
        for (String id : MigrationEssentials.MODULES.keySet()) {
            modules.put(id, read(RES.resolve(server + "/modules/" + id + ".yml")));
        }
        Map<String, String> configs = new LinkedHashMap<>();
        if (plugins) {
            configs.put("tempblocks", read(RES.resolve("plugins/SHTempBlocks.yml")));
            configs.put("loadingscreen", read(RES.resolve("plugins/SHLoadingScreen.yml")));
            configs.put("gardefous", read(RES.resolve("plugins/SHGardeFous.yml")));
        }
        return new MigrationEssentials.Inputs(read(JAR), read(RES.resolve(server + "/modules/essentials.yml")), modules, configs);
    }

    @Test
    void takesEveryValueOfBackopaleWithItsComments() throws Exception {
        MigrationEssentials.Plan plan = MigrationEssentials.plan(inputs("backopale", true));
        assertNotNull(plan);
        YamlConfiguration result = yaml(plan.essentials());
        assertEquals(19, plan.taken().size());

        // Chaque ancienne valeur se relit à l'identique dans sa section
        for (String id : MigrationEssentials.MODULES.keySet()) {
            YamlConfiguration old = yaml(read(RES.resolve("backopale/modules/" + id + ".yml")));
            Map<String, Object> want = MigrationEssentials.leaves(old);
            Map<String, Object> got = MigrationEssentials.leaves(result.getConfigurationSection(id));
            assertEquals(want, got, id);
            assertTrue(plan.taken().contains(id), id);
        }
        // Les commentaires du serveur sont gardés
        assertTrue(plan.essentials().contains("# Mondes où les enclumes ne s'usent jamais."));
        assertTrue(plan.essentials().contains("#   PLAYERS  les joueurs seulement"));

        // tempblocks : clés remises en minuscules, valeurs gardées
        ConfigurationSection temp = result.getConfigurationSection("tempblocks");
        YamlConfiguration oldTemp = yaml(read(RES.resolve("plugins/SHTempBlocks.yml")));
        assertTrue(temp.getBoolean("enabled"));
        assertEquals(oldTemp.getInt("Delay"), temp.getInt("delay"));
        assertEquals(oldTemp.getString("hologramFormat"), temp.getString("hologram-format"));
        assertEquals(oldTemp.getStringList("Regions"), temp.getStringList("regions"));
        assertEquals(List.of("spawn:1vs1"), temp.getStringList("regions"));
        assertEquals(oldTemp.getStringList("Blacklist"), temp.getStringList("blacklist"));
        assertTrue(temp.getStringList("blacklist").size() > 20);
        assertFalse(temp.contains("Delay"));

        // legacyitems : SHGardeFous tournait, la relecture des anciens objets aussi
        assertTrue(result.getBoolean("legacyitems.enabled"));
        // gardefous : sans les anciens textes ni la liste de JSON, avec ses interrupteurs
        ConfigurationSection guard = result.getConfigurationSection("gardefous");
        assertTrue(guard.getBoolean("enabled"));
        assertFalse(guard.contains("prefix"));
        assertFalse(guard.contains("messages"));
        assertFalse(guard.contains("json-a-verifier"));
        assertTrue(guard.getBoolean("bloquer-crafter"));
        assertFalse(guard.getBoolean("barre-localisation"));
        assertEquals(8.0, guard.getDouble("lance-degats-max-joueur"));
        assertEquals(List.of("OOZING", "WEAVING", "INFESTED", "WIND_CHARGED"), guard.getStringList("potions-bloquees"));
        assertTrue(plan.essentials().contains("# Crafter : ne peut être ni posé ni utilisé"));

        // loadingscreen : tel quel
        ConfigurationSection screen = result.getConfigurationSection("loadingscreen");
        assertTrue(screen.getBoolean("enabled"));
        assertEquals("1.21.5", screen.getString("minimum-client-version"));
        assertEquals(List.of("."), screen.getStringList("excluded-name-prefixes"));
        assertEquals(40, screen.getInt("max-wait-ticks"));

        // La fonction du serveur d'avant (zones) et l'état du module sont gardés
        assertEquals(MigrationEssentials.leaves(yaml(read(RES.resolve("backopale/modules/essentials.yml"))).getConfigurationSection("zones")),
                MigrationEssentials.leaves(result.getConfigurationSection("zones")));
        assertEquals(yaml(read(RES.resolve("backopale/modules/essentials.yml"))).getBoolean("enabled"), result.getBoolean("enabled"));
    }

    @Test
    void writesTheResultsToTargetForReading() throws Exception {
        Files.createDirectories(Path.of("target/migration"));
        Files.writeString(Path.of("target/migration/backopale.yml"), MigrationEssentials.plan(inputs("backopale", true)).essentials());
        Files.writeString(Path.of("target/migration/lobby.yml"), MigrationEssentials.plan(inputs("lobby", false)).essentials());
    }

    @Test
    void thereAreNoLeftoversAndEveryFunctionOfTheJarIsThere() throws Exception {
        MigrationEssentials.Plan plan = MigrationEssentials.plan(inputs("backopale", true));
        YamlConfiguration result = yaml(plan.essentials());
        YamlConfiguration jar = yaml(read(JAR));
        assertEquals(jar.getKeys(false), result.getKeys(false));
        // L'en-tête et l'ordre sont ceux du jar
        assertTrue(plan.essentials().startsWith(read(JAR).substring(0, 400)));
        List<String> order = MigrationEssentials.sections(plan.essentials().lines().toList()).stream()
                .map(MigrationEssentials.Section::key).toList();
        List<String> jarOrder = MigrationEssentials.sections(read(JAR).lines().toList()).stream()
                .map(MigrationEssentials.Section::key).toList();
        assertEquals(jarOrder, order);
    }

    @Test
    void lobbyKeepsEverythingOffAndNothingNewComesOn() throws Exception {
        MigrationEssentials.Plan plan = MigrationEssentials.plan(inputs("lobby", false));
        assertNotNull(plan);
        YamlConfiguration result = yaml(plan.essentials());
        for (String id : MigrationEssentials.MODULES.keySet()) {
            assertFalse(result.getBoolean(id + ".enabled"), id + " était coupé");
        }
        // Pas de plugin sur le lobby : leurs fonctions restent coupées
        for (String function : List.of("tempblocks", "loadingscreen", "gardefous")) {
            assertFalse(result.getBoolean(function + ".enabled"), function);
            assertTrue(plan.defaulted().contains(function), function);
        }
        // La relecture des anciens objets venait de SHGardeFous : absent du lobby, elle y reste coupée
        assertFalse(result.getBoolean("legacyitems.enabled"));
        // zones, seule fonction du lobby, garde son état
        assertTrue(result.getBoolean("zones.enabled"));
        assertTrue(result.getBoolean("enabled"));
    }

    @Test
    void modulesWithoutAFileKeepTheirStateOfBefore() throws Exception {
        MigrationEssentials.Inputs in = inputs("backopale", false);
        Map<String, String> modules = new LinkedHashMap<>(in.modules());
        modules.remove("pets");
        modules.remove("eggs");
        MigrationEssentials.Plan plan = MigrationEssentials.plan(new MigrationEssentials.Inputs(in.jar(), in.server(), modules, in.configs()));
        YamlConfiguration result = yaml(plan.essentials());
        // pets tournait sans fichier (réglages du jar), eggs était coupé
        assertTrue(result.getBoolean("pets.enabled"));
        assertFalse(result.getBoolean("eggs.enabled"));
        assertTrue(plan.defaulted().containsAll(List.of("pets", "eggs")));
    }

    @Test
    void runningItAgainOnItsOwnResultChangesNothing() throws Exception {
        MigrationEssentials.Inputs in = inputs("backopale", true);
        MigrationEssentials.Plan plan = MigrationEssentials.plan(in);
        // Plus d'ancien fichier : rien à reprendre
        assertNull(MigrationEssentials.plan(new MigrationEssentials.Inputs(read(JAR), plan.essentials(), Map.of(), Map.of())));
        // Anciens fichiers revenus à côté d'un essentials.yml déjà complet (arrêt entre l'écriture et le retrait) :
        // la section déjà là fait foi, le texte ne change pas
        MigrationEssentials.Plan again = MigrationEssentials.plan(new MigrationEssentials.Inputs(read(JAR), plan.essentials(),
                in.modules(), in.configs()));
        assertEquals(plan.essentials(), again.essentials());
    }

    @Test
    void refusesWhatItCannotReadBack() throws Exception {
        MigrationEssentials.Inputs in = inputs("backopale", true);
        Map<String, String> broken = new LinkedHashMap<>(in.modules());
        broken.put("eggs", "enabled: true\nworlds: [a\n");
        assertThrows(MigrationEssentials.Echec.class,
                () -> MigrationEssentials.plan(new MigrationEssentials.Inputs(in.jar(), in.server(), broken, in.configs())));
        // Une section du serveur que cette version ne connaît pas : rien n'est écrit
        assertThrows(MigrationEssentials.Echec.class, () -> MigrationEssentials.plan(new MigrationEssentials.Inputs(in.jar(),
                in.server() + "\nmystere:\n  enabled: true\n", in.modules(), in.configs())));
        // Un module sans enabled
        Map<String, String> noEnabled = new LinkedHashMap<>(in.modules());
        noEnabled.put("pets", "# vide\nworlds: []\n");
        assertThrows(MigrationEssentials.Echec.class,
                () -> MigrationEssentials.plan(new MigrationEssentials.Inputs(in.jar(), in.server(), noEnabled, in.configs())));
    }

    @Test
    void windowsLineEndingsAreKept() throws Exception {
        MigrationEssentials.Inputs in = inputs("lobby", false);
        MigrationEssentials.Plan plan = MigrationEssentials.plan(new MigrationEssentials.Inputs(
                read(JAR).replace("\n", "\r\n"), in.server(), in.modules(), in.configs()));
        assertTrue(plan.essentials().contains("\r\n"));
        assertFalse(plan.essentials().replace("\r\n", "").contains("\n"));
        assertFalse(yaml(plan.essentials()).getBoolean("eggs.enabled"));
    }

    @Test
    void writesNextToTheFileThenReplacesItAtOnce(@org.junit.jupiter.api.io.TempDir Path folder) throws Exception {
        Path file = folder.resolve("modules/essentials.yml");
        MigrationEssentials.write(file, "enabled: true\n", null);
        MigrationEssentials.write(file, "enabled: false\n", null);
        assertEquals("enabled: false\n", read(file));
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count());
        }
    }
}
