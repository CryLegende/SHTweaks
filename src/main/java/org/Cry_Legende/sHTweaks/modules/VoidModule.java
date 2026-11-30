package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerMoveEvent;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Un joueur qui tombe dans le vide est ramené au point de retour du monde où il se trouve, sans dégâts de chute.
 * Seuls les mondes de config.yml sont concernés ; un joueur en spectateur n'est jamais ramené.
 */
public final class VoidModule extends Module {

    /** Point de retour d'un monde, et hauteur sous laquelle un joueur y est ramené. */
    private record Point(double x, double y, double z, float yaw, float pitch, double below) {
    }

    // Remplacés d'un bloc par /shtweaks void set pendant que les déplacements les lisent
    private volatile Map<String, Point> points = Map.of();
    private volatile double highest;
    private double below;
    private Sound sound;
    private float volume;
    private float pitch;

    @Override
    protected void load(ConfigurationSection config) {
        below = config.getDouble("below", -50);
        Map<String, Point> loaded = new HashMap<>();
        ConfigurationSection worlds = config.getConfigurationSection("worlds");
        if (worlds != null) {
            for (String name : worlds.getKeys(false)) {
                ConfigurationSection world = worlds.getConfigurationSection(name);
                Point point = world == null ? null : point(world);
                if (point == null) {
                    plugin.getLogger().warning(path("worlds." + name) + " : position illisible (x/y/z attendu), monde ignoré.");
                } else if (point.y() <= point.below()) {
                    plugin.getLogger().warning(path("worlds." + name) + " : le point de retour est sous la hauteur "
                            + point.below() + ", le joueur y retomberait sans fin : monde ignoré.");
                } else {
                    loaded.put(name, point);
                }
            }
        }
        publish(loaded);
        String soundName = config.getString("sound.name", "ENTITY_ENDERMAN_TELEPORT");
        sound = Sounds.sound(soundName);
        if (sound == null && !Sounds.silent(soundName)) {
            plugin.getLogger().warning(path("sound.name") + " : son inconnu « " + soundName + " », aucun son.");
        }
        volume = (float) config.getDouble("sound.volume", 0.3);
        pitch = (float) Math.clamp(config.getDouble("sound.pitch", 1.0), 0.5, 2.0);
    }

    private Point point(ConfigurationSection world) {
        String[] parts = world.getString("position", "").split("/");
        if (parts.length != 3) {
            return null;
        }
        try {
            return new Point(Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()), (float) world.getDouble("yaw"), (float) world.getDouble("pitch"),
                    world.getDouble("below", below));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void publish(Map<String, Point> map) {
        points = Map.copyOf(map);
        highest = map.values().stream().mapToDouble(Point::below).max().orElse(Double.NEGATIVE_INFINITY);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        // Au-dessus de toutes les hauteurs de retour : rien à chercher
        if (to.getY() >= highest) {
            return;
        }
        World world = to.getWorld();
        Point point = points.get(world.getName());
        if (point == null || to.getY() >= point.below()) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        player.setFallDistance(0);
        // Le serveur téléporte le joueur vers la nouvelle destination du déplacement
        event.setTo(new Location(world, point.x(), point.y(), point.z(), point.yaw(), point.pitch()));
        if (sound != null) {
            player.playSound(player, sound, SoundCategory.PLAYERS, volume, pitch);
        }
        send(player, "rescued");
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    /** /shtweaks void set : le point de retour du monde devient la position du joueur, écrite dans config.yml. */
    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("set")) {
            send(sender, "usage");
            return;
        }
        if (!(sender instanceof Player player)) {
            send(sender, "player-only");
            return;
        }
        Location at = player.getLocation();
        String world = at.getWorld().getName();
        Point old = points.get(world);
        double worldBelow = old == null ? below : old.below();
        if (at.getY() <= worldBelow) {
            send(sender, "set-too-low", "below", number(worldBelow));
            return;
        }
        List<String> body = new ArrayList<>(List.of(
                "position: \"" + number(at.getX()) + "/" + number(at.getY()) + "/" + number(at.getZ()) + "\"",
                "yaw: " + number(at.getYaw()),
                "pitch: " + number(at.getPitch())));
        if (worldBelow != below) {
            body.add("below: " + number(worldBelow));
        }
        try {
            plugin.writeConfigEntry("modules.void.worlds", world, body);
        } catch (IOException | InvalidConfigurationException e) {
            send(sender, "set-error", "error", String.valueOf(e.getMessage()));
            return;
        }
        Map<String, Point> updated = new HashMap<>(points);
        updated.put(world, new Point(round(at.getX()), round(at.getY()), round(at.getZ()), (float) round(at.getYaw()),
                (float) round(at.getPitch()), worldBelow));
        publish(updated);
        send(sender, "set", "world", world, "x", number(at.getX()), "y", number(at.getY()), "z", number(at.getZ()));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("set") : List.of();
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }

    /** Nombre au dixième, sans « .0 » inutile. */
    private static String number(double value) {
        double rounded = round(value);
        return rounded == Math.rint(rounded) ? String.valueOf((long) rounded) : String.format(Locale.ROOT, "%.1f", rounded);
    }
}
