package org.Cry_Legende.sHTweaks;

import org.Cry_Legende.socle.FichierConfig;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;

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
     * @throws InvalidConfigurationException si le fichier n'est pas du YAML valide (le message nomme la ligne)
     */
    static YamlConfiguration read(JavaPlugin plugin, ModuleType type) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = FichierConfig.charger(plugin, fileName(type.id()), type.contents().toArray(String[]::new));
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
}
