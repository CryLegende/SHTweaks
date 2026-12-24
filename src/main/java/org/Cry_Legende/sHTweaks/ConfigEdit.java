package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.socle.FusionYaml;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Change une seule entrée d'un fichier YAML en laissant le reste du fichier tel qu'il est écrit : commentaires, ordre,
 * guillemets et lignes vides. Le texte obtenu est relu avant d'être rendu : si autre chose que l'entrée a changé,
 * rien n'est écrit.
 */
final class ConfigEdit {

    private static final Pattern PLAIN_KEY = Pattern.compile("[A-Za-z0-9_-]+");

    private ConfigEdit() {
    }

    /**
     * Remplace l'entrée « key » de la section « section » (chemin à points qui doit exister) par « body », ou l'ajoute
     * à la fin de la section.
     *
     * @param body lignes de l'entrée sous sa clé, sans indentation
     * @return le texte du fichier avec l'entrée changée
     */
    static String setEntry(String text, String section, String key, List<String> body)
            throws InvalidConfigurationException {
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(text.lines().toList());
        Node root;
        try {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).compose(FusionYaml.lecteur(text));
        } catch (YAMLException e) {
            throw new InvalidConfigurationException("fichier illisible");
        }
        if (!(root instanceof MappingNode mapping)) {
            throw new InvalidConfigurationException("fichier vide");
        }
        NodeTuple parent = null;
        String[] segments = section.split("\\.");
        for (int i = 0; i < segments.length; i++) {
            parent = find(mapping, segments[i]);
            if (parent == null) {
                throw new InvalidConfigurationException("section " + section + " absente");
            }
            Node value = parent.getValueNode();
            if (value instanceof MappingNode child) {
                mapping = child;
            } else if (i == segments.length - 1 && isEmpty(value)) {
                mapping = null;
            } else {
                throw new InvalidConfigurationException(section + " n'est pas une section");
            }
        }

        String name = PLAIN_KEY.matcher(key).matches() ? key : "'" + key.replace("'", "''") + "'";
        NodeTuple existing = mapping == null ? null : find(mapping, key);
        int indent;
        int from;
        int to;
        if (existing != null) {
            indent = existing.getKeyNode().getStartMark().getColumn();
            from = existing.getKeyNode().getStartMark().getLine();
            to = trimEnd(lines, from + 1, endLine(lines, existing.getValueNode()));
        } else if (mapping != null && !mapping.getValue().isEmpty()) {
            indent = mapping.getValue().getFirst().getKeyNode().getStartMark().getColumn();
            NodeTuple last = mapping.getValue().getLast();
            from = trimEnd(lines, last.getKeyNode().getStartMark().getLine() + 1, endLine(lines, mapping));
            to = from;
        } else {
            // Section vide (« worlds: » ou « worlds: {} ») : la clé reste seule sur sa ligne, l'entrée vient dessous
            int keyLine = parent.getKeyNode().getStartMark().getLine();
            int parentIndent = parent.getKeyNode().getStartMark().getColumn();
            lines.set(keyLine, " ".repeat(parentIndent) + segments[segments.length - 1] + ":");
            indent = parentIndent + 2;
            from = keyLine + 1;
            to = from;
        }
        List<String> entry = new ArrayList<>();
        entry.add(" ".repeat(indent) + name + ":");
        for (String line : body) {
            entry.add(" ".repeat(indent + 2) + line);
        }
        lines.subList(from, to).clear();
        lines.addAll(from, entry);

        String result = String.join(newline, lines) + (text.endsWith("\n") ? newline : "");
        verify(text, result, section + "." + key);
        return result;
    }

    /**
     * Retire l'entrée « key » de la section « section » (chemin à points qui doit exister), le reste du fichier tel
     * qu'il est écrit.
     *
     * @return le texte du fichier sans l'entrée
     */
    static String removeEntry(String text, String section, String key) throws InvalidConfigurationException {
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(text.lines().toList());
        Node root;
        try {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).compose(FusionYaml.lecteur(text));
        } catch (YAMLException e) {
            throw new InvalidConfigurationException("fichier illisible");
        }
        if (!(root instanceof MappingNode mapping)) {
            throw new InvalidConfigurationException("fichier vide");
        }
        for (String segment : section.split("\\.")) {
            NodeTuple parent = find(mapping, segment);
            if (parent == null || !(parent.getValueNode() instanceof MappingNode child)) {
                throw new InvalidConfigurationException("section " + section + " absente");
            }
            mapping = child;
        }
        NodeTuple existing = find(mapping, key);
        if (existing == null) {
            throw new InvalidConfigurationException("entrée " + key + " absente");
        }
        int from = existing.getKeyNode().getStartMark().getLine();
        int to = trimEnd(lines, from + 1, endLine(lines, existing.getValueNode()));
        lines.subList(from, to).clear();
        String result = String.join(newline, lines) + (text.endsWith("\n") ? newline : "");
        verify(text, result, section + "." + key);
        return result;
    }

    private static NodeTuple find(MappingNode mapping, String key) {
        for (NodeTuple tuple : mapping.getValue()) {
            if (tuple.getKeyNode() instanceof ScalarNode scalar && scalar.getValue().equals(key)) {
                return tuple;
            }
        }
        return null;
    }

    private static boolean isEmpty(Node value) {
        return value instanceof ScalarNode scalar && scalar.getValue().isEmpty()
                || value instanceof MappingNode map && map.getValue().isEmpty();
    }

    /** Première ligne après le nœud. La fin d'un bloc tombe au début du jeton suivant, qui n'en fait pas partie. */
    private static int endLine(List<String> lines, Node node) {
        Mark end = node.getEndMark();
        int line = end.getLine();
        if (line >= lines.size()) {
            return lines.size();
        }
        String text = lines.get(line);
        return text.substring(0, Math.min(end.getColumn(), text.length())).isBlank() ? line : line + 1;
    }

    /** Recule la fin d'une entrée avant ses lignes vides et commentaires de fin, qui annoncent la suivante. */
    private static int trimEnd(List<String> lines, int from, int to) {
        while (to > from) {
            String line = lines.get(to - 1).strip();
            if (!line.isEmpty() && !line.startsWith("#")) {
                break;
            }
            to--;
        }
        return to;
    }

    /** Relit les deux textes : seules les valeurs sous « changed » peuvent différer. */
    private static void verify(String before, String after, String changed) throws InvalidConfigurationException {
        YamlConfiguration old = new YamlConfiguration();
        old.loadFromString(before);
        YamlConfiguration updated = new YamlConfiguration();
        try {
            updated.loadFromString(after);
        } catch (InvalidConfigurationException e) {
            throw new InvalidConfigurationException("le fichier serait devenu illisible");
        }
        if (!Objects.equals(leaves(old, changed), leaves(updated, changed))) {
            throw new InvalidConfigurationException("d'autres réglages auraient changé");
        }
    }

    private static Map<String, Object> leaves(YamlConfiguration yaml, String skipped) {
        Map<String, Object> values = new java.util.TreeMap<>();
        for (Map.Entry<String, Object> entry : yaml.getValues(true).entrySet()) {
            String path = entry.getKey();
            if (entry.getValue() instanceof ConfigurationSection || path.equals(skipped) || path.startsWith(skipped + ".")) {
                continue;
            }
            values.put(path, entry.getValue());
        }
        return values;
    }
}
