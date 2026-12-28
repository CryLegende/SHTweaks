package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.loadingscreen.LoadingScreen;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Pas d'écran de chargement quand un joueur change de monde (/spawn, /is go, touche F...) : le client reste dans la
 * même scène et arrive directement à destination. Le travail est dans le paquet {@code loadingscreen} ; ici, la
 * section du fichier et le décompte de {@code /shtweaks essentials loadingscreen}.
 */
final class EssentialsLoadingScreen extends EssentialsFeature {

    private LoadingScreen screen;

    @Override
    protected void load(ConfigurationSection config) {
        screen = new LoadingScreen(plugin, config, "modules/essentials.yml › " + name());
    }

    @Override
    protected void unload() {
        LoadingScreen old = screen;
        screen = null;
        if (old != null) {
            old.stop();
        }
    }

    /** /shtweaks essentials loadingscreen : les compteurs depuis le démarrage. */
    void status(CommandSender sender) {
        LoadingScreen s = screen;
        if (s == null || !s.available()) {
            send(sender, "status-unavailable");
        } else {
            send(sender, "status-header");
            send(sender, "status-line", "handled", String.valueOf(s.handled()), "confirmed", String.valueOf(s.confirmed()),
                    "timeouts", String.valueOf(s.timeouts()), "aborted", String.valueOf(s.aborted()));
            send(sender, "status-entities", "removed", String.valueOf(s.entitiesRemoved()));
            send(sender, "status-active", "active", String.valueOf(s.active()));
            s.kept().forEach((route, times) -> send(sender, "status-kept", "route", route, "times", String.valueOf(times)));
        }
    }
}
