package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Une plaque de saut, telle qu'elle est écrite dans jumppads/pads.yml : la clé « monde, x, y, z » et ses champs. Lue
 * par les fils de région à chaque déplacement, changée par les commandes : les champs sont volatils.
 */
final class JumpPad {

    final String world;
    final int x, y, z;
    volatile Material plate;
    volatile double power;
    volatile double angle;
    /** null : direction de marche (ou regard) du joueur. */
    volatile Double direction;
    /** null : particule de traînée par défaut, « NONE » : pas de traînée. */
    volatile String particle;
    /** null : aucune permission spécifique. */
    volatile String permission;
    final List<String> owners = new CopyOnWriteArrayList<>();

    JumpPad(String world, int x, int y, int z) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    static String key(String world, int x, int y, int z) {
        return world + ", " + x + ", " + y + ", " + z;
    }

    static String key(Location loc) {
        return key(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    String key() {
        return key(world, x, y, z);
    }

    /** Lit une entrée de jumppads/pads.yml ; null si la clé ou le bloc sont illisibles. */
    static JumpPad fromConfig(String key, ConfigurationSection section) {
        String[] parts = key.split(",");
        if (parts.length != 4 || section == null) {
            return null;
        }
        try {
            JumpPad pad = new JumpPad(parts[0].trim(), Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()), Integer.parseInt(parts[3].trim()));
            pad.plate = Material.matchMaterial(section.getString("plate", "SLIME_BLOCK"));
            if (pad.plate == null) {
                return null;
            }
            pad.power = section.getDouble("power", 10.0);
            pad.angle = section.getDouble("angle", 45.0);
            pad.direction = section.isSet("direction") ? section.getDouble("direction") : null;
            pad.particle = section.getString("particle");
            pad.permission = section.getString("permission");
            pad.owners.addAll(section.getStringList("owners"));
            return pad;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    void save(ConfigurationSection section) {
        section.set("owners", List.copyOf(owners));
        section.set("plate", plate.name());
        section.set("power", power);
        section.set("angle", angle);
        section.set("direction", direction);
        section.set("particle", particle);
        section.set("permission", permission);
    }

    Location center(World w) {
        return new Location(w, x + 0.5, y + (plate == Material.SLIME_BLOCK ? 1.05 : 0.1), z + 0.5);
    }
}
