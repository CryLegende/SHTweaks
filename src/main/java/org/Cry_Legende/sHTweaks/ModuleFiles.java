package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.socle.FichierConfig;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Fichiers des modules : modules/&lt;id&gt;.yml, un par module, lus et tenus à jour avec ceux du jar. */
final class ModuleFiles {

    static final String FOLDER = "modules";

    private ModuleFiles() {
    }

    /** Chemin du fichier d'un module dans le dossier du plugin. */
    static String fileName(String id) {
        return FOLDER + "/" + id + ".yml";
    }

    /**
     * Lit le fichier du module : créé depuis le jar s'il manque, options nouvelles du jar ajoutées (jamais dans ses
     * sections de contenu). Les valeurs du jar servent de valeurs par défaut, hors sections de contenu.
     *
     * @param legacy config.yml de l'ancienne forme quand ses modules n'ont pas pu être déplacés, sinon null : le
     *               module est alors lu dans sa section, sans toucher à son fichier
     * @throws InvalidConfigurationException si le fichier n'est pas du YAML valide (le message nomme la ligne)
     */
    static YamlConfiguration read(JavaPlugin plugin, ModuleType type, YamlConfiguration legacy)
            throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml;
        if (legacy != null && MigrationModules.OLD_MODULES.contains(type.id())) {
            yaml = fromLegacy(plugin, type.id(), legacy);
        } else {
            yaml = FichierConfig.charger(plugin, fileName(type.id()), type.contents().toArray(String[]::new));
        }
        Configuration defaults = yaml.getDefaults();
        if (defaults != null) {
            for (String section : type.contents()) {
                if (!section.contains("*")) {
                    defaults.set(section, null);
                }
            }
        }
        return yaml;
    }

    /** Vérifie qu'un fichier de données du module se lit ; absent, il n'y a rien à vérifier. */
    static void check(JavaPlugin plugin, String name) throws IOException, InvalidConfigurationException {
        File file = new File(plugin.getDataFolder(), name);
        if (file.exists()) {
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(file);
            } catch (InvalidConfigurationException e) {
                throw new InvalidConfigurationException(name + " : " + e.getMessage(), e);
            }
        }
    }

    /** Fichier du module dans le jar, ou null s'il n'en a pas. */
    static String bundled(JavaPlugin plugin, String id) throws IOException {
        try (InputStream in = plugin.getResource(fileName(id))) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Le module tel que le décrit l'ancien config.yml : sa section, ou les réglages du jar pour un module qui
     * tournait sans section, ou coupé sinon.
     */
    private static YamlConfiguration fromLegacy(JavaPlugin plugin, String id, YamlConfiguration legacy)
            throws IOException, InvalidConfigurationException {
        YamlConfiguration jar = new YamlConfiguration();
        String text = bundled(plugin, id);
        if (text != null) {
            jar.loadFromString(text);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection section = legacy.getConfigurationSection("modules." + id);
        if (section != null) {
            for (Map.Entry<String, Object> entry : section.getValues(true).entrySet()) {
                if (!(entry.getValue() instanceof ConfigurationSection)) {
                    yaml.set(entry.getKey(), entry.getValue());
                }
            }
            if (!section.contains("enabled", true)) {
                yaml.set("enabled", MigrationModules.ON_BY_DEFAULT.contains(id));
            }
        } else if (MigrationModules.ON_BY_DEFAULT.contains(id)) {
            yaml = jar;
        } else {
            yaml.set("enabled", false);
        }
        if (yaml != jar) {
            yaml.setDefaults(jar);
        }
        return yaml;
    }
}
