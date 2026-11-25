package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Sons d'ambiance (modules.ambientsounds.sounds) : chaque son est joué à une position d'un monde, aux seuls joueurs à
 * portée qui ne les ont pas coupés. Le choix d'un joueur est gardé sur lui (/shtweaks ambientsounds, menu /settings).
 *
 * <p>Un son ordinaire est joué au même moment à tous les joueurs à portée, à intervalle fixe ou tiré au sort. Une boucle
 * ({@code loop}) est propre à chaque joueur : elle commence quand il arrive à portée et reprend une fois finie s'il y est
 * encore. Le client continue un son commencé quand le joueur s'éloigne, sans qu'il l'entende : une boucle n'est pas
 * relancée s'il revient avant la fin. Un changement de monde coupe tous les sons du client : elle l'est alors.</p>
 *
 * <p>Une seule tâche, sur le thread principal : le planificateur Bukkit passe avant la phase où DivineMC fait tourner les
 * mondes en parallèle. Les joueurs d'un monde ne sont lus que si un de ses sons est à jouer, et rien n'est envoyé hors de
 * portée.</p>
 */
public final class AmbientSoundsModule extends Module {

    /** Distance, en blocs, à laquelle le jeu fait entendre un son de volume 1 ou moins. */
    private static final double HEARING_DISTANCE = 16.0;
    /** Bornes de hauteur du jeu : il y ramène lui-même les autres valeurs. */
    private static final float MIN_PITCH = 0.5F;
    private static final float MAX_PITCH = 2.0F;

    /** Sons d'un même monde, résolu à chaque passage : il peut être chargé après le démarrage (PhantomWorlds). */
    private record Zone(String world, List<Ambient> sounds) {
    }

    /** Son et curseur du joueur : ce qu'il faut arrêter chez celui qui coupe les sons. */
    private record Channel(Sound sound, SoundCategory category) {
    }

    private final class Ambient {

        private final String name;
        private final Channel channel;
        private final float volume;
        private final float pitch;
        private final Location position;
        private final double range;
        private final int minDelay;
        private final int maxDelay;
        private final boolean loop;
        /** Tick du prochain passage ; pour une boucle, du prochain contrôle des joueurs. */
        private long next;
        /** Boucle : tick où finit le passage en cours chez chaque joueur. */
        private final Map<UUID, Long> until = new ConcurrentHashMap<>();

        private Ambient(String name, Channel channel, ConfigurationSection config, Location position, int[] delay) {
            this.name = name;
            this.channel = channel;
            this.position = position;
            volume = (float) Math.max(0.0, config.getDouble("volume", 1.0));
            pitch = Math.clamp((float) config.getDouble("pitch", 1.0), MIN_PITCH, MAX_PITCH);
            double hearing = HEARING_DISTANCE * Math.max(1.0, volume);
            double wanted = config.getDouble("range", hearing);
            range = wanted > 0 ? wanted : hearing;
            minDelay = delay[0];
            maxDelay = delay[1];
            loop = config.getBoolean("loop", false);
            next = loop ? 1 : delay();
        }

        private int delay() {
            return minDelay == maxDelay ? minDelay : ThreadLocalRandom.current().nextInt(minDelay, maxDelay + 1);
        }

        private boolean reaches(Player player) {
            double dx = player.getX() - position.getX();
            double dy = player.getY() - position.getY();
            double dz = player.getZ() - position.getZ();
            return dx * dx + dy * dy + dz * dz <= range * range;
        }

        private void pass(List<Player> players) {
            next = tick + (loop ? loopCheck : delay());
            // Même tirage pour tous : les joueurs à portée entendent la même variante du son
            long seed = ThreadLocalRandom.current().nextLong();
            for (Player player : players) {
                if (!reaches(player) || isMuted(player)) {
                    continue;
                }
                if (loop) {
                    Long end = until.get(player.getUniqueId());
                    if (end != null && end > tick) {
                        continue;
                    }
                    until.put(player.getUniqueId(), tick + delay());
                }
                player.playSound(position, channel.sound(), channel.category(), volume, pitch, seed);
                sent++;
            }
        }
    }

    private final List<Zone> zones = new ArrayList<>();
    /** Sons et curseurs distincts de la configuration. */
    private final Set<Channel> channels = new HashSet<>();
    private NamespacedKey mutedKey;
    private BukkitTask task;
    private int loopCheck;
    private long tick;

    // coût mesuré, écrit dans la console à l'arrêt du module
    private long totalNanos;
    private long maxNanos;
    private long sent;
    private long startedAt;

    @Override
    protected void load(ConfigurationSection config) {
        mutedKey = new NamespacedKey(plugin, "ambientsounds-muted");
        loopCheck = Math.clamp(config.getInt("loop-check-ticks", 10), 1, 200);
        ConfigurationSection sounds = config.getConfigurationSection("sounds");
        if (sounds == null) {
            plugin.getLogger().warning(path("sounds") + " est introuvable.");
            return;
        }
        Map<String, List<Ambient>> byWorld = new LinkedHashMap<>();
        for (String name : sounds.getKeys(false)) {
            ConfigurationSection section = sounds.getConfigurationSection(name);
            Ambient ambient = section == null ? null : read(name, section);
            if (ambient != null) {
                byWorld.computeIfAbsent(section.getString("world"), world -> new ArrayList<>()).add(ambient);
                channels.add(ambient.channel);
            }
        }
        byWorld.forEach((world, list) -> zones.add(new Zone(world, List.copyOf(list))));
        startedAt = System.nanoTime();
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::run, 1L, 1L);
    }

    /** Un son de la configuration, ou null (avec un avertissement) s'il est mal réglé. */
    private Ambient read(String name, ConfigurationSection section) {
        String soundName = section.getString("sound");
        String position = section.getString("position");
        String replayEvery = section.getString("replayEvery");
        if (soundName == null || position == null || replayEvery == null || section.getString("world") == null) {
            return ignored(name, "il faut sound, world, position et replayEvery");
        }
        Sound sound = Sounds.sound(soundName);
        if (sound == null) {
            return ignored(name, "son « " + soundName + " » inconnu");
        }
        Location at = position(position);
        if (at == null) {
            return ignored(name, "position « " + position + " » invalide (x/y/z attendu)");
        }
        int[] delay = delay(replayEvery);
        if (delay == null) {
            return ignored(name, "replayEvery « " + replayEvery + " » invalide (un nombre de ticks, ou min-max)");
        }
        return new Ambient(name, new Channel(sound, category(name, section.getString("category", "AMBIENT"))), section, at, delay);
    }

    private Ambient ignored(String name, String reason) {
        plugin.getLogger().warning(path("sounds." + name) + " ignoré : " + reason + ".");
        return null;
    }

    private SoundCategory category(String name, String raw) {
        try {
            return SoundCategory.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning(path("sounds." + name + ".category") + " : « " + raw + " » inconnu, AMBIENT utilisé.");
            return SoundCategory.AMBIENT;
        }
    }

    /** « x/y/z », ou null. */
    private static Location position(String raw) {
        String[] parts = raw.split("/");
        if (parts.length != 3) {
            return null;
        }
        try {
            return new Location(null, Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Délais minimal et maximal de « 220 » ou « 200-400 », au moins un tick, ou null. */
    private static int[] delay(String raw) {
        String[] parts = raw.split("-");
        if (parts.length < 1 || parts.length > 2) {
            return null;
        }
        try {
            int first = Math.max(1, Integer.parseInt(parts[0].trim()));
            int second = parts.length == 1 ? first : Math.max(1, Integer.parseInt(parts[1].trim()));
            return new int[]{Math.min(first, second), Math.max(first, second)};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    protected void unload() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        // Les boucles repartent après un rechargement : celles d'avant sont arrêtées pour ne pas jouer en double
        for (Player player : Bukkit.getOnlinePlayers()) {
            for (Zone zone : zones) {
                for (Ambient ambient : zone.sounds()) {
                    if (ambient.until.remove(player.getUniqueId()) != null) {
                        player.stopSound(ambient.channel.sound(), ambient.channel.category());
                    }
                }
            }
        }
        zones.clear();
        channels.clear();
        if (tick > 0) {
            double seconds = Math.max(1e-3, (System.nanoTime() - startedAt) / 1e9);
            plugin.getLogger().info(String.format(Locale.ROOT,
                    "ambientsounds : %d ticks, %.1f µs par tick en moyenne, %.0f µs au maximum, %.1f sons envoyés par seconde.",
                    tick, totalNanos / 1000.0 / tick, maxNanos / 1000.0, sent / seconds));
        }
    }

    private void run() {
        long started = System.nanoTime();
        tick++;
        for (Zone zone : zones) {
            List<Player> players = null;
            for (Ambient ambient : zone.sounds()) {
                if (ambient.next > tick) {
                    continue;
                }
                if (players == null) {
                    World world = Bukkit.getWorld(zone.world());
                    players = world == null ? List.of() : world.getPlayers();
                }
                ambient.pass(players);
            }
        }
        long nanos = System.nanoTime() - started;
        totalNanos += nanos;
        maxNanos = Math.max(maxNanos, nanos);
    }

    private boolean isMuted(Player player) {
        return player.getPersistentDataContainer().has(mutedKey);
    }

    /** Coupe ou rend les sons d'ambiance à un joueur : le choix est gardé sur lui. */
    private void setMuted(Player player, boolean muted) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (muted) {
            data.set(mutedKey, PersistentDataType.BYTE, (byte) 1);
            for (Channel channel : channels) {
                player.stopSound(channel.sound(), channel.category());
            }
            forget(player);
        } else {
            data.remove(mutedKey);
        }
        send(player, muted ? "muted" : "unmuted");
    }

    /** Les boucles du joueur repartiront du début. */
    private void forget(Player player) {
        for (Zone zone : zones) {
            for (Ambient ambient : zone.sounds()) {
                ambient.until.remove(player.getUniqueId());
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        forget(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        forget(event.getPlayer());
    }

    @Override
    protected String placeholder(Player player, String key) {
        return key.equals("status") ? isMuted(player) ? "disabled" : "enabled" : null;
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        String action = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        if (action.equals("list") && args.length == 1) {
            list(sender);
            return;
        }
        if (args.length != 2 || !List.of("on", "off", "toggle").contains(action)) {
            send(sender, "usage");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            send(sender, "player-not-found", "player", args[1]);
            return;
        }
        boolean muted = action.equals("toggle") ? !isMuted(target) : action.equals("off");
        setMuted(target, muted);
        if (sender != target) {
            send(sender, muted ? "player-muted" : "player-unmuted", "player", target.getName());
        }
    }

    /** Les sons configurés, les plus proches d'abord pour un joueur. */
    private void list(CommandSender sender) {
        record Line(String world, Ambient ambient, double distance) {
        }
        Location from = sender instanceof Player player ? player.getLocation() : null;
        List<Line> lines = new ArrayList<>();
        for (Zone zone : zones) {
            boolean here = from != null && from.getWorld().getName().equals(zone.world());
            for (Ambient ambient : zone.sounds()) {
                lines.add(new Line(zone.world(), ambient,
                        here ? from.toVector().distance(ambient.position.toVector()) : Double.MAX_VALUE));
            }
        }
        lines.sort(Comparator.comparingDouble(Line::distance));
        send(sender, "list-header", "count", String.valueOf(lines.size()));
        for (Line line : lines) {
            Ambient ambient = line.ambient();
            World world = Bukkit.getWorld(line.world());
            long hearing = world == null ? 0
                    : world.getPlayers().stream().filter(player -> ambient.reaches(player) && !isMuted(player)).count();
            send(sender, line.distance() == Double.MAX_VALUE ? "list-line" : "list-line-near",
                    "name", ambient.name,
                    "sound", Registry.SOUND_EVENT.getKeyOrThrow(ambient.channel.sound()).getKey(),
                    "world", line.world(),
                    "x", number(ambient.position.getX()),
                    "y", number(ambient.position.getY()),
                    "z", number(ambient.position.getZ()),
                    "range", number(ambient.range),
                    "distance", number(line.distance()),
                    "players", String.valueOf(hearing));
        }
    }

    private static String number(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return List.of("list", "on", "off", "toggle");
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("list")) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
