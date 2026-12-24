package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.socle.FusionYaml;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reprise des fichiers d'un ancien plugin par un module, au premier démarrage où le module n'a pas encore son fichier
 * modules/&lt;id&gt;.yml : le config.yml de l'ancien plugin devient le fichier du module (valeurs et commentaires
 * gardés, noms d'options à la façon de SHTweaks), ses fichiers de données sont copiés tels quels dans le dossier du
 * module, et ses textes de messages.yml qui diffèrent de ceux du jar passent dans messages.yml.
 * <p>
 * Tout est préparé et relu avant d'écrire : chaque valeur doit se relire à l'identique dans le fichier préparé, chaque
 * copie doit être identique à l'original. Au moindre doute rien n'est écrit et le module reste coupé. Le fichier du
 * module est écrit en dernier : tant qu'il manque, la reprise se refait, et rejouée sur un module qui a son fichier
 * elle ne change rien.
 */
final class Reprise {

    /**
     * Une partie du fichier du module, reprise d'un ancien fichier.
     *
     * @param prefix     section du fichier du module qui reçoit l'ancien fichier (null : le fichier entier)
     * @param source     ancien fichier, chemin depuis le dossier plugins/
     * @param dropped    options abandonnées (chemins, * = n'importe quelle clé)
     * @param renamed    anciens noms d'options et leur nom dans le module (chemins, * = n'importe quelle clé)
     * @param ownEnabled l'ancien fichier a son propre « enabled » ; sinon il est ajouté à true
     */
    record Part(String prefix, String source, Set<String> dropped, Map<String, String> renamed, boolean ownEnabled) {
        Part(String prefix, String source, Set<String> dropped, Map<String, String> renamed) {
            this(prefix, source, dropped, renamed, false);
        }
    }

    /**
     * Ce que reprend un module.
     *
     * @param module    nom du module
     * @param folder    dossier (et nom) de l'ancien plugin dans plugins/
     * @param parts     fichiers de réglages repris
     * @param files     fichiers de données : chemin depuis le dossier de l'ancien plugin et chemin dans celui de SHTweaks
     * @param messages  textes repris de l'ancien messages.yml : ancienne clé et clé dans la section du module
     * @param convert   met un texte de l'ancien messages.yml à la forme des messages du module (variables)
     *
     * Une partie dont la source est dans le dossier de SHTweaks (un ancien module) est retirée une fois reprise.
     */
    record Spec(String module, String folder, List<Part> parts, Map<String, String> files, Map<String, String> messages,
                UnaryOperator<String> convert) {
    }

    /** Ce dont la reprise a besoin du plugin : son dossier, ses fichiers du jar et sa console. */
    interface Context {
        Path dataFolder();

        /** Fichier du jar du plugin (modules/&lt;id&gt;.yml, messages.yml), null s'il n'y en a pas. */
        String bundled(String name) throws IOException;

        java.util.logging.Logger logger();

        static Context of(SHTweaks plugin) {
            return new Context() {
                @Override
                public Path dataFolder() {
                    return plugin.getDataFolder().toPath();
                }

                @Override
                public String bundled(String name) throws IOException {
                    try (var in = plugin.getResource(name)) {
                        return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }

                @Override
                public java.util.logging.Logger logger() {
                    return plugin.getLogger();
                }
            };
        }
    }

    /** La reprise ne peut pas se faire sans risque : rien n'est écrit. */
    static final class Echec extends Exception {
        Echec(String message) {
            super(message);
        }
    }

    /**
     * Ce que la reprise écrit.
     *
     * @param module    texte du fichier du module
     * @param overrides textes de messages.yml à écrire dans la section du module (clé du module et texte)
     * @param summary   ce qui a été repris, pour la console
     */
    record Plan(String module, Map<String, String> overrides, String summary) {
    }

    /** Mots des commentaires des anciens fichiers qui parlent de l'ancien plugin : ils parlent du module. */
    private static final Map<String, String> COMMENT_FIXES = Map.of(
            "/shappletree saveitem", "/shtweaks appletree saveitem",
            "%shautotool_status%", "%shtweaks_autotool_status%",
            "Le plugin sera désactivé", "Le module est désactivé",
            "Le plugin ne sera activé QUE", "Le module n'est activé QUE",
            "/shfkey mode", "/shtweaks raccourcis mode",
            "Relu par /shfkey reload.", "Relu par /shtweaks reload raccourcis.",
            "shjumppads.maxpower.bypass", "shtweaks.jumppads.bypass.maxpower");

    private static final Pattern KEY = Pattern.compile("^( *)([A-Za-z0-9_.-]+|'[^']*'|\"[^\"]*\")[ \\t]*:(.*)$");
    private static final Pattern VARIABLE = Pattern.compile("%([A-Za-z_]+)%");
    private static final Pattern UPPER_VARIABLE = Pattern.compile("\\{([A-Z_]+)}");

    private Reprise() {
    }

    // ------------------------------------------------------------------------------------------------ démarrage

    /**
     * Reprend les fichiers de l'ancien plugin si le module n'a pas encore le sien et qu'il y a quelque chose à reprendre.
     *
     * @return false si la reprise a échoué : le module doit rester coupé
     */
    static boolean run(Context plugin, Spec spec) {
        Path data = plugin.dataFolder();
        Path plugins = data.getParent();
        Path moduleFile = data.resolve(ModuleFiles.fileName(spec.module()));
        try {
            if (Files.exists(moduleFile)) {
                // Rejouée : rien ne change, sauf un reste d'une reprise interrompue juste après l'écriture du module
                removeMerged(plugin, spec, plugins, moduleFile);
                return true;
            }
            Path old = plugins.resolve(spec.folder());
            Map<String, String> sources = new LinkedHashMap<>();
            for (Part part : spec.parts()) {
                Path file = plugins.resolve(part.source());
                if (Files.exists(file)) {
                    sources.put(part.source(), Files.readString(file, StandardCharsets.UTF_8));
                }
            }
            if (!Files.isDirectory(old) && sources.isEmpty()) {
                return true;
            }
            String jar = plugin.bundled(ModuleFiles.fileName(spec.module()));
            if (jar == null) {
                throw new Echec("fichier du module absent du jar");
            }
            Map<String, String> oldMessages = new LinkedHashMap<>();
            Path messagesFile = old.resolve("messages.yml");
            if (Files.exists(messagesFile) && !spec.messages().isEmpty()) {
                oldMessages.put("messages.yml", Files.readString(messagesFile, StandardCharsets.UTF_8));
            }
            String jarMessages = plugin.bundled("messages.yml");
            Plan plan = plan(spec, sources, jar, oldMessages.get("messages.yml"), jarMessages);

            // Données d'abord, messages ensuite, fichier du module en dernier
            int copied = 0;
            for (Map.Entry<String, String> file : spec.files().entrySet()) {
                Path from = old.resolve(file.getKey());
                if (Files.exists(from)) {
                    copy(from, data.resolve(file.getValue()));
                    copied++;
                }
            }
            if (!plan.overrides().isEmpty()) {
                writeMessages(plugin, spec.module(), plan.overrides());
            }
            Path permissionsFrom = firstExisting(plugins, spec);
            write(moduleFile, plan.module(), permissionsFrom);
            removeMerged(plugin, spec, plugins, moduleFile);
            plugin.logger().info(spec.module() + " : reprise de plugins/" + spec.folder() + " faite (" + plan.summary()
                    + (copied > 0 ? ", " + copied + " fichier(s) de données" : "")
                    + (plan.overrides().isEmpty() ? "" : ", " + plan.overrides().size() + " texte(s) de messages.yml") + ").");
            return true;
        } catch (Echec | IOException e) {
            plugin.logger().severe(spec.module() + " : reprise de plugins/" + spec.folder() + " impossible ("
                    + e.getMessage() + ") ; rien n'est écrit, le module reste coupé jusqu'au prochain démarrage.");
            return false;
        }
    }

    /**
     * Retire les anciens modules de SHTweaks repris dans le fichier du module, quand le fichier du module porte bien
     * toutes leurs valeurs ; sinon le fichier reste et la console le dit.
     */
    private static void removeMerged(Context plugin, Spec spec, Path plugins, Path moduleFile) throws IOException, Echec {
        Map<String, Object> merged = null;
        for (Part part : spec.parts()) {
            if (!part.source().startsWith("SHTweaks/")) {
                continue;
            }
            Path old = plugins.resolve(part.source());
            if (!Files.exists(old)) {
                continue;
            }
            if (merged == null) {
                merged = leaves(strip(Files.readString(moduleFile, StandardCharsets.UTF_8)), moduleFile.getFileName().toString());
            }
            boolean same = true;
            for (Map.Entry<String, Object> leaf : leaves(strip(Files.readString(old, StandardCharsets.UTF_8)), part.source()).entrySet()) {
                if (!Objects.equals(merged.get(part.prefix() + "." + leaf.getKey()), leaf.getValue())) {
                    same = false;
                    break;
                }
            }
            if (same) {
                Files.delete(old);
            } else {
                plugin.logger().warning(spec.module() + " : " + part.source() + " n'est pas identique à ce que "
                        + ModuleFiles.fileName(spec.module()) + " en a repris ; fichier laissé en place, à vérifier.");
            }
        }
    }

    private static Path firstExisting(Path plugins, Spec spec) {
        for (Part part : spec.parts()) {
            Path file = plugins.resolve(part.source());
            if (Files.exists(file)) {
                return file;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ plan

    /**
     * Prépare le fichier du module et les textes de messages, et vérifie que chaque valeur d'avant se relit à
     * l'identique.
     *
     * @param sources     texte de chaque ancien fichier de réglages présent, par chemin
     * @param jar         modules/&lt;id&gt;.yml du jar
     * @param oldMessages ancien messages.yml, null s'il n'y en a pas
     * @param jarMessages messages.yml du jar
     */
    static Plan plan(Spec spec, Map<String, String> sources, String jar, String oldMessages, String jarMessages)
            throws Echec {
        String newline = jar.contains("\r\n") ? "\r\n" : "\n";
        jar = strip(jar).replace("\r\n", "\n");
        String module = spec.module();
        boolean prefixed = spec.parts().stream().anyMatch(part -> part.prefix() != null);
        Map<String, Object> jarLeaves = leaves(jar, ModuleFiles.fileName(module) + " du jar");
        Map<String, Object> expected = new TreeMap<>();
        String result;
        String summary;

        if (!prefixed) {
            Part part = spec.parts().getFirst();
            String text = sources.get(part.source());
            if (text == null || strip(text).isBlank()) {
                // Le plugin tournait avec les réglages du jar
                expected.putAll(jarLeaves);
                expected.put("enabled", Boolean.TRUE);
                result = withEnabled(jar, true);
                summary = "réglages du jar";
            } else {
                String clean = strip(text);
                Map<String, Object> before = leaves(clean, "plugins/" + part.source());
                List<String> body = body(clean, part);
                StringBuilder out = new StringBuilder(header(jar));
                out.append("enabled: true\n");
                for (String line : body) {
                    out.append(line).append('\n');
                }
                result = out.toString();
                for (Map.Entry<String, Object> leaf : before.entrySet()) {
                    if (!isDropped(part, leaf.getKey())) {
                        expected.put(renamePath(part, leaf.getKey()), leaf.getValue());
                    }
                }
                expected.put("enabled", Boolean.TRUE);
                summary = expected.size() - 1 + " valeur(s)";
            }
        } else {
            List<String> lines = new ArrayList<>(Arrays.asList(jar.split("\n", -1)));
            boolean anyOn = false;
            List<String> done = new ArrayList<>();
            // Sections de bas en haut : les numéros de ligne du haut ne bougent pas
            List<MigrationEssentials.Section> sections = MigrationEssentials.sections(lines);
            for (int i = sections.size() - 1; i >= 0; i--) {
                MigrationEssentials.Section section = sections.get(i);
                Part part = spec.parts().stream().filter(p -> section.key().equals(p.prefix())).findFirst().orElse(null);
                if (part == null) {
                    continue;
                }
                String text = sources.get(part.source());
                if (text == null || strip(text).isBlank()) {
                    continue;
                }
                String clean = strip(text);
                Map<String, Object> before = leaves(clean, "plugins/" + part.source());
                List<String> body = new ArrayList<>();
                if (!part.ownEnabled()) {
                    body.add("enabled: true");
                }
                body.addAll(body(clean, part));
                List<String> indented = new ArrayList<>();
                for (String line : body) {
                    indented.add(line.isBlank() ? "" : "  " + line);
                }
                List<String> replaced = new ArrayList<>(lines.subList(0, section.keyLine() + 1));
                replaced.addAll(indented);
                replaced.addAll(lines.subList(section.end(), lines.size()));
                lines = replaced;
                for (Map.Entry<String, Object> leaf : before.entrySet()) {
                    if (!isDropped(part, leaf.getKey())) {
                        expected.put(part.prefix() + "." + renamePath(part, leaf.getKey()), leaf.getValue());
                    }
                }
                if (!part.ownEnabled()) {
                    expected.put(part.prefix() + ".enabled", Boolean.TRUE);
                }
                if (Boolean.TRUE.equals(expected.get(part.prefix() + ".enabled"))) {
                    anyOn = true;
                }
                done.add(part.prefix());
            }
            // Les parties sans ancien fichier gardent ce que le jar apporte (coupées)
            for (Map.Entry<String, Object> leaf : jarLeaves.entrySet()) {
                String top = leaf.getKey().split("\\.", 2)[0];
                if (!done.contains(top) && !leaf.getKey().equals("enabled")) {
                    expected.put(leaf.getKey(), leaf.getValue());
                }
            }
            expected.put("enabled", anyOn);
            result = withEnabled(String.join("\n", lines), anyOn);
            summary = "parties " + String.join(", ", done);
        }

        Map<String, Object> got = leaves(result, ModuleFiles.fileName(module) + " préparé");
        if (!new TreeMap<>(expected).equals(new TreeMap<>(got))) {
            for (String key : expected.keySet()) {
                if (!Objects.equals(expected.get(key), got.get(key))) {
                    throw new Echec(key + " ne se relit pas à l'identique");
                }
            }
            throw new Echec("options en trop dans le fichier préparé");
        }

        Map<String, String> overrides = messages(spec, oldMessages, jarMessages);
        String text = newline.equals("\n") ? result : result.replace("\n", newline);
        return new Plan(text, overrides, summary);
    }

    /** Textes de l'ancien messages.yml qui diffèrent de ceux du jar : ce que le serveur voyait doit rester ce qu'il voit. */
    private static Map<String, String> messages(Spec spec, String oldMessages, String jarMessages) throws Echec {
        Map<String, String> overrides = new TreeMap<>();
        if (oldMessages == null || spec.messages().isEmpty()) {
            return overrides;
        }
        Map<String, Object> old = leaves(strip(oldMessages), "plugins/" + spec.folder() + "/messages.yml");
        Map<String, Object> jar = leaves(strip(jarMessages), "messages.yml du jar");
        for (Map.Entry<String, String> key : spec.messages().entrySet()) {
            Object value = old.get(key.getKey());
            if (!(value instanceof String text)) {
                continue;
            }
            String converted = spec.convert().apply(text);
            Object bundled = jar.get(spec.module() + "." + key.getValue());
            if (bundled == null) {
                throw new Echec("messages.yml du jar : " + spec.module() + "." + key.getValue() + " absent");
            }
            if (!converted.equals(bundled)) {
                overrides.put(key.getValue(), converted);
            }
        }
        return overrides;
    }

    /** Variables d'un ancien texte à la forme des messages de SHTweaks : %nom% et {NOM} deviennent {nom}. */
    static String variables(String text) {
        Matcher percent = VARIABLE.matcher(text);
        String once = percent.replaceAll(m -> "{" + m.group(1).toLowerCase(java.util.Locale.ROOT) + "}");
        Matcher upper = UPPER_VARIABLE.matcher(once);
        return upper.replaceAll(m -> "{" + m.group(1).toLowerCase(java.util.Locale.ROOT) + "}");
    }

    // ------------------------------------------------------------------------------------------------ texte

    /** Corps d'un ancien fichier : sans son en-tête ni les options abandonnées, options renommées. */
    private static List<String> body(String text, Part part) {
        List<String> lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));
        // L'en-tête de l'ancien plugin part ; le commentaire collé à la première option reste avec elle
        int first = 0;
        while (first < lines.size() && (lines.get(first).isBlank() || lines.get(first).startsWith("#"))) {
            first++;
        }
        while (first > 0 && lines.get(first - 1).startsWith("#")) {
            first--;
        }
        List<String> body = new ArrayList<>();
        Deque<Map.Entry<Integer, String>> path = new ArrayDeque<>();
        int skipIndent = -1;
        for (int i = first; i < lines.size(); i++) {
            String line = lines.get(i);
            if (skipIndent >= 0) {
                if (continuesSkipped(lines, i, skipIndent)) {
                    continue;
                }
                skipIndent = -1;
                if (line.isBlank() && !body.isEmpty() && body.getLast().isBlank()) {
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
                path.push(Map.entry(indent, unquote(key.group(2))));
                String full = full(path);
                if (isDropped(part, full)) {
                    // Les commentaires collés au-dessus de l'option abandonnée partent avec elle
                    while (!body.isEmpty() && body.getLast().strip().startsWith("#")) {
                        body.removeLast();
                    }
                    skipIndent = indent;
                    continue;
                }
                String renamed = rename(part, full);
                if (renamed != null) {
                    line = key.group(1) + renamed + ":" + key.group(3);
                }
            }
            if (stripped.startsWith("#")) {
                for (Map.Entry<String, String> fix : COMMENT_FIXES.entrySet()) {
                    line = line.replace(fix.getKey(), fix.getValue());
                }
            }
            body.add(line);
        }
        while (!body.isEmpty() && body.getLast().isBlank()) {
            body.removeLast();
        }
        return body;
    }

    /** La ligne fait encore partie de l'option abandonnée (plus indentée, élément de liste, ou ligne vide au milieu). */
    private static boolean continuesSkipped(List<String> lines, int at, int keyIndent) {
        String line = lines.get(at);
        if (line.isBlank()) {
            for (int next = at + 1; next < lines.size(); next++) {
                if (!lines.get(next).isBlank()) {
                    return continuesSkipped(lines, next, keyIndent);
                }
            }
            return false;
        }
        int indent = indentOf(line);
        return indent > keyIndent || indent == keyIndent && line.strip().startsWith("- ");
    }

    private static int indentOf(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') {
            n++;
        }
        return n;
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

    /** Le texte du jar avec « enabled: x » en tête de ses options. */
    private static String withEnabled(String text, boolean on) throws Echec {
        Matcher enabled = Pattern.compile("(?m)^enabled:[ \\t]*\\S+.*$").matcher(text);
        if (!enabled.find()) {
            throw new Echec("fichier du jar sans enabled");
        }
        String result = enabled.replaceFirst("enabled: " + on);
        return result.endsWith("\n") ? result : result + "\n";
    }

    private static String full(Deque<Map.Entry<Integer, String>> path) {
        List<String> keys = new ArrayList<>();
        path.descendingIterator().forEachRemaining(entry -> keys.add(entry.getValue()));
        return String.join(".", keys);
    }

    private static boolean isDropped(Part part, String full) {
        for (String pattern : part.dropped()) {
            if (matches(pattern, full) || full.startsWith(pattern.replace("*", "") + ".") && !pattern.contains("*")) {
                return true;
            }
        }
        return false;
    }

    /** Nouveau nom de la dernière clé du chemin, ou null s'il ne change pas. */
    private static String rename(Part part, String full) {
        for (Map.Entry<String, String> entry : part.renamed().entrySet()) {
            if (matches(entry.getKey(), full)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String renamePath(Part part, String full) {
        // Une option renommée garde ses sous-options : le nom change à sa place dans le chemin
        String[] segments = full.split("\\.");
        StringBuilder prefix = new StringBuilder();
        List<String> result = new ArrayList<>();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                prefix.append('.');
            }
            prefix.append(segments[i]);
            String renamed = rename(part, prefix.toString());
            result.add(renamed == null ? segments[i] : renamed);
        }
        return String.join(".", result);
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

    private static String unquote(String key) {
        return key.length() >= 2 && (key.startsWith("'") || key.startsWith("\"")) ? key.substring(1, key.length() - 1) : key;
    }

    private static String strip(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    // ------------------------------------------------------------------------------------------------ lecture

    /** Toutes les valeurs d'un texte YAML, à plat (chemin à points), lues sans rien instancier du jeu. */
    static Map<String, Object> leaves(String text, String name) throws Echec {
        Object root;
        try {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).load(FusionYaml.lecteur(text));
        } catch (YAMLException e) {
            throw new Echec(name + " illisible : " + firstLine(e));
        }
        Map<String, Object> values = new TreeMap<>();
        if (root instanceof Map<?, ?> map) {
            flatten("", map, values);
        } else if (root != null) {
            throw new Echec(name + " n'est pas une suite d'options");
        }
        return values;
    }

    private static void flatten(String prefix, Map<?, ?> map, Map<String, Object> out) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String path = prefix + entry.getKey();
            if (entry.getValue() instanceof Map<?, ?> child && !child.isEmpty()) {
                flatten(path + ".", child, out);
            } else {
                out.put(path, entry.getValue());
            }
        }
    }

    private static String firstLine(Exception e) {
        String message = String.valueOf(e.getMessage());
        int cut = message.indexOf('\n');
        return cut < 0 ? message : message.substring(0, cut);
    }

    // ------------------------------------------------------------------------------------------------ écriture

    private static void copy(Path from, Path to) throws IOException {
        Files.createDirectories(to.getParent());
        Path temp = to.resolveSibling(to.getFileName() + ".reprise");
        try {
            Files.copy(from, temp, StandardCopyOption.REPLACE_EXISTING);
            if (!Arrays.equals(Files.readAllBytes(from), Files.readAllBytes(temp))) {
                throw new IOException("copie de " + from.getFileName() + " différente de l'original");
            }
            permissions(from, temp);
            Files.move(temp, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void write(Path file, String text, Path permissionsFrom) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".reprise");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            if (!Files.readString(temp, StandardCharsets.UTF_8).equals(text)) {
                throw new IOException(file.getFileName() + " ne se relit pas comme il a été écrit");
            }
            if (permissionsFrom != null) {
                permissions(permissionsFrom, temp);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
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

    // ------------------------------------------------------------------------------------------------ messages.yml

    /** Écrit les textes dans la section du module de messages.yml, créée (avec le fichier) si elle manque. */
    private static void writeMessages(Context plugin, String module, Map<String, String> overrides)
            throws IOException, Echec {
        Path file = plugin.dataFolder().resolve("messages.yml");
        String text;
        if (Files.exists(file)) {
            text = Files.readString(file, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
        } else {
            text = plugin.bundled("messages.yml");
        }
        String updated = withMessages(text, module, overrides);
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling("messages.yml.reprise");
        try {
            Files.writeString(temp, updated, StandardCharsets.UTF_8);
            if (Files.exists(file)) {
                permissions(file, temp);
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Le texte de messages.yml avec ces textes dans la section du module, le reste du fichier tel qu'il est écrit. */
    static String withMessages(String text, String module, Map<String, String> overrides) throws Echec {
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        Map<String, Object> before = leaves(text, "messages.yml");
        boolean section = before.keySet().stream().anyMatch(key -> key.startsWith(module + "."));
        String updated = text;
        if (!section) {
            StringBuilder add = new StringBuilder();
            if (!updated.isEmpty() && !updated.endsWith("\n")) {
                add.append(newline);
            }
            add.append(newline).append(module).append(':').append(newline);
            for (Map.Entry<String, String> entry : overrides.entrySet()) {
                add.append("  ").append(entry.getKey()).append(": ").append(quoted(entry.getValue())).append(newline);
            }
            updated = updated + add;
        } else {
            for (Map.Entry<String, String> entry : overrides.entrySet()) {
                try {
                    updated = ConfigEdit.setEntry(updated, module, entry.getKey(), List.of(quoted(entry.getValue())));
                } catch (InvalidConfigurationException e) {
                    throw new Echec("messages.yml : " + module + "." + entry.getKey() + " : " + e.getMessage());
                }
            }
        }
        Map<String, Object> after = leaves(updated, "messages.yml préparé");
        for (Map.Entry<String, String> entry : overrides.entrySet()) {
            if (!entry.getValue().equals(after.get(module + "." + entry.getKey()))) {
                throw new Echec("messages.yml : " + module + "." + entry.getKey() + " ne se relit pas à l'identique");
            }
        }
        for (Map.Entry<String, Object> entry : before.entrySet()) {
            if (!overrides.containsKey(entry.getKey().startsWith(module + ".") ? entry.getKey().substring(module.length() + 1) : "")
                    && !Objects.equals(entry.getValue(), after.get(entry.getKey()))) {
                throw new Echec("messages.yml : " + entry.getKey() + " aurait changé");
            }
        }
        return updated;
    }

    /** Un texte en YAML : entre apostrophes, ou entre guillemets s'il a un retour à la ligne ou un caractère de commande. */
    static String quoted(String value) {
        boolean plain = value.chars().noneMatch(c -> c < 0x20 || c == 0x7f);
        if (plain) {
            return "'" + value.replace("'", "''") + "'";
        }
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '\r' -> out.append("\\r");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        out.append(String.format("\\x%02x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
