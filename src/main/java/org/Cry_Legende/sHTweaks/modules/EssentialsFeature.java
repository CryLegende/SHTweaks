package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHTweaks.SHTweaks;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.Listener;
import org.bukkit.permissions.Permissible;

import java.util.List;

/**
 * Une fonction du module essentials : une petite règle de jeu avec sa section dans modules/essentials.yml (son nom en
 * est la clé), son « enabled » et, quand elle parle ou demande une permission, ses textes {@code <nom>.<clé>} dans
 * messages.yml et ses permissions {@code shtweaks.<nom>.<permission>}.
 * <p>
 * Le module en crée une neuve à chaque démarrage (serveur, {@code /shtweaks reload}) : {@link #load} lit sa section,
 * puis ses écouteurs sont enregistrés. À l'arrêt ses écouteurs et ses tâches lui sont retirés avant {@link #unload}.
 * Une fonction coupée dans son fichier n'est même pas créée : aucun écouteur, aucune classe chargée.
 */
abstract class EssentialsFeature implements Listener {

    protected SHTweaks plugin;
    private EssentialsModule owner;
    private String name;

    /** Lit la section de la fonction ; appelé avant l'enregistrement des écouteurs. */
    protected abstract void load(ConfigurationSection config);

    /** Appelé à l'arrêt (rechargement, arrêt du serveur), écouteurs et tâches déjà retirés. */
    protected void unload() {
    }

    /** Section de messages.yml des textes de la fonction : son nom, sauf quand ses textes y sont déjà ailleurs. */
    protected String messageSection() {
        return name;
    }

    /** Sous-commandes de /shtweaks que la fonction ajoute (permission shtweaks.admin.&lt;nom&gt;), en plus de celles d'essentials. */
    protected List<String> subcommands() {
        return List.of();
    }

    /** Lance la sous-commande « sub » de {@link #subcommands} ; la permission est déjà vérifiée. */
    protected void command(String sub, CommandSender sender, String[] args) {
    }

    /** Propositions pour le dernier argument de la sous-commande « sub ». */
    protected List<String> complete(String sub, CommandSender sender, String[] args) {
        return List.of();
    }

    /** Nom de la fonction : sa clé dans modules/essentials.yml. */
    protected final String name() {
        return name;
    }

    /** Permission de la fonction : shtweaks.&lt;nom&gt;.&lt;permission&gt;. */
    protected final boolean has(Permissible who, String permission) {
        return who.hasPermission("shtweaks." + name + "." + permission);
    }

    /** Message de la fonction : clé &lt;section&gt;.&lt;nom&gt; de messages.yml. */
    protected final void send(CommandSender to, String key, String... replacements) {
        plugin.messages().send(to, messageSection() + "." + key, replacements);
    }

    /** Message mis en forme, vide s'il n'y a rien à envoyer : à garder en cache. */
    protected final Component message(String key, String... replacements) {
        return plugin.messages().component(messageSection() + "." + key, replacements);
    }

    /** Texte brut du message, codes couleur gardés ; "" s'il est vide. */
    protected final String text(String key, String... replacements) {
        String text = plugin.messages().text(messageSection() + "." + key, replacements);
        return text == null ? "" : text;
    }

    /** Vrai quand la fonction démarre à cause de /shtweaks reload, sur un serveur qui tourne. */
    protected final boolean reloading() {
        return plugin.isReloading();
    }

    /** Fichier et option, pour les avertissements : « modules/essentials.yml › eggs.worlds ». */
    protected final String path(String key) {
        return "modules/essentials.yml › " + name + "." + key;
    }

    /** Avertissement de la console sur une option de la section de la fonction. */
    protected final void warn(String key, String problem) {
        plugin.getLogger().warning(path(key) + " : " + problem);
    }

    /** Tâche de région ou globale prise par la fonction, arrêtée avec elle. */
    protected final <T extends ScheduledTask> T track(T task) {
        owner.track(task);
        return task;
    }

    final void start(EssentialsModule owner, String name, ConfigurationSection config) {
        this.owner = owner;
        this.plugin = owner.plugin();
        this.name = name;
        load(config);
    }

    final void stop() {
        unload();
    }
}
