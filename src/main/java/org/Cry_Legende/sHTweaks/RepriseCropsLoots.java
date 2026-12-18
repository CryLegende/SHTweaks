package org.Cry_Legende.sHTweaks;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reprise des fichiers de plugins/SHCropsLoots/ par le module cropsloots, au premier démarrage où le module n'a pas
 * encore son fichier : config.yml devient modules/cropsloots.yml (valeurs et commentaires gardés, noms des options à la
 * façon de SHTweaks), loots.yml est copié tel quel dans cropsloots/loots.yml. Tout est relu avant d'écrire ; au moindre
 * doute rien n'est écrit et le module reste coupé.
 */
final class RepriseCropsLoots {

    static final String MODULE = "cropsloots";
    static final String OLD_FOLDER = "SHCropsLoots";
    static final String LOOTS = MODULE + "/loots.yml";

    /** Anciens noms d'options et leur nom dans le module (chemins, * = n'importe quelle clé). */
    private static final Map<String, String> RENAMED = Map.of(
            "crops.*.chanceExp", "chance-exp",
            "crops.*.chanceItem", "chance-item",
            "specialCooldown", "special-cooldown",
            "logs.summaryMinutes", "summary-minutes",
            "logs.lootLines", "loot-lines");

    /** Option abandonnée : son texte est celui de cropsloots.loot-found dans messages.yml. */
    private static final String DROPPED = "globalMessage";

    private static final Pattern KEY = Pattern.compile("^( *)([A-Za-z0-9_.-]+)[ \\t]*:(.*)$");

    /** Le résultat : texte du fichier du module et nombre de cultures. */
    record Plan(String module, int crops) {
    }

    private RepriseCropsLoots() {
    }

    /**
     * Reprend les fichiers si le module n'a pas encore le sien et que l'ancien dossier existe.
     *
     * @return false si la reprise a échoué : le module doit rester coupé
     */
    static boolean run(SHTweaks plugin) {
        Path data = plugin.getDataFolder().toPath();
        Path moduleFile = data.resolve(ModuleFiles.fileName(MODULE));
        Path old = data.getParent().resolve(OLD_FOLDER);
        if (Files.exists(moduleFile) || !Files.isDirectory(old)) {
            return true;
        }
        Path oldConfig = old.resolve("config.yml");
        Path oldLoots = old.resolve("loots.yml");
        try {
            String jar = ModuleFiles.bundled(plugin, MODULE);
            Plan plan = plan(Files.exists(oldConfig) ? Files.readString(oldConfig, StandardCharsets.UTF_8) : "", jar);
            int loots = 0;
            if (Files.exists(oldLoots)) {
                YamlConfiguration yaml = new YamlConfiguration();
                try {
                    yaml.load(oldLoots.toFile());
                } catch (InvalidConfigurationException e) {
                    throw new Echec("plugins/" + OLD_FOLDER + "/loots.yml illisible : " + firstLine(e));
                }
                ConfigurationSection section = yaml.getConfigurationSection("loots");
                loots = section == null ? 0 : section.getKeys(false).size();
            }
            write(data, plan.module(), Files.exists(oldLoots) ? oldLoots : null, Files.exists(oldConfig) ? oldConfig : null);
            plugin.getLogger().info("cropsloots : reprise de plugins/" + OLD_FOLDER + " faite (config.yml → "
                    + ModuleFiles.fileName(MODULE) + ", " + plan.crops() + " culture(s) ; loots.yml → " + LOOTS + ", "
                    + loots + " loot(s)).");
            return true;
        } catch (Echec | IOException e) {
            plugin.getLogger().severe("cropsloots : reprise de plugins/" + OLD_FOLDER + " impossible (" + e.getMessage()
                    + ") ; rien n'est écrit, le module reste coupé jusqu'au prochain démarrage.");
            return false;
        }
    }

    /** La reprise ne peut pas se faire sans risque : rien n'est écrit. */
    static final class Echec extends Exception {
        Echec(String message) {
            super(message);
        }
    }

    /**
     * Prépare le fichier du module depuis l'ancien config.yml et vérifie que chaque valeur s'y relit à l'identique.
     *
     * @param old ancien config.yml (vide : les réglages du jar)
     * @param jar modules/cropsloots.yml du jar
     */
    static Plan plan(String old, String jar) throws Echec {
        String text = old.startsWith("\uFEFF") ? old.substring(1) : old;
        YamlConfiguration before = parse(text, "plugins/" + OLD_FOLDER + "/config.yml");
        if (text.isBlank()) {
            return new Plan(jar, crops(parse(jar, ModuleFiles.fileName(MODULE))));
        }
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));

        // L'en-tête de l'ancien plugin part (celui du module le remplace), pas le commentaire collé à la première option
        int first = 0;
        while (first < lines.size() && (lines.get(first).isBlank() || lines.get(first).startsWith("#"))) {
            first++;
        }
        while (first > 0 && lines.get(first - 1).startsWith("#")) {
            first--;
        }
        List<String> body = new ArrayList<>();
        Deque<Map.Entry<Integer, String>> path = new ArrayDeque<>();
        boolean skipping = false;
        for (int i = first; i < lines.size(); i++) {
            String line = lines.get(i);
            if (skipping) {
                if (!line.isBlank() && Character.isWhitespace(line.charAt(0))) {
                    // suite de la valeur abandonnée sur plusieurs lignes
                    continue;
                }
                skipping = false;
                if (line.isBlank() && !body.isEmpty() && body.getLast().isBlank()) {
                    // pas deux lignes vides là où l'option a disparu
                    continue;
                }
            }
            Matcher key = KEY.matcher(line);
            String stripped = line.strip();
            if (!stripped.startsWith("#") && !stripped.startsWith("-") && key.matches()) {
                int indent = key.group(1).length();
                while (!path.isEmpty() && path.peek().getKey() >= indent) {
                    path.pop();
                }
                path.push(Map.entry(indent, key.group(2)));
                String full = full(path);
                if (indent == 0 && full.equals(DROPPED)) {
                    // Les commentaires collés au-dessus de l'option abandonnée partent avec elle
                    while (!body.isEmpty() && body.getLast().strip().startsWith("#")) {
                        body.removeLast();
                    }
                    skipping = true;
                    continue;
                }
                String renamed = rename(full);
                if (renamed != null) {
                    line = key.group(1) + renamed + ":" + key.group(3);
                }
            }
            body.add(line);
        }
        while (!body.isEmpty() && body.getLast().isBlank()) {
            body.removeLast();
        }

        StringBuilder module = new StringBuilder(header(jar));
        module.append("enabled: true\n");
        for (String line : body) {
            module.append(line).append('\n');
        }
        String result = module.toString();
        YamlConfiguration after = parse(result, ModuleFiles.fileName(MODULE));

        // Chaque valeur d'avant se relit à l'identique sous son nouveau nom, et rien d'autre n'est apparu
        Map<String, Object> expected = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : before.getValues(true).entrySet()) {
            if (entry.getKey().equals(DROPPED) || entry.getValue() instanceof ConfigurationSection) {
                continue;
            }
            expected.put(renamePath(entry.getKey()), entry.getValue());
        }
        expected.put("enabled", true);
        Map<String, Object> got = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : after.getValues(true).entrySet()) {
            if (!(entry.getValue() instanceof ConfigurationSection)) {
                got.put(entry.getKey(), entry.getValue());
            }
        }
        if (!expected.equals(got)) {
            for (String key : expected.keySet()) {
                if (!Objects.equals(expected.get(key), got.get(key))) {
                    throw new Echec(key + " ne se relit pas à l'identique");
                }
            }
            throw new Echec("options en trop dans le fichier préparé");
        }
        return new Plan(newline.equals("\n") ? result : result.replace("\n", newline), crops(after));
    }

    /** Écrit loots.yml puis le fichier du module, celui-ci en dernier : tant qu'il manque, la reprise se refait. */
    static void write(Path data, String module, Path oldLoots, Path oldConfig) throws IOException {
        Path moduleFile = data.resolve(ModuleFiles.fileName(MODULE));
        Path lootsFile = data.resolve(LOOTS);
        Files.createDirectories(moduleFile.getParent());
        Files.createDirectories(lootsFile.getParent());
        Path moduleTemp = moduleFile.resolveSibling(MODULE + ".yml.reprise");
        Path lootsTemp = lootsFile.resolveSibling("loots.yml.reprise");
        try {
            if (oldLoots != null) {
                Files.copy(oldLoots, lootsTemp, StandardCopyOption.REPLACE_EXISTING);
                if (!java.util.Arrays.equals(Files.readAllBytes(oldLoots), Files.readAllBytes(lootsTemp))) {
                    throw new IOException("copie de loots.yml différente de l'original");
                }
                permissions(oldLoots, lootsTemp);
            }
            Files.writeString(moduleTemp, module, StandardCharsets.UTF_8);
            if (!Files.readString(moduleTemp, StandardCharsets.UTF_8).equals(module)) {
                throw new IOException(ModuleFiles.fileName(MODULE) + " ne se relit pas comme il a été écrit");
            }
            if (oldConfig != null) {
                permissions(oldConfig, moduleTemp);
            }
            if (oldLoots != null) {
                Files.move(lootsTemp, lootsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            Files.move(moduleTemp, moduleFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(moduleTemp);
            Files.deleteIfExists(lootsTemp);
        }
    }

    private static void permissions(Path from, Path to) {
        try {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(from);
            Files.setPosixFilePermissions(to, permissions);
        } catch (UnsupportedOperationException | IOException e) {
            // Système sans droits POSIX : rien à recopier
        }
    }

    private static int crops(YamlConfiguration yaml) {
        ConfigurationSection crops = yaml.getConfigurationSection("crops");
        return crops == null ? 0 : crops.getKeys(false).size();
    }

    private static String full(Deque<Map.Entry<Integer, String>> path) {
        List<String> keys = new ArrayList<>();
        path.descendingIterator().forEachRemaining(entry -> keys.add(entry.getValue()));
        return String.join(".", keys);
    }

    /** Nouveau nom de la dernière clé du chemin, ou null s'il ne change pas. */
    private static String rename(String full) {
        for (Map.Entry<String, String> entry : RENAMED.entrySet()) {
            if (matches(entry.getKey(), full)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String renamePath(String full) {
        String renamed = rename(full);
        if (renamed == null) {
            return full;
        }
        int cut = full.lastIndexOf('.');
        return cut < 0 ? renamed : full.substring(0, cut + 1) + renamed;
    }

    private static boolean matches(String pattern, String full) {
        String[] p = pattern.split("\\.");
        String[] f = full.split("\\.");
        if (p.length != f.length) {
            return false;
        }
        for (int i = 0; i < p.length; i++) {
            if (!p[i].equals("*") && !p[i].equals(f[i])) {
                return false;
            }
        }
        return true;
    }

    private static String header(String jar) {
        StringBuilder header = new StringBuilder();
        for (String line : jar.split("\r?\n", -1)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                break;
            }
            header.append(line).append('\n');
        }
        String result = header.toString().stripTrailing();
        return result.isEmpty() ? "" : result + "\n\n";
    }

    private static YamlConfiguration parse(String text, String name) throws Echec {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            throw new Echec(name + " illisible : " + firstLine(e));
        }
        return yaml;
    }

    private static String firstLine(Exception e) {
        String message = String.valueOf(e.getMessage());
        int cut = message.indexOf('\n');
        return cut < 0 ? message : message.substring(0, cut);
    }
}
