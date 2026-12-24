package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Lecture des listes de matériaux des fichiers des modules. « #minecraft:doors » vaut pour tout un groupe du jeu : ses
 * nouveautés suivent toutes seules à chaque version. Un nom inconnu est signalé puis ignoré.
 */
final class Materials {

    private Materials() {
    }

    static Set<Material> parse(List<String> names, Logger logger, String path) {
        Set<Material> materials = EnumSet.noneOf(Material.class);
        for (String name : names) {
            if (name.startsWith("#")) {
                Tag<Material> group = group(name.substring(1));
                if (group == null) {
                    logger.warning(path + " : groupe du jeu inconnu « " + name + " », ignoré.");
                } else {
                    materials.addAll(group.getValues());
                }
                continue;
            }
            Material material = NomsJeu.materiau(name, null, null);
            if (material == null) {
                logger.warning(path + " : matériau inconnu « " + name + " », ignoré.");
            } else {
                materials.add(material);
            }
        }
        return materials;
    }

    /** Le groupe de blocs de ce nom, sinon le groupe d'objets ; null si le jeu n'a ni l'un ni l'autre. */
    private static Tag<Material> group(String name) {
        NamespacedKey key = NamespacedKey.fromString(name.strip().toLowerCase(Locale.ROOT));
        if (key == null) {
            return null;
        }
        Tag<Material> blocks = Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
        return blocks != null ? blocks : Bukkit.getTag(Tag.REGISTRY_ITEMS, key, Material.class);
    }
}
