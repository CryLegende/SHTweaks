package org.Cry_Legende.sHTweaks;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Locale;

/** %shtweaks_&lt;module&gt;_&lt;clé&gt;% : valeur donnée par un module. Classe chargée seulement si PlaceholderAPI est là. */
final class TweaksExpansion extends PlaceholderExpansion {

    private final SHTweaks plugin;

    private TweaksExpansion(SHTweaks plugin) {
        this.plugin = plugin;
    }

    /** Enregistre les placeholders et rend de quoi les retirer. */
    static Runnable register(SHTweaks plugin) {
        TweaksExpansion expansion = new TweaksExpansion(plugin);
        expansion.register();
        return () -> {
            if (expansion.isRegistered()) {
                expansion.unregister();
            }
        };
    }

    @Override
    public String getIdentifier() {
        return "shtweaks";
    }

    @Override
    public String getAuthor() {
        return "Cry_Legende";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer offline, String params) {
        Player player = offline == null ? null : offline.getPlayer();
        if (player == null) {
            return "";
        }
        int cut = params.indexOf('_');
        return cut <= 0 ? null : plugin.placeholder(player, params.substring(0, cut).toLowerCase(Locale.ROOT),
                params.substring(cut + 1).toLowerCase(Locale.ROOT));
    }
}
