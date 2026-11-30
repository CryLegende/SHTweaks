package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerKickEvent;

/**
 * Le jeu n'expulse plus un joueur pour « disconnect.spam » : commandes ou messages tapés trop vite, complétions
 * (Tab) ou clics du livre de recettes en rafale. Le serveur ignore toujours les complétions et les recettes en trop ;
 * seul le renvoi du joueur est annulé.
 */
public final class SpamKickModule extends Module {

    @Override
    protected void load(ConfigurationSection config) {
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onKick(PlayerKickEvent event) {
        if (event.getCause() == PlayerKickEvent.Cause.SPAM) {
            event.setCancelled(true);
        }
    }
}
