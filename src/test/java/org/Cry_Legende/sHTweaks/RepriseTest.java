package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.socle.FusionYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reprise des fichiers des anciens plugins par les modules, sur des copies des fichiers réels des serveurs (dossier
 * src/test/resources/reprise, données remplacées par des exemples) : valeurs relues à l'identique, données copiées
 * telles quelles, textes de messages.yml gardés, rejouée sans aucun changement.
 */
class RepriseTest {

    private static final Path RESOURCES = Path.of("src/test/resources/reprise");
    private static final Path MAIN = Path.of("src/main/resources");

    /** Contexte de reprise sur un dossier temporaire : le jar est le dossier src/main/resources. */
    private static Reprise.Context context(Path data) {
        return new Reprise.Context() {
            @Override
            public Path dataFolder() {
                return data;
            }

            @Override
            public String bundled(String name) throws IOException {
                Path file = MAIN.resolve(name);
                return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
            }

            @Override
            public Logger logger() {
                return Logger.getLogger("RepriseTest");
            }
        };
    }

    @Test
    void anEmojiAcrossABlockOfTheYamlReaderIsNotAnError() throws Exception {
        for (int before = 1018; before <= 1026; before++) {
            String text = "#" + "x".repeat(before - 1) + "\uD83C\uDF84\nenabled: true\n";
            assertEquals(Map.of("enabled", true), Reprise.leaves(text, "essai.yml"), "émoji au caractère " + before);
        }
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.toList()) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target);
                }
            }
        }
    }

    /** Serveur de test : plugins/<Ancien> copié depuis les fichiers réels, plugins/SHTweaks vide. */
    private static Path serverWith(Path root, Path source, String... folders) throws IOException {
        Path plugins = root.resolve("plugins");
        Files.createDirectories(plugins.resolve("SHTweaks"));
        for (String folder : folders) {
            copyTree(source.resolve(folder), plugins.resolve(folder));
        }
        return plugins;
    }

    private static Map<String, Object> leaves(Path file) throws Exception {
        return Reprise.leaves(Files.readString(file, StandardCharsets.UTF_8), file.toString());
    }

    private static String fileText(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    @Test
    void chaqueModuleReprendSonAncienPluginEtRejoueNeChangeRien(@TempDir Path temp) throws Exception {
        Path plugins = serverWith(temp, RESOURCES, "SHFKey", "SHJumpPads", "SHAutoTool", "SHCustomCrafting",
                "SHIslandQueue", "SHSnow", "SHAppleTree");
        Path data = plugins.resolve("SHTweaks");
        Files.copy(RESOURCES.resolve("playerinteract.yml"), Files.createDirectories(data.resolve("modules")).resolve("playerinteract.yml"));
        Reprise.Context context = context(data);

        for (Reprise.Spec spec : RepriseSpecs.ALL) {
            assertTrue(Reprise.run(context, spec), spec.module());
            Path module = data.resolve("modules/" + spec.module() + ".yml");
            assertTrue(Files.exists(module), spec.module() + " : fichier du module");
            Map<String, Object> values = leaves(module);
            assertEquals(Boolean.TRUE, values.get("enabled"), spec.module());
        }
        // L'ancien module playerinteract est parti, ses valeurs sont dans raccourcis
        assertFalse(Files.exists(data.resolve("modules/playerinteract.yml")));
        Map<String, Object> raccourcis = leaves(data.resolve("modules/raccourcis.yml"));
        assertEquals(Boolean.TRUE, raccourcis.get("touche-f.enabled"));
        assertEquals(Boolean.TRUE, raccourcis.get("interaction.enabled"));
        assertEquals(List.of("spawn", "SuperiorWorld"), raccourcis.get("interaction.whitelist-worlds"));
        assertEquals("2026-11-30", raccourcis.get("touche-f.menu.nouveaux-depuis"));
        assertEquals(Boolean.FALSE, raccourcis.get("touche-f.actions.staff.as-op") == null ? Boolean.FALSE : raccourcis.get("touche-f.actions.staff.as-op"));
        assertNull(raccourcis.get("touche-f.list-max"));
        assertTrue(raccourcis.keySet().stream().noneMatch(key -> key.endsWith(".asOP")));

        // Données copiées telles quelles
        assertArrayEquals(Files.readAllBytes(RESOURCES.resolve("SHFKey/data.yml")), Files.readAllBytes(data.resolve("raccourcis/data.yml")));
        assertArrayEquals(Files.readAllBytes(RESOURCES.resolve("SHAutoTool/disabled_players.txt")),
                Files.readAllBytes(data.resolve("autotool/disabled_players.txt")));
        assertArrayEquals(Files.readAllBytes(RESOURCES.resolve("SHJumpPads/jumppads.yml")), Files.readAllBytes(data.resolve("jumppads/pads.yml")));

        // Les anciens fichiers restent en place (le crochet les range au démarrage suivant)
        assertTrue(Files.exists(plugins.resolve("SHFKey/config.yml")));

        // Les fichiers obtenus, pour les relire à la main
        Path sample = Path.of("target/reprise-sample");
        if (Files.exists(sample)) {
            try (Stream<Path> old = Files.walk(sample)) {
                for (Path file : old.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(file);
                }
            }
        }
        copyTree(data, sample);

        // Rejouée : aucun fichier ne change
        Map<Path, byte[]> before = snapshot(data);
        for (Reprise.Spec spec : RepriseSpecs.ALL) {
            assertTrue(Reprise.run(context, spec), spec.module());
        }
        assertEquals(before.keySet(), snapshot(data).keySet());
        for (Map.Entry<Path, byte[]> entry : before.entrySet()) {
            assertArrayEquals(entry.getValue(), Files.readAllBytes(entry.getKey()), entry.getKey().toString());
        }
    }

    @Test
    void lesTextesDuServeurSontGardesEtTousLesAutresSontCeuxDuJar(@TempDir Path temp) throws Exception {
        Path plugins = serverWith(temp, RESOURCES, "SHFKey", "SHJumpPads", "SHAutoTool", "SHCustomCrafting",
                "SHIslandQueue", "SHSnow", "SHAppleTree");
        Path data = plugins.resolve("SHTweaks");
        Reprise.Context context = context(data);
        for (Reprise.Spec spec : RepriseSpecs.ALL) {
            assertTrue(Reprise.run(context, spec), spec.module());
        }
        Map<String, Object> jar = Reprise.leaves(fileText(MAIN.resolve("messages.yml")), "messages.yml du jar");
        Map<String, Object> server = leaves(data.resolve("messages.yml"));
        for (Reprise.Spec spec : RepriseSpecs.ALL) {
            Map<String, Object> old = Reprise.leaves(fileText(plugins.resolve(spec.folder() + "/messages.yml")), spec.folder());
            for (Map.Entry<String, String> key : spec.messages().entrySet()) {
                Object oldValue = old.get(key.getKey());
                String path = spec.module() + "." + key.getValue();
                if (oldValue == null) {
                    // Le serveur n'avait pas ce texte : celui du jar
                    assertEquals(jar.get(path), server.getOrDefault(path, jar.get(path)), path);
                } else {
                    // Ce que le serveur affichait, au nom des variables près, reste ce qu'il affiche
                    assertEquals(Reprise.variables((String) oldValue), server.getOrDefault(path, jar.get(path)), path);
                }
            }
        }
        // Rien d'autre de messages.yml n'a changé : toutes les clés du jar sont encore là ou complétées
        for (Map.Entry<String, Object> entry : server.entrySet()) {
            assertNotNull(jar.get(entry.getKey()), entry.getKey());
        }
    }

    @Test
    void lobbySansLesAutresPluginsGardeLesModulesCoupes(@TempDir Path temp) throws Exception {
        Path plugins = temp.resolve("plugins");
        Files.createDirectories(plugins.resolve("SHTweaks/modules"));
        copyTree(RESOURCES.resolve("lobby/SHFKey"), plugins.resolve("SHFKey"));
        Reprise.Context context = context(plugins.resolve("SHTweaks"));
        for (Reprise.Spec spec : RepriseSpecs.ALL) {
            assertTrue(Reprise.run(context, spec), spec.module());
        }
        Path data = plugins.resolve("SHTweaks");
        assertTrue(Files.exists(data.resolve("modules/raccourcis.yml")));
        Map<String, Object> raccourcis = leaves(data.resolve("modules/raccourcis.yml"));
        assertEquals(Boolean.TRUE, raccourcis.get("enabled"));
        assertEquals(Boolean.TRUE, raccourcis.get("touche-f.enabled"));
        assertEquals(Boolean.FALSE, raccourcis.get("interaction.enabled"));
        assertEquals(Boolean.FALSE, raccourcis.get("touche-f.menu.actif"));
        // Les modules sans ancien plugin n'ont pas de fichier : ils démarreront coupés depuis le jar
        for (String module : List.of("jumppads", "autotool", "customcrafting", "islandqueue", "snow", "appletree")) {
            assertFalse(Files.exists(data.resolve("modules/" + module + ".yml")), module);
        }
    }

    @Test
    void uneReprisePartielleSeRefaitEtUnFichierIllisibleNeRienEcrit(@TempDir Path temp) throws Exception {
        Path plugins = serverWith(temp, RESOURCES, "SHSnow");
        Path data = plugins.resolve("SHTweaks");
        Files.writeString(plugins.resolve("SHSnow/config.yml"), "worlds:\n  - [oups\n", StandardCharsets.UTF_8);
        Reprise.Context context = context(data);
        assertFalse(Reprise.run(context, RepriseSpecs.SNOW));
        assertFalse(Files.exists(data.resolve("modules/snow.yml")));
        // Le fichier corrigé : la reprise se fait au démarrage suivant
        Files.copy(RESOURCES.resolve("SHSnow/config.yml"), plugins.resolve("SHSnow/config.yml"),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertTrue(Reprise.run(context, RepriseSpecs.SNOW));
        Map<String, Object> snow = leaves(data.resolve("modules/snow.yml"));
        assertEquals(List.of("spawn", "Christmas"), snow.get("worlds"));
        assertEquals(14, ((Number) snow.get("lod.distance")).intValue());
    }

    @Test
    void lesOptionsAbandonneesDisparaissentEtLesAutresRestentCommeEcrites(@TempDir Path temp) throws Exception {
        Path plugins = serverWith(temp, RESOURCES, "SHJumpPads", "SHAutoTool");
        Path data = plugins.resolve("SHTweaks");
        Reprise.Context context = context(data);
        assertTrue(Reprise.run(context, RepriseSpecs.JUMPPADS));
        assertTrue(Reprise.run(context, RepriseSpecs.AUTOTOOL));
        Map<String, Object> pads = leaves(data.resolve("modules/jumppads.yml"));
        assertTrue(pads.keySet().stream().noneMatch(key -> key.equals("prefix") || key.startsWith("messages.")));
        assertEquals(50, ((Number) pads.get("max-power")).intValue());
        Map<String, Object> autotool = leaves(data.resolve("modules/autotool.yml"));
        assertTrue(autotool.keySet().stream().noneMatch(key -> key.startsWith("messages.")));
        assertEquals("whitelist", autotool.get("worlds.mode"));
        assertEquals(List.of("SuperiorWorld"), autotool.get("worlds.list"));
        // En-tête du jar, pas celui de l'ancien plugin
        String text = fileText(data.resolve("modules/autotool.yml"));
        assertTrue(text.startsWith("# ====="));
        assertTrue(text.contains("SHTweaks · module autotool"));
        assertFalse(text.contains("Plugin : change automatiquement"));
    }

    @Test
    void lesModulesPrisSurLeJarSeLisentEtSeCompletentSansErreur() throws Exception {
        for (String module : List.of("raccourcis", "jumppads", "autotool", "customcrafting", "islandqueue", "snow", "appletree")) {
            String jar = fileText(MAIN.resolve("modules/" + module + ".yml"));
            Map<String, Object> values = Reprise.leaves(jar, module);
            assertEquals(Boolean.FALSE, values.get("enabled"), module);
            FusionYaml.Resultat fusion = FusionYaml.completer(jar, jar, List.of());
            assertNull(fusion.erreur, module);
        }
        // Les messages du jar se lisent et chaque module y a sa section
        Map<String, Object> messages = Reprise.leaves(fileText(MAIN.resolve("messages.yml")), "messages.yml");
        for (String module : List.of("raccourcis", "jumppads", "autotool", "customcrafting", "islandqueue", "snow", "appletree")) {
            assertTrue(messages.keySet().stream().anyMatch(key -> key.startsWith(module + ".")), module);
        }
    }

    /** Une écriture de messages.yml ne touche que la section du module et rend le texte demandé. */
    @Test
    void ecritureDeMessagesDansUneSectionExistanteOuNouvelle() throws Exception {
        String base = "a:\n  x: 'un'\n  y: 'deux'\n\nb:\n  z: trois\n";
        String nouvelle = Reprise.withMessages(base, "c", Map.of("k", "l'apostrophe", "m", "ligne\nsuivante"));
        Map<String, Object> values = Reprise.leaves(nouvelle, "texte");
        assertEquals("l'apostrophe", values.get("c.k"));
        assertEquals("ligne\nsuivante", values.get("c.m"));
        assertEquals("deux", values.get("a.y"));
        String existante = Reprise.withMessages(base, "a", Map.of("y", "autre"));
        Map<String, Object> changed = Reprise.leaves(existante, "texte");
        assertEquals("autre", changed.get("a.y"));
        assertEquals("un", changed.get("a.x"));
        assertEquals("trois", changed.get("b.z"));
        // Rejouée : même texte
        assertEquals(existante, Reprise.withMessages(existante, "a", Map.of("y", "autre")));
    }

    /** Le messages.yml d'un serveur en 2.2 : la reprise écrit ses textes, puis le jar complète le reste de chaque section. */
    @Test
    void lesTextesReprisSeCompletentAvecLeJarSansRienPerdre(@TempDir Path temp) throws Exception {
        Path plugins = serverWith(temp, RESOURCES, "SHJumpPads", "SHAutoTool", "SHSnow");
        Path data = plugins.resolve("SHTweaks");
        Files.copy(RESOURCES.resolve("messages-2.2.yml"), data.resolve("messages.yml"));
        Reprise.Context context = context(data);
        for (Reprise.Spec spec : List.of(RepriseSpecs.JUMPPADS, RepriseSpecs.AUTOTOOL, RepriseSpecs.SNOW)) {
            assertTrue(Reprise.run(context, spec), spec.module());
        }
        String server = fileText(data.resolve("messages.yml"));
        String jar = fileText(MAIN.resolve("messages.yml"));
        FusionYaml.Resultat fusion = FusionYaml.completer(server, jar, List.of());
        assertNull(fusion.erreur);
        Map<String, Object> merged = Reprise.leaves(fusion.texte, "messages.yml complété");
        Map<String, Object> before = Reprise.leaves(server, "messages.yml");
        // Ce que le serveur avait ne bouge pas
        for (Map.Entry<String, Object> entry : before.entrySet()) {
            assertEquals(entry.getValue(), merged.get(entry.getKey()), entry.getKey());
        }
        // Les textes de l'ancien serveur sont ceux de la section du module
        Map<String, Object> old = Reprise.leaves(fileText(plugins.resolve("SHJumpPads/messages.yml")), "old");
        assertEquals(Reprise.variables((String) old.get("deleted")), merged.get("jumppads.deleted"));
        assertEquals(Reprise.variables((String) old.get("created")), merged.get("jumppads.created"));
        // Les clés nouvelles du jar arrivent
        assertNotNull(merged.get("jumppads.stats"));
        assertNotNull(merged.get("raccourcis.usage"));
        assertEquals(Reprise.leaves(jar, "jar").keySet(), merged.keySet());
    }

    /**
     * Sur des copies des fichiers réels des serveurs, relevées après la migration 2.2 (-Dreprise.reel=dossier avec un
     * sous-dossier par serveur, chacun avec plugins/) : chaque reprise réussit, les textes de messages.yml gardés sont
     * ceux que voyait le serveur, rejouée elle ne change rien.
     */
    @Test
    @EnabledIfSystemProperty(named = "reprise.reel", matches = ".+")
    void surLesFichiersReelsDesServeurs(@TempDir Path temp) throws Exception {
        Path reel = Path.of(System.getProperty("reprise.reel"));
        try (Stream<Path> servers = Files.list(reel)) {
            for (Path server : servers.filter(Files::isDirectory).toList()) {
                Path copy = temp.resolve(server.getFileName().toString());
                copyTree(server, copy);
                Path data = copy.resolve("plugins/SHTweaks");
                Reprise.Context context = context(data);
                int done = 0;
                for (Reprise.Spec spec : RepriseSpecs.ALL) {
                    assertTrue(Reprise.run(context, spec), server.getFileName() + " " + spec.module());
                    if (Files.exists(data.resolve("modules/" + spec.module() + ".yml"))) {
                        done++;
                    }
                }
                Map<Path, byte[]> before = snapshot(data);
                for (Reprise.Spec spec : RepriseSpecs.ALL) {
                    assertTrue(Reprise.run(context, spec));
                }
                for (Map.Entry<Path, byte[]> entry : before.entrySet()) {
                    assertArrayEquals(entry.getValue(), Files.readAllBytes(entry.getKey()), entry.getKey().toString());
                }
                assertFalse(Files.exists(data.resolve("modules/playerinteract.yml")), "playerinteract repris");
                // Textes : ce que le serveur affichait
                Map<String, Object> jar = Reprise.leaves(fileText(MAIN.resolve("messages.yml")), "jar");
                Map<String, Object> now = leaves(data.resolve("messages.yml"));
                for (Reprise.Spec spec : RepriseSpecs.ALL) {
                    Path oldMessages = copy.resolve("plugins/" + spec.folder() + "/messages.yml");
                    if (!Files.exists(oldMessages)) {
                        continue;
                    }
                    Map<String, Object> old = Reprise.leaves(fileText(oldMessages), spec.folder());
                    for (Map.Entry<String, String> key : spec.messages().entrySet()) {
                        if (old.get(key.getKey()) instanceof String text) {
                            String path = spec.module() + "." + key.getValue();
                            assertEquals(Reprise.variables(text), now.getOrDefault(path, jar.get(path)), server.getFileName() + " " + path);
                        }
                    }
                }
                System.out.println("REEL " + server.getFileName() + " : " + done + " module(s) repris, rejoué sans changement");
                Path sample = Path.of("target/reprise-reel/" + server.getFileName());
                if (Files.exists(sample)) {
                    try (Stream<Path> old = Files.walk(sample)) {
                        for (Path file : old.sorted(java.util.Comparator.reverseOrder()).toList()) {
                            Files.delete(file);
                        }
                    }
                }
                copyTree(data, sample);
            }
        }
    }

    private static Map<Path, byte[]> snapshot(Path folder) throws IOException {
        Map<Path, byte[]> files = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path file : walk.filter(Files::isRegularFile).toList()) {
                files.put(file, Files.readAllBytes(file));
            }
        }
        return files;
    }
}
