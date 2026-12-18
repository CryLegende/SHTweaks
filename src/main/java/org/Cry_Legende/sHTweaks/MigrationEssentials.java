package org.Cry_Legende.sHTweaks;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Range dans modules/essentials.yml, une fois, ce que SHTweaks 2.1 gardait dans seize modules et trois plugins :
 * les fichiers modules/&lt;id&gt; de items, anvils, anvilcost, bonemeal, amethyst, sculk, crops, farmland, slimes, eggs,
 * pets, spawnersafk, signedit, spamkick, entityplace et invisibleframes, et le config.yml de SHGardeFous,
 * SHTempBlocks et SHLoadingScreen. Chaque fonction y devient une section (valeurs et commentaires du serveur
 * gardés, clés d'un plugin remises en minuscules à tirets), dans l'ordre et sous l'en-tête du fichier du jar.
 * Les deux modules morts collecteurs et ramassage sont supprimés.
 * <p>
 * Tout est préparé et relu avant d'écrire quoi que ce soit : chaque valeur de chaque ancien fichier doit se relire à
 * l'identique dans sa section, sinon rien n'est écrit, rien n'est retiré, et le module essentials reste coupé (un
 * fichier incomplet rallumerait ce qui était coupé). Une fois essentials.yml en place, les anciens fichiers sont
 * retirés ; une panne entre les deux est reprise au démarrage suivant (une section déjà là n'est jamais écrasée).
 * Rejouée sans ancien fichier, elle ne change rien.
 */
public final class MigrationEssentials {

    /** Modules devenus fonctions d'essentials, avec leur état d'avant quand ils tournaient sans fichier. */
    static final Map<String, Boolean> MODULES = Map.ofEntries(
            Map.entry("items", false), Map.entry("anvils", false), Map.entry("anvilcost", true),
            Map.entry("bonemeal", false), Map.entry("amethyst", false), Map.entry("sculk", false),
            Map.entry("crops", false), Map.entry("farmland", false), Map.entry("slimes", false),
            Map.entry("eggs", false), Map.entry("pets", true), Map.entry("spawnersafk", true),
            Map.entry("signedit", false), Map.entry("spamkick", true), Map.entry("entityplace", true),
            Map.entry("invisibleframes", true));

    /** Modules supprimés : leur fichier est retiré sans être repris. */
    static final List<String> DEAD_MODULES = List.of("collecteurs", "ramassage");

    /** Les trois plugins repris : fonction, dossier du plugin, clés du config.yml retirées et clés renommées. */
    record Plugin(String function, String folder, Set<String> dropped, Map<String, String> renames) {
    }

    static final List<Plugin> PLUGINS = List.of(
            new Plugin("tempblocks", "SHTempBlocks", Set.of(), Map.of("Delay", "delay", "hologramFormat", "hologram-format",
                    "hologramHeight", "hologram-height", "hologramBackground", "hologram-background",
                    "hologramShadow", "hologram-shadow", "hologramSeeThrough", "hologram-see-through",
                    "Regions", "regions", "Blacklist", "blacklist")),
            new Plugin("loadingscreen", "SHLoadingScreen", Set.of(), Map.of()),
            // prefix et messages : anciens textes que SHGardeFous ne lisait plus (ils sont dans messages.yml) ;
            // json-a-verifier : fichiers JSON de QuestCreator et GCore, absents de tous les serveurs
            new Plugin("gardefous", "SHGardeFous", Set.of("prefix", "messages", "json-a-verifier"), Map.of()));

    /** Sections de contenu d'essentials.yml : les exemples du jar n'y sont jamais ajoutés. */
    public static final List<String> CONTENTS = List.of("zones.areas", "tempblocks.regions", "tempblocks.blacklist", "eggs.worlds");

    private static final Pattern KEY_LINE = Pattern.compile("^([A-Za-z0-9_-]+|'[^']*'|\"[^\"]*\")[ \\t]*:(?:[ \\t].*)?$");

    /** La migration ne peut pas se faire sans risque : rien n'est écrit. */
    static final class Echec extends Exception {
        Echec(String message) {
            super(message);
        }
    }

    /**
     * Ce qu'il y a à lire dans les anciens fichiers.
     *
     * @param jar       modules/essentials.yml du jar
     * @param server    modules/essentials.yml du serveur, null s'il n'existe pas
     * @param modules   texte des anciens modules/&lt;id&gt;.yml présents
     * @param configs   config.yml des trois plugins présents, par fonction
     */
    record Inputs(String jar, String server, Map<String, String> modules, Map<String, String> configs) {
    }

    /**
     * Ce que la migration écrit.
     *
     * @param essentials nouveau modules/essentials.yml
     * @param taken      fonctions reprises d'un ancien fichier
     * @param defaulted  fonctions sans ancien fichier ni section : coupées, ou allumées comme l'ancien module sans fichier
     */
    record Plan(String essentials, List<String> taken, List<String> defaulted) {
    }

    private MigrationEssentials() {
    }

    // ------------------------------------------------------------------------------------------------ plan

    /** Prépare le nouvel essentials.yml et le vérifie ; null quand il n'y a rien à reprendre. */
    static Plan plan(Inputs in) throws Echec {
        if (in.modules().isEmpty() && in.configs().isEmpty()) {
            return null;
        }
        String newline = in.jar().contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(strip(in.jar()).lines().toList());
        YamlConfiguration jar = parse(strip(in.jar()), "essentials.yml du jar");

        YamlConfiguration server = null;
        Map<String, List<String>> serverBodies = new LinkedHashMap<>();
        if (in.server() != null) {
            String text = strip(in.server());
            server = parse(text, "modules/essentials.yml");
            List<String> serverLines = new ArrayList<>(text.lines().toList());
            for (Section section : sections(serverLines)) {
                serverBodies.put(section.key, new ArrayList<>(serverLines.subList(section.keyLine + 1, section.end)));
            }
            for (String key : server.getKeys(false)) {
                if (!key.equals("enabled") && jar.getConfigurationSection(key) == null) {
                    throw new Echec("modules/essentials.yml : section « " + key + " » inconnue de cette version");
                }
            }
        }

        // Ce que chaque fonction doit contenir : lignes de sa section (sous sa clé) et clés/valeurs attendues
        Map<String, List<String>> bodies = new LinkedHashMap<>();
        Map<String, Map<String, Object>> expected = new LinkedHashMap<>();
        List<String> taken = new ArrayList<>();
        List<String> defaulted = new ArrayList<>();

        List<String> functions = new ArrayList<>();
        for (Section section : sections(lines)) {
            if (jar.getConfigurationSection(section.key) != null) {
                functions.add(section.key);
            }
        }
        for (String function : functions) {
            if (server != null && server.getConfigurationSection(function) != null) {
                // Déjà là (zones, ou migration interrompue) : le serveur fait foi
                bodies.put(function, serverBodies.get(function));
                expected.put(function, leaves(server.getConfigurationSection(function)));
            } else if (MODULES.containsKey(function) && in.modules().containsKey(function)) {
                String text = strip(in.modules().get(function));
                YamlConfiguration old = parse(text, "modules/" + function + ".yml");
                List<String> body = fromModuleFile(text);
                bodies.put(function, body);
                Map<String, Object> want = leaves(old);
                if (!want.containsKey("enabled")) {
                    throw new Echec("modules/" + function + ".yml : pas de clé enabled");
                }
                expected.put(function, want);
                taken.add(function);
            } else if (in.configs().containsKey(function)) {
                Plugin plugin = PLUGINS.stream().filter(p -> p.function().equals(function)).findFirst().orElseThrow();
                String text = strip(in.configs().get(function));
                YamlConfiguration old = parse(text, "plugins/" + plugin.folder() + "/config.yml");
                Map<String, Object> want = new LinkedHashMap<>();
                for (Map.Entry<String, Object> leaf : leaves(old).entrySet()) {
                    String top = leaf.getKey().split("\\.", 2)[0];
                    if (plugin.dropped().contains(top)) {
                        continue;
                    }
                    String renamed = plugin.renames().getOrDefault(top, top);
                    want.put(renamed + leaf.getKey().substring(top.length()), leaf.getValue());
                }
                boolean ownEnabled = want.containsKey("enabled");
                bodies.put(function, fromPluginConfig(text, plugin, !ownEnabled));
                if (!ownEnabled) {
                    // Le plugin tournait : sa fonction est allumée
                    want.put("enabled", Boolean.TRUE);
                }
                expected.put(function, want);
                taken.add(function);
            } else {
                // Pas d'ancien fichier : l'état d'avant, coupé quand le module ou le plugin ne tournait pas ici
                // (zones, qui n'a pas d'ancien fichier, garde ce que le jar apporte)
                Boolean on = MODULES.get(function);
                if (on == null && PLUGINS.stream().anyMatch(p -> p.function().equals(function))) {
                    on = false;
                }
                if (function.equals("legacyitems")) {
                    // Vient de SHGardeFous (relecture des anciens objets) : allumée là où il tournait
                    on = in.configs().containsKey("gardefous");
                }
                if (on != null) {
                    Section jarSection = sectionOf(lines, function);
                    bodies.put(function, setEnabled(new ArrayList<>(lines.subList(jarSection.keyLine + 1, jarSection.end)), on, function));
                    Map<String, Object> want = leaves(jar.getConfigurationSection(function));
                    want.put("enabled", on);
                    expected.put(function, want);
                    defaulted.add(function);
                }
            }
        }

        // Le nouveau fichier : le jar, dont chaque section prend le corps préparé
        List<String> result = new ArrayList<>(lines);
        List<Section> jarSections = sections(result);
        for (int i = jarSections.size() - 1; i >= 0; i--) {
            Section section = jarSections.get(i);
            List<String> body = bodies.get(section.key);
            if (body == null) {
                continue;
            }
            List<String> replaced = new ArrayList<>(result.subList(0, section.keyLine + 1));
            replaced.addAll(body);
            replaced.addAll(result.subList(section.end, result.size()));
            result = replaced;
        }
        if (server != null && server.contains("enabled", true)) {
            for (int i = 0; i < result.size(); i++) {
                if (result.get(i).matches("^enabled:[ \\t].*$")) {
                    result.set(i, "enabled: " + server.getBoolean("enabled"));
                    break;
                }
            }
        }
        String text = String.join("\n", result) + "\n";

        // Relecture : le nouveau fichier porte exactement les valeurs attendues
        YamlConfiguration after = parse(text, "le nouvel essentials.yml");
        if (server != null && server.contains("enabled", true) && after.getBoolean("enabled") != server.getBoolean("enabled")) {
            throw new Echec("essentials.yml : enabled ne se relit pas à l'identique");
        }
        for (Map.Entry<String, Map<String, Object>> entry : expected.entrySet()) {
            ConfigurationSection section = after.getConfigurationSection(entry.getKey());
            Map<String, Object> got = section == null ? Map.of() : leaves(section);
            for (String key : new LinkedHashSet<>(entry.getValue().keySet())) {
                if (!Objects.equals(entry.getValue().get(key), got.get(key))) {
                    throw new Echec("essentials.yml : " + entry.getKey() + "." + key + " ne se relit pas à l'identique");
                }
            }
            if (!entry.getValue().keySet().equals(got.keySet())) {
                throw new Echec("essentials.yml : clés en trop ou en moins dans " + entry.getKey());
            }
        }
        return new Plan(newline.equals("\n") ? text : text.replace("\n", newline), List.copyOf(taken), List.copyOf(defaulted));
    }

    /** Corps de la section d'un ancien modules/&lt;id&gt;.yml : tout ce qui suit son en-tête, sous la section. */
    private static List<String> fromModuleFile(String text) throws Echec {
        List<String> lines = new ArrayList<>(text.lines().toList());
        int first = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!line.isBlank() && !line.startsWith("#")) {
                first = i;
                break;
            }
        }
        if (first < 0) {
            throw new Echec("fichier de module vide");
        }
        // Les commentaires collés à la première option restent avec elle ; l'en-tête (avant la dernière ligne vide) s'en va
        int from = first;
        while (from > 0 && lines.get(from - 1).startsWith("#")) {
            from--;
        }
        return indented(lines.subList(from, lines.size()));
    }

    /**
     * Corps de la section d'un ancien config.yml de plugin : ses clés au premier niveau, avec leurs commentaires, sans
     * l'en-tête du fichier ni les clés retirées, les clés renommées ; « enabled: true » en tête quand le plugin n'en
     * avait pas.
     */
    private static List<String> fromPluginConfig(String text, Plugin plugin, boolean addEnabled) throws Echec {
        List<String> lines = new ArrayList<>(text.lines().toList());
        List<String> body = new ArrayList<>();
        if (addEnabled) {
            body.add("enabled: true");
        }
        // En-tête : tout ce qui précède le bloc de commentaires collé à la première clé
        int firstKey = -1;
        for (int k = 0; k < lines.size(); k++) {
            if (!lines.get(k).isBlank() && !lines.get(k).startsWith("#") && !lines.get(k).startsWith(" ")) {
                firstKey = k;
                break;
            }
        }
        if (firstKey < 0) {
            throw new Echec("config.yml de " + plugin.folder() + " vide");
        }
        int start = firstKey;
        while (start > 0 && lines.get(start - 1).startsWith("#")) {
            start--;
        }
        int i = start;
        List<String> lead = new ArrayList<>();
        while (i < lines.size()) {
            String line = lines.get(i);
            if (line.isBlank() || line.startsWith("#")) {
                lead.add(line);
                i++;
                continue;
            }
            if (line.startsWith(" ") || line.startsWith("\t") || !KEY_LINE.matcher(line).matches()) {
                throw new Echec("config.yml de " + plugin.folder() + " : ligne " + (i + 1) + " inattendue");
            }
            Matcher key = Pattern.compile("^([A-Za-z0-9_-]+|'[^']*'|\"[^\"]*\")").matcher(line);
            key.find();
            String name = unquote(key.group(1));
            int end = i + 1;
            while (end < lines.size()) {
                String next = lines.get(end);
                if (next.startsWith(" ") || next.startsWith("\t") || next.startsWith("- ")) {
                    end++;
                } else if (next.isBlank()) {
                    int look = end;
                    while (look < lines.size() && lines.get(look).isBlank()) {
                        look++;
                    }
                    if (look < lines.size() && (lines.get(look).startsWith(" ") || lines.get(look).startsWith("\t")
                            || lines.get(look).startsWith("- "))) {
                        end = look;
                    } else {
                        break;
                    }
                } else {
                    break;
                }
            }
            if (!plugin.dropped().contains(name)) {
                body.addAll(lead);
                String renamed = plugin.renames().getOrDefault(name, name);
                body.add(renamed + line.substring(key.group(1).length()));
                body.addAll(lines.subList(i + 1, end));
            }
            lead = new ArrayList<>();
            i = end;
        }
        // Commentaires de fin de fichier : ignorés
        return indented(trim(body));
    }

    /** « enabled: x » de la section du jar remplacé ; ajouté en tête s'il manque. */
    private static List<String> setEnabled(List<String> jarBody, boolean on, String function) throws Echec {
        List<String> body = new ArrayList<>(jarBody);
        for (int i = 0; i < body.size(); i++) {
            if (body.get(i).matches("^  enabled:[ \\t].*$")) {
                body.set(i, "  enabled: " + on);
                return body;
            }
        }
        throw new Echec("essentials.yml du jar : " + function + " sans enabled");
    }

    // ------------------------------------------------------------------------------------------------ texte

    /** Une section de premier niveau : la ligne de sa clé et la fin de son corps (lignes indentées ou vides, sans les vides de fin). */
    record Section(String key, int keyLine, int end) {
    }

    static List<Section> sections(List<String> lines) {
        List<Section> found = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank() || line.startsWith("#") || line.startsWith(" ") || line.startsWith("\t")) {
                continue;
            }
            Matcher key = KEY_LINE.matcher(line);
            if (!key.matches()) {
                continue;
            }
            int end = i + 1;
            int lastContent = i + 1;
            while (end < lines.size()) {
                String next = lines.get(end);
                if (next.isBlank()) {
                    end++;
                } else if (next.startsWith(" ") || next.startsWith("\t") || next.startsWith("- ")) {
                    end++;
                    lastContent = end;
                } else {
                    break;
                }
            }
            found.add(new Section(unquote(key.group(1)), i, lastContent));
        }
        return found;
    }

    private static Section sectionOf(List<String> lines, String key) throws Echec {
        for (Section section : sections(lines)) {
            if (section.key.equals(key)) {
                return section;
            }
        }
        throw new Echec("essentials.yml du jar : section " + key + " absente");
    }

    private static List<String> indented(List<String> lines) {
        List<String> result = new ArrayList<>();
        for (String line : trim(lines)) {
            result.add(line.isBlank() ? "" : "  " + line);
        }
        return result;
    }

    private static List<String> trim(List<String> lines) {
        int a = 0;
        int b = lines.size();
        while (a < b && lines.get(a).isBlank()) {
            a++;
        }
        while (b > a && lines.get(b - 1).isBlank()) {
            b--;
        }
        return new ArrayList<>(lines.subList(a, b));
    }

    private static String unquote(String key) {
        return key.length() >= 2 && (key.startsWith("'") || key.startsWith("\"")) ? key.substring(1, key.length() - 1) : key;
    }

    private static String strip(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    static YamlConfiguration parse(String text, String name) throws Echec {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            String message = String.valueOf(e.getMessage());
            int cut = message.indexOf('\n');
            throw new Echec(name + " illisible : " + (cut < 0 ? message : message.substring(0, cut)));
        }
        return yaml;
    }

    /** Toutes les clés d'une section avec leur valeur (une section vide compte, vide). */
    static Map<String, Object> leaves(ConfigurationSection section) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : section.getValues(true).entrySet()) {
            Object value = entry.getValue();
            if (value instanceof ConfigurationSection child) {
                if (child.getKeys(false).isEmpty()) {
                    result.put(entry.getKey(), Map.of());
                }
            } else {
                result.put(entry.getKey(), value);
            }
        }
        return result;
    }

    // ------------------------------------------------------------------------------------------------ fichiers

    /**
     * Fait la migration si d'anciens fichiers sont là.
     *
     * @return null quand tout est en place ou qu'il n'y avait rien à faire ; sinon la raison pour laquelle rien n'a été
     * écrit : le module essentials doit rester coupé
     */
    static String run(SHTweaks plugin) {
        Path folder = plugin.getDataFolder().toPath();
        Path plugins = folder.toAbsolutePath().getParent();
        Path essentials = folder.resolve(ModuleFiles.fileName("essentials"));
        try {
            Map<String, Path> moduleFiles = new LinkedHashMap<>();
            for (String id : MODULES.keySet()) {
                Path file = folder.resolve(ModuleFiles.fileName(id));
                if (Files.isRegularFile(file)) {
                    moduleFiles.put(id, file);
                }
            }
            List<Path> dead = new ArrayList<>();
            for (String id : DEAD_MODULES) {
                Path file = folder.resolve(ModuleFiles.fileName(id));
                if (Files.isRegularFile(file)) {
                    dead.add(file);
                }
            }
            Map<String, Path> configFiles = new LinkedHashMap<>();
            for (Plugin old : PLUGINS) {
                Path file = plugins.resolve(old.folder()).resolve("config.yml");
                if (Files.isRegularFile(file) && !jarPresent(plugins, old.folder())) {
                    configFiles.put(old.function(), file);
                }
            }
            if (moduleFiles.isEmpty() && configFiles.isEmpty() && dead.isEmpty()) {
                return null;
            }
            Plan plan = null;
            if (!moduleFiles.isEmpty() || !configFiles.isEmpty()) {
                Map<String, String> modules = new LinkedHashMap<>();
                for (Map.Entry<String, Path> file : moduleFiles.entrySet()) {
                    modules.put(file.getKey(), Files.readString(file.getValue(), StandardCharsets.UTF_8));
                }
                Map<String, String> configs = new LinkedHashMap<>();
                for (Map.Entry<String, Path> file : configFiles.entrySet()) {
                    configs.put(file.getKey(), Files.readString(file.getValue(), StandardCharsets.UTF_8));
                }
                String jar;
                try (var in = plugin.getResource(ModuleFiles.fileName("essentials"))) {
                    jar = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                String server = Files.isRegularFile(essentials) ? Files.readString(essentials, StandardCharsets.UTF_8) : null;
                plan = plan(new Inputs(jar, server, modules, configs));
                if (plan != null) {
                    write(essentials, plan.essentials(), permissionsOf(essentials, folder.resolve("config.yml")));
                }
            }
            // Fichiers repris : retirés une fois essentials.yml en place
            for (Path file : moduleFiles.values()) {
                Files.deleteIfExists(file);
            }
            for (Path file : dead) {
                Files.deleteIfExists(file);
            }
            List<String> carried = new ArrayList<>();
            for (Map.Entry<String, Path> file : configFiles.entrySet()) {
                Path from = file.getValue().getParent();
                if (file.getKey().equals("gardefous")) {
                    warnCustomTexts(plugin, from.resolve("messages.yml"));
                }
                carried.addAll(takeData(plugin, file.getKey(), from, folder));
                Files.deleteIfExists(file.getValue());
            }
            if (plan != null) {
                plugin.getLogger().info("essentials : réglages repris dans modules/essentials.yml, anciens fichiers retirés : "
                        + String.join(", ", plan.taken())
                        + (plan.defaulted().isEmpty() ? "" : " ; sans ancien fichier, avec leur état d'avant : " + String.join(", ", plan.defaulted()))
                        + (carried.isEmpty() ? "" : " ; fichiers repris : " + String.join(", ", carried)));
            }
            if (!dead.isEmpty()) {
                plugin.getLogger().info("essentials : modules supprimés, fichiers retirés : "
                        + String.join(", ", dead.stream().map(p -> p.getFileName().toString()).toList()));
            }
            return null;
        } catch (Echec | IOException | RuntimeException e) {
            plugin.getLogger().severe("essentials : réglages des anciens modules et plugins non repris, rien n'est écrit ni retiré ("
                    + e.getMessage() + ") ; le module essentials reste coupé tant que ce n'est pas corrigé.");
            return String.valueOf(e.getMessage());
        }
    }

    /**
     * Les trois textes joueurs de SHGardeFous (préfixe compris) sont ceux du jar de SHTweaks ; un texte que le staff avait
     * changé n'est pas repris tout seul : la console le dit pour qu'il soit recopié dans messages.yml (section gardefous).
     */
    private static void warnCustomTexts(SHTweaks plugin, Path old) {
        try {
            if (!Files.isRegularFile(old)) {
                return;
            }
            YamlConfiguration texts = YamlConfiguration.loadConfiguration(old.toFile());
            YamlConfiguration jar = new YamlConfiguration();
            try (var in = plugin.getResource("messages.yml")) {
                jar.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            String prefix = texts.getString("prefix", "");
            List<String> changed = new ArrayList<>();
            for (String key : List.of("crafter", "potion", "bundle")) {
                String value = texts.getString(key);
                if (value != null && !(prefix + value).equals(jar.getString("gardefous." + key))) {
                    changed.add(key);
                }
            }
            if (!changed.isEmpty()) {
                plugin.getLogger().warning("essentials : textes de SHGardeFous changés par le staff et non repris (" + String.join(", ", changed)
                        + ") : à recopier dans messages.yml, section gardefous (l'ancien fichier est dans plugins/SHGardeFous/messages.yml).");
            }
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            plugin.getLogger().warning("essentials : textes de SHGardeFous non comparés : " + e.getMessage());
        }
    }

    /** Un jar de ce plugin est encore dans plugins/ : il tourne, sa fonction attend son retrait. */
    static boolean jarPresent(Path plugins, String name) {
        try (var files = Files.list(plugins)) {
            return files.anyMatch(file -> {
                String fileName = file.getFileName().toString();
                return fileName.startsWith(name + "-") && fileName.endsWith(".jar") || fileName.equals(name + ".jar");
            });
        } catch (IOException e) {
            return false;
        }
    }

    /** Fichiers de données d'un plugin repris : blocs en attente (s'il en reste) et catalogue de réparation. */
    private static List<String> takeData(SHTweaks plugin, String function, Path from, Path folder) throws IOException {
        List<String> moved = new ArrayList<>();
        if (function.equals("tempblocks")) {
            Path pending = from.resolve("temp_blocks.yml");
            if (Files.isRegularFile(pending)) {
                // Des blocs que l'arrêt précédent a laissés : la fonction les retire au démarrage
                if (Files.size(pending) > 0 && !YamlConfiguration.loadConfiguration(pending.toFile()).getKeys(false).isEmpty()) {
                    Files.move(pending, folder.resolve("tempblocks.yml"), StandardCopyOption.REPLACE_EXISTING);
                    moved.add("temp_blocks.yml");
                }
                Files.deleteIfExists(pending);
            }
        } else if (function.equals("gardefous")) {
            Path catalogue = from.resolve("reparations.yml");
            if (Files.isRegularFile(catalogue)) {
                Files.move(catalogue, folder.resolve("reparations.yml"), StandardCopyOption.REPLACE_EXISTING);
                moved.add("reparations.yml");
            }
        }
        return moved;
    }

    private static Set<PosixFilePermission> permissionsOf(Path... candidates) {
        for (Path file : candidates) {
            try {
                return Files.getPosixFilePermissions(file);
            } catch (UnsupportedOperationException | IOException e) {
                // Système sans droits POSIX ou fichier absent : suivant
            }
        }
        return null;
    }

    /** Écrit à côté, relit, puis met en place d'un coup. */
    static void write(Path target, String text, Set<PosixFilePermission> permissions) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".migration");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            if (!Files.readString(temp, StandardCharsets.UTF_8).equals(text)) {
                throw new IOException(temp.getFileName() + " ne se relit pas comme il a été écrit");
            }
            if (permissions != null) {
                Files.setPosixFilePermissions(temp, permissions);
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
