package org.Cry_Legende.sHTweaks.loadingscreen;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

final class WorldChangeListener implements Listener {

    private final Handoffs handoffs;

    WorldChangeListener(Handoffs handoffs) {
        this.handoffs = handoffs;
    }

    // Last look at the teleport, after every other plugin had its say
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        handoffs.onTeleport(event.getPlayer(), event.getFrom(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        handoffs.forget(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        handoffs.onRespawn(event.getPlayer(), event.getRespawnLocation().getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        handoffs.onQuit(event.getPlayer().getUniqueId());
    }
}
