package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;

/**
 * Fait tomber des flocons autour des joueurs dans les mondes choisis, à ciel ouvert seulement. Le fil du serveur ne
 * lit que ce qui demande le monde (météo, positions des joueurs, tables de toit) ; les flocons sont ensuite tirés,
 * comparés aux toits et envoyés depuis une tâche asynchrone. Chaque joueur coupe la neige pour lui par /snow.
 */
public final class SnowModule extends Module {

    // Un flocon n'est envoyé que s'il part au moins à cette hauteur au-dessus du toit de sa colonne
    private static final int ROOF_CLEARANCE = 2;

    // Posé sur les joueurs qui ont coupé la neige, gardé dans leurs données (clé de l'ancien plugin : les choix restent)
    @SuppressWarnings("deprecation")
    private static final NamespacedKey HIDDEN = new NamespacedKey("shsnow", "hidden");

    private SnowSettings settings;
    private SnowRoofs roofs;

    private final LongAdder waves = new LongAdder();
    private final LongAdder viewersSeen = new LongAdder();
    private final LongAdder flakes = new LongAdder();
    private final LongAdder syncNanos = new LongAdder();
    private final LongAdder asyncNanos = new LongAdder();
    private long startedAt;

    @Override
    protected void load(ConfigurationSection config) {
        settings = SnowSettings.load(config, plugin.getLogger(), "modules/" + id() + ".yml");
        roofs = new SnowRoofs(settings.ignoredRoofBlocks(), settings.roofCacheTicks());
        startedAt = System.nanoTime();
        repeat(this::wave, settings.intervalTicks(), settings.intervalTicks());
    }

    /** Une vague : lecture du monde sur le fil du serveur, puis tirage et envoi en asynchrone. */
    private void wave() {
        SnowSettings current = settings;
        if (current.particles().isEmpty() || current.particlesPerPlayer() == 0) {
            return;
        }
        long started = System.nanoTime();
        Server server = plugin.getServer();
        int tick = server.getCurrentTick();
        roofs.purge(tick);

        List<Viewer> viewers = new ArrayList<>();
        for (String name : current.worlds()) {
            World world = server.getWorld(name);
            if (world == null || current.stopInRain() && world.hasStorm()) {
                continue;
            }
            for (Player player : world.getPlayers()) {
                if (isHidden(player)) {
                    continue;
                }
                double x = player.getX();
                double z = player.getZ();
                viewers.add(new Viewer(player, x, player.getY(), z, roofs.around(world, x, z, current.radius(), tick)));
            }
        }
        waves.increment();
        if (!viewers.isEmpty()) {
            viewersSeen.add(viewers.size());
            server.getScheduler().runTaskAsynchronously(plugin, () -> {
                long begin = System.nanoTime();
                int sent = 0;
                for (Viewer viewer : viewers) {
                    sent += snow(current, viewer);
                }
                flakes.add(sent);
                asyncNanos.add(System.nanoTime() - begin);
            });
        }
        syncNanos.add(System.nanoTime() - started);
    }

    /** Asynchrone : travaille sur l'instantané pris par le fil du serveur, ne lit jamais le monde. */
    private int snow(SnowSettings current, Viewer viewer) {
        Player player = viewer.player();
        if (!player.isOnline()) {
            return 0;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        List<Particle> particles = current.particles();
        int kinds = particles.size();
        double radius = current.radius();
        double speed = current.fallSpeed();
        // Le client n'affiche aucune particule à plus de 32 blocs de sa caméra : les flocons plus loin ne sont pas envoyés
        double max = current.maxDistance();
        double maxSquared = max > 0 ? max * max : Double.MAX_VALUE;
        // Niveau de détail : au-delà de lod.distance seule une part des flocons part ; la neige proche ne change pas
        double lod = current.lodDistance();
        double lodSquared = lod > 0 ? lod * lod : Double.MAX_VALUE;
        double farFraction = current.lodFarFraction();
        int sent = 0;
        for (int i = 0; i < current.particlesPerPlayer(); i++) {
            double dx = random.nextDouble(-radius, radius);
            double dy = random.nextDouble(-radius, radius);
            double dz = random.nextDouble(-radius, radius);
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            if (distanceSquared > maxSquared || distanceSquared > lodSquared && random.nextDouble() >= farFraction) {
                continue;
            }
            double x = viewer.x() + dx;
            double y = viewer.y() + dy;
            double z = viewer.z() + dz;
            if (y - ROOF_CLEARANCE < viewer.roofs().roofY((int) Math.floor(x), (int) Math.floor(z))) {
                continue;
            }
            // Avec un compte de 0, le décalage est la direction du flocon et la valeur en plus sa vitesse
            player.spawnParticle(particles.get(sent++ % kinds), x, y, z, 0, 0, -1, 0, speed);
        }
        return sent;
    }

    private record Viewer(Player player, double x, double y, double z, SnowRoofs.RoofGrid roofs) {
    }

    private static boolean isHidden(Player player) {
        return player.getPersistentDataContainer().has(HIDDEN);
    }

    /** Change le choix du joueur ; vrai quand la neige est maintenant coupée pour lui. */
    private static boolean toggle(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (data.has(HIDDEN)) {
            data.remove(HIDDEN);
            return false;
        }
        data.set(HIDDEN, PersistentDataType.BOOLEAN, true);
        return true;
    }

    /**
     * /snow [toggle], appelée par la commande de SHTweaks (enregistrée par l'interface de commandes de Paper : /snow
     * existe aussi dans WorldEdit, et seule cette voie les fait cohabiter).
     */
    public boolean run(CommandSender sender, String[] args) {
        if (!has(sender, "toggle")) {
            send(sender, "no-permission");
            return true;
        }
        if (args.length > 0 && !args[0].equalsIgnoreCase("toggle")) {
            send(sender, "usage");
            return true;
        }
        if (!(sender instanceof Player player)) {
            send(sender, "players-only");
            return true;
        }
        send(player, toggle(player) ? "disabled" : "enabled");
        return true;
    }

    /** Résumé des compteurs depuis le démarrage du module. */
    private String stats() {
        long n = waves.sum();
        return String.format(Locale.ROOT,
                "%d min, %d vagues (%.1f µs sur le fil du serveur, %.1f µs en asynchrone par vague), %d joueurs vus, %d flocons envoyés",
                (System.nanoTime() - startedAt) / 60_000_000_000L, n, n == 0 ? 0.0 : syncNanos.sum() / 1000.0 / n,
                n == 0 ? 0.0 : asyncNanos.sum() / 1000.0 / n, viewersSeen.sum(), flakes.sum());
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("stats")) {
            send(sender, "stats", "stats", stats());
        } else {
            send(sender, "admin-usage");
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("stats") : List.of();
    }
}
