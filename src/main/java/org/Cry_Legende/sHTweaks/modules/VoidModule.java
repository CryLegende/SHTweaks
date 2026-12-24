package org.Cry_Legende.sHTweaks.modules;

import me.clip.placeholderapi.PlaceholderAPI;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.PluginManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Un joueur qui tombe dans le vide est ramené au point de retour du monde où il se trouve, sans dégâts de chute.
 * Seuls les mondes de modules/void.yml sont concernés ; un joueur en spectateur n'est jamais ramené. Avec kill-in-combat,
 * un joueur en combat (SHCombat) meurt au lieu d'être ramené, et son dernier adversaire est le tueur.
 */
public final class VoidModule extends Module {

    /** Point de retour d'un monde, et hauteur sous laquelle un joueur y est ramené. */
    private record Point(double x, double y, double z, float yaw, float pitch, double below) {
    }

    // Remplacés d'un bloc par /shtweaks void set pendant que les déplacements les lisent
    private volatile Map<String, Point> points = Map.of();
    private volatile double highest;
    private double below;
    private boolean killInCombat;
    private Sound sound;
    private float volume;
    private float pitch;

    @Override
    protected void load(ConfigurationSection config) {
        below = config.getDouble("below", -50);
        PluginManager plugins = plugin.getServer().getPluginManager();
        killInCombat = config.getBoolean("kill-in-combat", false);
        if (killInCombat && (plugins.getPlugin("SHCombat") == null || !plugins.isPluginEnabled("PlaceholderAPI"))) {
            killInCombat = false;
            warn("kill-in-combat", "demande SHCombat et PlaceholderAPI, un joueur en combat est ramené comme les autres.");
        }
        Map<String, Point> loaded = new HashMap<>();
        ConfigurationSection worlds = config.getConfigurationSection("worlds");
        if (worlds != null) {
            for (String name : worlds.getKeys(false)) {
                ConfigurationSection world = worlds.getConfigurationSection(name);
                Point point = world == null ? null : point(world);
                if (point == null) {
                    warn("worlds." + name, "position illisible (x/y/z attendu), monde ignoré.");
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
            warn("sound.name", "son inconnu « " + soundName + " », aucun son.");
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
        if (killInCombat && inCombat(player)) {
            // Au tick suivant : le serveur finit d'abord de traiter ce déplacement
            plugin.getServer().getScheduler().runTask(plugin, () -> kill(player));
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

    private static boolean inCombat(Player player) {
        return PlaceholderAPI.setPlaceholders(player, "%shcombat_en_combat%").equals("oui");
    }

    /** Mort par le vide, comme au jeu ; le dernier adversaire, s'il est encore connecté, en est le tueur. */
    private void kill(Player player) {
        // Un autre déplacement du même tick l'a déjà tué : sa mort a mis fin au combat
        if (!inCombat(player)) {
            return;
        }
        Player opponent = plugin.getServer().getPlayerExact(PlaceholderAPI.setPlaceholders(player, "%shcombat_adversaire%"));
        if (opponent != null) {
            player.setKiller(opponent);
        }
        player.damage(Float.MAX_VALUE, DamageSource.builder(DamageType.OUT_OF_WORLD).build());
        // Encore en combat : un autre plugin a refusé cette mort, il sera ramené à la fin de son délai
        if (!inCombat(player)) {
            send(player, "killed");
        }
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    /** /shtweaks void set : le point de retour du monde devient la position du joueur, écrite dans modules/void.yml. */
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
            plugin.writeModuleEntry(id(), "worlds", world, body);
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
