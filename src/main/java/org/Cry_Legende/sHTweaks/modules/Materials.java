package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.NomsJeu;
import org.bukkit.Material;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/** Lecture des listes de matériaux des fichiers des modules ; un nom inconnu est signalé puis ignoré. */
final class Materials {

    private Materials() {
    }

    static Set<Material> parse(List<String> names, Logger logger, String path) {
        Set<Material> materials = EnumSet.noneOf(Material.class);
        for (String name : names) {
            Material material = NomsJeu.materiau(name, null, null);
            if (material == null) {
                logger.warning(path + " : matériau inconnu « " + name + " », ignoré.");
            } else {
                materials.add(material);
            }
        }
        return materials;
    }
}
