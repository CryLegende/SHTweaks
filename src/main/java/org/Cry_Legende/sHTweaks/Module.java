package org.Cry_Legende.sHTweaks;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.permissions.Permissible;

import java.util.List;

/**
 * Un réglage de gameplay : sa section de config.yml (modules.&lt;id&gt;) est lue à chaque activation,
 * ses écouteurs sont retirés quand il est coupé ou rechargé.
 */
public abstract class Module implements Listener {

    protected SHTweaks plugin;
    private String id;

    /** Lit la configuration du module ; appelé avant l'enregistrement des écouteurs. */
    protected abstract void load(ConfigurationSection config);

    /** Appelé quand le module est coupé (rechargement, arrêt du serveur). */
    protected void unload() {
    }

    /** Vrai si le module a une commande /shtweaks &lt;module&gt; (permission shtweaks.admin.&lt;module&gt;). */
    protected boolean hasCommand() {
        return false;
    }

    /** Lance /shtweaks &lt;module&gt; &lt;args&gt; ; la permission est déjà vérifiée. */
    protected void command(CommandSender sender, String[] args) {
    }

    /** Propositions pour le dernier argument de /shtweaks &lt;module&gt; &lt;args&gt;. */
    protected List<String> complete(CommandSender sender, String[] args) {
        return List.of();
    }

    /** Valeur de %shtweaks_&lt;module&gt;_&lt;clé&gt;% pour un joueur connecté, null si la clé n'existe pas. */
    protected String placeholder(Player player, String key) {
        return null;
    }

    /** Permission du module : shtweaks.&lt;module&gt;.&lt;nom&gt;. */
    protected final boolean has(Permissible who, String permission) {
        return who.hasPermission("shtweaks." + id + "." + permission);
    }

    /** Message du module : clé &lt;module&gt;.&lt;nom&gt; de messages.yml. */
    protected final void send(CommandSender to, String key, String... replacements) {
        plugin.messages().send(to, id + "." + key, replacements);
    }

    /** Message du module mis en forme (clé &lt;module&gt;.&lt;nom&gt;), vide s'il n'y a rien à envoyer : à garder en cache. */
    protected final Component message(String key, String... replacements) {
        return plugin.messages().component(id + "." + key, replacements);
    }

    /** Texte brut du message (clé &lt;module&gt;.&lt;nom&gt;), codes couleur gardés, à glisser dans un autre ; "" s'il est vide. */
    protected final String text(String key, String... replacements) {
        String text = plugin.messages().text(id + "." + key, replacements);
        return text == null ? "" : text;
    }

    /** Vrai quand le module démarre à cause de /shtweaks reload, sur un serveur qui tourne. */
    protected final boolean reloading() {
        return plugin.isReloading();
    }

    /** Clé de configuration complète, pour les avertissements. */
    protected final String path(String key) {
        return "modules." + id + "." + key;
    }

    final void enable(SHTweaks plugin, String id, ConfigurationSection config) {
        this.plugin = plugin;
        this.id = id;
        load(config);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    final void disable() {
        HandlerList.unregisterAll(this);
        unload();
    }
}
