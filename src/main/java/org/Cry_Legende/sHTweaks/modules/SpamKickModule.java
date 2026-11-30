package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Le jeu n'expulse plus un joueur pour « disconnect.spam » : commandes ou messages tapés trop vite, complétions
 * (Tab) ou clics du livre de recettes en rafale. Le serveur ignore toujours les complétions et les recettes en trop.
 * Comme l'expulsion était la seule limite des commandes, un joueur qui en envoie plus que commands-per-second par
 * seconde (command-burst d'un coup) voit les suivantes ignorées le temps de souffler, sans être expulsé.
 */
public final class SpamKickModule extends Module {

    /** Réserve de commandes d'un joueur : se remplit de commands-per-second par seconde, jusqu'à command-burst. */
    private static final class Bucket {
        double tokens;
        long refilledAt;
        long warnedAt;
    }

    private final Map<UUID, Bucket> buckets = new ConcurrentHashMap<>();
    private double perSecond;
    private double burst;

    @Override
    protected void load(ConfigurationSection config) {
        perSecond = Math.max(0, config.getDouble("commands-per-second", 20));
        burst = Math.max(1, config.getDouble("command-burst", 40));
    }

    @Override
    protected void unload() {
        buckets.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onKick(PlayerKickEvent event) {
        if (event.getCause() == PlayerKickEvent.Cause.SPAM) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (perSecond <= 0) {
            return;
        }
        Player player = event.getPlayer();
        long now = System.nanoTime();
        Bucket bucket = buckets.computeIfAbsent(player.getUniqueId(), id -> {
            Bucket fresh = new Bucket();
            fresh.tokens = burst;
            fresh.refilledAt = now;
            return fresh;
        });
        synchronized (bucket) {
            bucket.tokens = Math.min(burst, bucket.tokens + (now - bucket.refilledAt) / 1e9 * perSecond);
            bucket.refilledAt = now;
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return;
            }
            event.setCancelled(true);
            // Une barre d'action par seconde au plus, pas une par commande ignorée
            if (now - bucket.warnedAt < 1_000_000_000L) {
                return;
            }
            bucket.warnedAt = now;
        }
        Component bar = message("too-fast");
        if (bar != Component.empty()) {
            player.sendActionBar(bar);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        buckets.remove(event.getPlayer().getUniqueId());
    }
}
