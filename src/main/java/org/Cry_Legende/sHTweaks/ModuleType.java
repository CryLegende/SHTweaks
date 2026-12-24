package org.Cry_Legende.sHTweaks;

import org.bukkit.plugin.PluginManager;

import java.util.List;
import java.util.function.Supplier;

/**
 * Module connu du plugin. Son nom est celui de son fichier (modules/&lt;id&gt;.yml), de sa section de messages.yml et
 * le segment de ses permissions (shtweaks.&lt;id&gt;.&lt;permission&gt;).
 *
 * @param factory         appelé seulement si les plugins requis sont là (ses classes ne sont pas chargées sinon)
 * @param requiredPlugins plugins sans lesquels le module reste coupé
 * @param contents        sections de contenu de son fichier : les entrées d'exemple du jar n'y sont jamais ajoutées
 *                        ni lues à la place d'une valeur absente
 * @param dataFiles       autres fichiers YAML qu'il lit (données) : illisibles, le module garde ce qu'il avait
 */
record ModuleType(String id, Supplier<Module> factory, List<String> requiredPlugins, List<String> contents,
                  List<String> dataFiles) {

    static ModuleType of(String id, Supplier<Module> factory, String... requiredPlugins) {
        return new ModuleType(id, factory, List.of(requiredPlugins), List.of(), List.of());
    }

    ModuleType contents(String... sections) {
        return new ModuleType(id, factory, requiredPlugins, List.of(sections), dataFiles);
    }

    ModuleType dataFiles(String... files) {
        return new ModuleType(id, factory, requiredPlugins, contents, List.of(files));
    }

    /** Premier plugin requis absent ou désactivé, ou null s'ils sont tous là. */
    String missingPlugin(PluginManager plugins) {
        for (String required : requiredPlugins) {
            if (!plugins.isPluginEnabled(required)) {
                return required;
            }
        }
        return null;
    }
}
