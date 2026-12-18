package org.Cry_Legende.sHTweaks;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Déplace les réglages des modules de l'ancien config.yml (une section modules.&lt;id&gt; par module) vers
 * modules/&lt;id&gt;.yml, une fois, au premier démarrage qui trouve encore la section modules.
 * <p>
 * Chaque section part avec ses valeurs et ses commentaires, telle qu'elle est écrite, sous l'en-tête du fichier du
 * jar ; config.yml ne garde que le commun. Tout est préparé et relu avant d'écrire quoi que ce soit : chaque valeur
 * doit se relire à l'identique dans son nouveau fichier, sinon rien n'est écrit et les modules restent lus dans
 * config.yml. Les fichiers sont écrits à côté puis mis en place, config.yml en dernier : un arrêt en plein milieu
 * laisse la section dans config.yml, et le démarrage suivant refait la même chose.
 */
final class MigrationModules {

    /** Modules de la version qui gardait leurs réglages dans config.yml. */
    static final Set<String> OLD_MODULES = Set.of(
            "items", "anvils", "crops", "sculk", "amethyst", "farmland", "bonemeal", "slimes", "signedit", "doors",
            "redstonelimit", "redstone", "recount", "islandrank", "collecteurs", "ramassage", "lavawarn",
            "ambientsounds", "refill", "condense", "playerinteract", "entityplace", "kittycannon", "void",
            "anvilcost", "invisibleframes", "spamkick", "pets", "spawnersafk", "mobmoney", "elevage", "eggs");

    /** Parmi eux, ceux qui tournaient avec les réglages du jar quand config.yml n'avait pas leur section. */
    static final Set<String> ON_BY_DEFAULT = Set.of(
            "lavawarn", "ambientsounds", "playerinteract", "kittycannon", "entityplace", "redstonelimit", "void",
            "anvilcost", "invisibleframes", "spamkick", "pets", "spawnersafk");

    private static final Pattern TOP_MODULES = Pattern.compile("^modules:[ \\t]*(#.*)?$");
    private static final Pattern MODULE_KEY = Pattern.compile("^( *)([A-Za-z0-9_-]+|'[^']*'|\"[^\"]*\")[ \\t]*:[ \\t]*(#.*)?$");
    private static final Pattern ENABLED_LINE = Pattern.compile("(?m)^enabled:.*$");

    /** La migration ne peut pas se faire sans risque : rien n'est écrit. */
    static final class Echec extends Exception {
        Echec(String message) {
            super(message);
        }
    }

    /**
     * Ce qu'écrit la migration.
     *
     * @param files  texte de chaque modules/&lt;id&gt;.yml, dans l'ordre de l'ancien fichier
     * @param config nouveau texte de config.yml
     * @param moved  modules dont la section a été déplacée
     */
    record Plan(Map<String, String> files, String config, List<String> moved) {
    }

    private MigrationModules() {
    }

    /** Vrai si le texte de config.yml a encore une section modules à déplacer. */
    static boolean pending(String server) {
        return strip(server).lines().anyMatch(line -> TOP_MODULES.matcher(line).matches());
    }

    /**
     * Prépare la migration et la vérifie : chaque valeur et chaque clé de chaque section se retrouve à l'identique
     * dans le fichier du module.
     *
     * @param server     texte du config.yml du serveur
     * @param jarConfig  config.yml du jar
     * @param jarModules fichier du jar de chaque module connu, par nom
     * @return null quand config.yml n'a pas de section modules
     */
    static Plan plan(String server, String jarConfig, Map<String, String> jarModules) throws Echec {
        String text = strip(server);
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        YamlConfiguration old = parse(text, "config.yml");
        if (!pending(text) || !old.contains("modules", true)) {
            return null;
        }
        ConfigurationSection section = old.getConfigurationSection("modules");
        if (section == null) {
            throw new Echec("modules n'est pas une section");
        }
        List<String> lines = new ArrayList<>(Arrays.asList(text.split("\r?\n", -1)));

        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (TOP_MODULES.matcher(lines.get(i)).matches()) {
                start = i;
                break;
            }
        }
        // La section finit à la clé suivante du premier niveau ; les commentaires juste au-dessus sont à elle
        int end = lines.size();
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!line.isBlank() && indent(line) == 0 && !line.startsWith("#")) {
                end = i;
                while (end - 1 > start && (lines.get(end - 1).isBlank() || lines.get(end - 1).startsWith("#"))) {
                    end--;
                }
                break;
            }
        }

        // Clés des modules : la première ligne de contenu donne leur retrait
        int moduleIndent = -1;
        List<Integer> keyLines = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = start + 1; i < end; i++) {
            String line = lines.get(i);
            if (line.isBlank() || line.strip().startsWith("#")) {
                continue;
            }
            int lead = indent(line);
            if (moduleIndent < 0) {
                moduleIndent = lead;
            }
            if (lead < moduleIndent) {
                throw new Echec("ligne " + (i + 1) + " : retrait inattendu dans la section modules");
            }
            if (lead == moduleIndent) {
                Matcher key = MODULE_KEY.matcher(line);
                if (!key.matches()) {
                    throw new Echec("ligne " + (i + 1) + " : réglages d'un module écrits sur la même ligne que son nom");
                }
                keyLines.add(i);
                ids.add(unquote(key.group(2)));
            }
        }
        if (!new LinkedHashSet<>(ids).equals(section.getKeys(false))) {
            throw new Echec("les modules lus dans le texte ne sont pas ceux de la section modules");
        }

        Map<String, String> files = new LinkedHashMap<>();
        int from = start + 1;
        for (int m = 0; m < ids.size(); m++) {
            String id = ids.get(m);
            int key = keyLines.get(m);
            int next = m + 1 < ids.size() ? keyLines.get(m + 1) : end;
            // Commentaires au niveau des modules juste au-dessus du suivant : ils vont avec lui
            int bodyEnd = next;
            if (m + 1 < ids.size()) {
                while (bodyEnd - 1 > key && (lines.get(bodyEnd - 1).isBlank()
                        || (lines.get(bodyEnd - 1).strip().startsWith("#") && indent(lines.get(bodyEnd - 1)) <= moduleIndent))) {
                    bodyEnd--;
                }
            }
            List<String> leading = trim(lines.subList(from, key).stream().map(String::strip).toList());
            List<String> body = deindent(lines.subList(key + 1, bodyEnd), moduleIndent);
            from = bodyEnd;

            ConfigurationSection moduleSection = section.getConfigurationSection(id);
            StringBuilder file = new StringBuilder(header(jarModules.get(id)));
            for (String line : leading) {
                file.append(line).append('\n');
            }
            if (moduleSection == null || !moduleSection.contains("enabled", true)) {
                file.append("enabled: ").append(ON_BY_DEFAULT.contains(id)).append('\n');
            }
            for (String line : body) {
                file.append(line).append('\n');
            }
            files.put(id, file.toString());
            check(id, files.get(id), moduleSection);
        }
        List<String> moved = List.copyOf(files.keySet());

        // Modules de l'ancienne version sans section : ils gardent leur état d'avant
        for (String id : OLD_MODULES.stream().sorted().toList()) {
            if (files.containsKey(id) || jarModules.get(id) == null) {
                continue;
            }
            String jar = jarModules.get(id);
            String file = ON_BY_DEFAULT.contains(id) ? jar : ENABLED_LINE.matcher(jar).replaceFirst("enabled: false");
            if (parse(file, id).getBoolean("enabled") != ON_BY_DEFAULT.contains(id)) {
                throw new Echec("modules/" + id + ".yml : état du module différent d'avant");
            }
            files.put(id, file);
        }

        // config.yml : le commun du jar s'il n'y avait que les modules, sinon le fichier sans sa section modules
        Set<String> others = new LinkedHashSet<>(old.getKeys(false));
        others.remove("modules");
        String config;
        if (others.isEmpty()) {
            config = strip(jarConfig);
        } else {
            List<String> kept = new ArrayList<>(lines.subList(0, start));
            kept.addAll(lines.subList(end, lines.size()));
            config = String.join("\n", kept);
        }
        YamlConfiguration newConfig = parse(config, "config.yml");
        if (newConfig.contains("modules", true)) {
            throw new Echec("le nouveau config.yml a encore une section modules");
        }
        for (String key : others) {
            if (!Objects.equals(leaves(old.getConfigurationSection(key), old.get(key)),
                    leaves(newConfig.getConfigurationSection(key), newConfig.get(key)))) {
                throw new Echec("config.yml : " + key + " ne se relit pas à l'identique");
            }
        }

        Map<String, String> withNewline = new LinkedHashMap<>();
        files.forEach((id, file) -> withNewline.put(id, newline.equals("\n") ? file : file.replace("\n", newline)));
        String finalConfig = config.endsWith("\n") ? config : config + "\n";
        return new Plan(withNewline, newline.equals("\n") ? finalConfig : finalConfig.replace("\n", newline), moved);
    }

    /**
     * Fait la migration si config.yml a encore sa section modules.
     *
     * @return l'ancien config.yml, dans lequel les modules restent lus, quand la migration n'a pas pu se faire ;
     * null quand il n'y a rien à faire ou que tout est en place
     */
    static YamlConfiguration run(SHTweaks plugin, List<String> moduleIds) {
        File file = new File(plugin.getDataFolder(), "config.yml");
        String text;
        try {
            if (!file.exists() || !pending(text = Files.readString(file.toPath(), StandardCharsets.UTF_8))) {
                return null;
            }
        } catch (IOException e) {
            plugin.getLogger().severe("config.yml illisible (" + e.getMessage() + ") : réglages des modules non déplacés.");
            return null;
        }
        Plan plan;
        try {
            Map<String, String> jarModules = new HashMap<>();
            for (String id : moduleIds) {
                String bundled = ModuleFiles.bundled(plugin, id);
                if (bundled != null) {
                    jarModules.put(id, bundled);
                }
            }
            plan = plan(text, bundled(plugin, "config.yml"), jarModules);
        } catch (Echec | IOException e) {
            if (!existing(plugin.getDataFolder().toPath()).isEmpty()) {
                plugin.getLogger().severe("config.yml : section modules ignorée (" + e.getMessage() + ") ; les fichiers de"
                        + " modules/ font foi. Reporter à la main ce qui manque, puis retirer la section modules de config.yml.");
                return null;
            }
            plugin.getLogger().severe("config.yml : réglages des modules non déplacés vers modules/ (" + e.getMessage()
                    + ") ; rien n'est écrit, les modules restent lus dans config.yml.");
            return legacy(text);
        }
        if (plan == null) {
            return null;
        }
        // Une section revenue dans config.yml après la migration n'écrase jamais un fichier de module : seul un fichier
        // identique à ce que la migration écrirait (arrêt au milieu d'une migration) est réécrit
        List<String> conflicts = conflicts(plugin.getDataFolder().toPath(), plan);
        if (!conflicts.isEmpty()) {
            plugin.getLogger().severe("config.yml a une section modules alors que modules/ existe déjà (" + String.join(", ",
                    conflicts.subList(0, Math.min(5, conflicts.size()))) + (conflicts.size() > 5 ? "..." : "") + ") : rien"
                    + " n'est déplacé, les fichiers des modules font foi. Reporter à la main ce qui manque (modules."
                    + String.join(", modules.", plan.moved()) + "), puis retirer la section modules de config.yml.");
            return null;
        }
        try {
            apply(plugin.getDataFolder().toPath(), plan);
        } catch (IOException e) {
            plugin.getLogger().severe("config.yml : écriture de modules/ impossible (" + e.getMessage()
                    + ") ; les modules restent lus dans config.yml.");
            return legacy(text);
        }
        List<String> others = plan.files().keySet().stream().filter(id -> !plan.moved().contains(id)).toList();
        plugin.getLogger().info("config.yml : réglages de " + plan.moved().size() + " module(s) déplacés dans modules/ ("
                + String.join(", ", plan.moved()) + ")" + (others.isEmpty() ? "" : " ; sans section, avec leur état d'avant : "
                + String.join(", ", others)) + ". config.yml ne garde que le commun.");
        return null;
    }

    /** Écrit tous les fichiers à côté, les relit, puis les met en place, config.yml en dernier. */
    static void apply(Path folder, Plan plan) throws IOException {
        Path modules = folder.resolve(ModuleFiles.FOLDER);
        Files.createDirectories(modules);
        Path config = folder.resolve("config.yml");
        Set<PosixFilePermission> permissions = null;
        try {
            permissions = Files.getPosixFilePermissions(config);
        } catch (UnsupportedOperationException | IOException e) {
            // Système sans droits POSIX ou fichier absent : rien à recopier
        }
        Map<Path, Path> staged = new LinkedHashMap<>();
        for (Map.Entry<String, String> file : plan.files().entrySet()) {
            staged.put(modules.resolve(file.getKey() + ".yml.migration"), modules.resolve(file.getKey() + ".yml"));
        }
        staged.put(folder.resolve("config.yml.migration"), config);
        try {
            List<String> texts = new ArrayList<>(plan.files().values());
            texts.add(plan.config());
            int i = 0;
            for (Path temp : staged.keySet()) {
                String expected = texts.get(i++);
                Files.writeString(temp, expected, StandardCharsets.UTF_8);
                if (!Files.readString(temp, StandardCharsets.UTF_8).equals(expected)) {
                    throw new IOException(temp.getFileName() + " ne se relit pas comme il a été écrit");
                }
                if (permissions != null) {
                    Files.setPosixFilePermissions(temp, permissions);
                }
            }
            for (Map.Entry<Path, Path> move : staged.entrySet()) {
                Files.move(move.getKey(), move.getValue(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
        } finally {
            for (Path temp : staged.keySet()) {
                Files.deleteIfExists(temp);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ vérification

    /** Le fichier d'un module se relit avec exactement les clés et les valeurs de son ancienne section. */
    private static void check(String id, String file, ConfigurationSection before) throws Echec {
        YamlConfiguration after = parse(file, "modules/" + id + ".yml");
        Map<String, Object> expected = leaves(before, null);
        Map<String, Object> got = leaves(after, null);
        if (before == null || !before.contains("enabled", true)) {
            expected.put("enabled", ON_BY_DEFAULT.contains(id));
        }
        if (!expected.equals(got)) {
            for (String key : new LinkedHashSet<>(expected.keySet())) {
                if (!Objects.equals(expected.get(key), got.get(key))) {
                    throw new Echec("modules/" + id + ".yml : " + key + " ne se relit pas à l'identique");
                }
            }
            throw new Echec("modules/" + id + ".yml : clés en trop");
        }
    }

    /** Toutes les clés d'une section avec leur valeur (une section vide compte, vide). */
    private static Map<String, Object> leaves(ConfigurationSection section, Object scalar) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (section == null) {
            if (scalar != null) {
                result.put("", scalar);
            }
            return result;
        }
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

    // ------------------------------------------------------------------------------------------------ texte

    /** En-tête du fichier du jar : ses commentaires jusqu'à la première option, suivis d'une ligne vide. */
    private static String header(String jar) {
        if (jar == null) {
            return "";
        }
        StringBuilder header = new StringBuilder();
        for (String line : strip(jar).split("\r?\n", -1)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                break;
            }
            header.append(line).append('\n');
        }
        String result = header.toString().stripTrailing();
        return result.isEmpty() ? "" : result + "\n\n";
    }

    /** Corps d'une section : retiré du retrait de ses options, lignes vides du bout enlevées. */
    private static List<String> deindent(List<String> lines, int moduleIndent) {
        int child = -1;
        for (String line : lines) {
            if (!line.isBlank() && !line.strip().startsWith("#")) {
                child = indent(line);
                break;
            }
        }
        if (child < 0) {
            child = moduleIndent + 2;
        }
        List<String> result = new ArrayList<>();
        for (String line : lines) {
            if (line.isBlank()) {
                result.add("");
            } else if (indent(line) >= child) {
                result.add(line.substring(child));
            } else {
                result.add(line.strip());
            }
        }
        return trim(result);
    }

    /** Sans les lignes vides du début et de la fin. */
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

    private static int indent(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private static String unquote(String key) {
        if (key.length() >= 2 && (key.startsWith("'") || key.startsWith("\""))) {
            return key.substring(1, key.length() - 1);
        }
        return key;
    }

    private static String strip(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static YamlConfiguration parse(String text, String name) throws Echec {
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

    /** Fichiers de modules/ déjà là et différents de ce que la migration écrirait. */
    static List<String> conflicts(Path folder, Plan plan) {
        List<String> conflicts = new ArrayList<>();
        for (Map.Entry<String, String> file : plan.files().entrySet()) {
            Path existing = folder.resolve(ModuleFiles.fileName(file.getKey()));
            try {
                if (Files.exists(existing) && !Files.readString(existing, StandardCharsets.UTF_8).equals(file.getValue())) {
                    conflicts.add(file.getKey());
                }
            } catch (IOException e) {
                conflicts.add(file.getKey());
            }
        }
        return conflicts;
    }

    /** Modules de l'ancienne version qui ont déjà leur fichier dans modules/. */
    static List<String> existing(Path folder) {
        List<String> found = new ArrayList<>();
        for (String id : OLD_MODULES) {
            if (Files.exists(folder.resolve(ModuleFiles.fileName(id)))) {
                found.add(id);
            }
        }
        return found;
    }

    private static YamlConfiguration legacy(String text) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(strip(text));
            return yaml;
        } catch (InvalidConfigurationException e) {
            // config.yml illisible : les modules prennent les réglages du jar, comme avant
            return null;
        }
    }

    private static String bundled(SHTweaks plugin, String name) throws IOException {
        try (InputStream in = plugin.getResource(name)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
