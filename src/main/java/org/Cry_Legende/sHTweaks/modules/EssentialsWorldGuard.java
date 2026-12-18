package org.Cry_Legende.sHTweaks.modules;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.util.Location;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.session.MoveType;
import com.sk89q.worldguard.session.Session;
import com.sk89q.worldguard.session.SessionManager;
import com.sk89q.worldguard.session.handler.Handler;
import org.Cry_Legende.sHTweaks.SHTweaks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Accès à WorldGuard de la fonction « zones » du module essentials. Cette classe n'est chargée que si WorldGuard est
 * là : rien dans {@link EssentialsZones} ni dans le module ne cite ses classes.
 * <p>
 * Le gestionnaire est branché une fois au démarrage du plugin et reste branché tant qu'il tourne : les sessions des
 * joueurs ne reçoivent un gestionnaire qu'à leur création, il doit donc déjà être là quand ils arrivent, que le module
 * soit actif ou non. Coupé, il ne fait rien.
 */
public final class EssentialsWorldGuard {

    private static Handler.Factory<Crossing> factory;

    private EssentialsWorldGuard() {
    }

    /** Branche la détection d'entrée et de sortie de région sur les sessions WorldGuard. */
    public static void register(SHTweaks plugin) {
        if (factory != null) {
            return;
        }
        factory = new Handler.Factory<>() {
            @Override
            public Crossing create(Session session) {
                return new Crossing(session, plugin);
            }
        };
        SessionManager sessions = WorldGuard.getInstance().getPlatform().getSessionManager();
        if (!sessions.registerHandler(factory, null)) {
            plugin.getLogger().warning("essentials : WorldGuard a refusé le gestionnaire de zones, entrée et sortie des régions non détectées.");
            factory = null;
            return;
        }
        // Rechargement à chaud : les sessions des joueurs déjà connectés ont été créées sans ce gestionnaire (WorldGuard ne
        // le donne qu'aux sessions nouvelles) ; il leur est ajouté ici, sinon leurs entrées et sorties de zone passent
        // inaperçues jusqu'à leur prochaine connexion.
        int ajoutes = 0;
        try {
            for (Player online : Bukkit.getOnlinePlayers()) {
                Session session = sessions.getIfPresent(com.sk89q.worldguard.bukkit.WorldGuardPlugin.inst().wrapPlayer(online));
                if (session != null && session.getHandler(Crossing.class) == null) {
                    session.register(factory.create(session));
                    ajoutes++;
                }
            }
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().warning("essentials : gestionnaire de zones non ajouté aux joueurs déjà connectés (" + e
                    + ") : leurs zones reprennent à leur prochaine connexion.");
        }
        if (ajoutes > 0) {
            plugin.getLogger().info("essentials : gestionnaire de zones ajouté aux sessions de " + ajoutes + " joueur(s) déjà connecté(s).");
        }
    }

    public static void unregister() {
        if (factory != null) {
            WorldGuard.getInstance().getPlatform().getSessionManager().unregisterHandler(factory);
            factory = null;
        }
    }

    /** Régions d'une position, la plus prioritaire d'abord. */
    static EssentialsZones.RegionLookup lookup() {
        RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
        return location -> ids(container.createQuery().getApplicableRegions(BukkitAdapter.adapt(location)).getRegions());
    }

    private static List<String> ids(Set<ProtectedRegion> regions) {
        if (regions.isEmpty()) {
            return List.of();
        }
        List<ProtectedRegion> sorted = new ArrayList<>(regions);
        sorted.sort(Comparator.comparingInt(ProtectedRegion::getPriority).reversed());
        List<String> ids = new ArrayList<>(sorted.size());
        for (ProtectedRegion region : sorted) {
            ids.add(region.getId().toLowerCase(Locale.ROOT));
        }
        return ids;
    }

    /** Appelé par WorldGuard quand le joueur franchit une limite de région, jamais pour un déplacement qui n'en franchit pas. */
    private static final class Crossing extends Handler {

        private final SHTweaks plugin;

        Crossing(Session session, SHTweaks plugin) {
            super(session);
            this.plugin = plugin;
        }

        @Override
        public boolean onCrossBoundary(LocalPlayer player, Location from, Location to, ApplicableRegionSet toSet,
                                       Set<ProtectedRegion> entered, Set<ProtectedRegion> exited, MoveType moveType) {
            if (entered.isEmpty() && exited.isEmpty()) {
                return true;
            }
            EssentialsZones zones = EssentialsZones.current();
            if (zones == null) {
                return true;
            }
            long start = System.nanoTime();
            zones.crossings.increment();
            Map<String, EssentialsZones.Zone> inWorld = zones.world(((World) to.getExtent()).getName());
            if (inWorld != null && (concerns(inWorld, entered) || concerns(inWorld, exited))) {
                zones.concerned.increment();
                Player bukkit = Bukkit.getPlayer(player.getUniqueId());
                if (bukkit != null) {
                    if (moveType.isTeleport() || moveType == MoveType.RESPAWN) {
                        // La position du joueur n'est sûre qu'une fois la téléportation faite (ou refusée par un autre plugin)
                        zones.refreshLater(bukkit, moveType != MoveType.RESPAWN);
                    } else {
                        zones.update(bukkit, ids(toSet.getRegions()), true);
                    }
                }
            }
            zones.crossNanos.add(System.nanoTime() - start);
            return true;
        }

        private static boolean concerns(Map<String, EssentialsZones.Zone> inWorld, Set<ProtectedRegion> regions) {
            for (ProtectedRegion region : regions) {
                if (inWorld.containsKey(region.getId().toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
            return false;
        }
    }
}
