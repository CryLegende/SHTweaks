package org.Cry_Legende.sHTweaks;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.permissions.Permissible;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Un réglage de gameplay, avec son fichier modules/&lt;id&gt;.yml. Le plugin crée un module neuf à chaque démarrage
 * (serveur, /shtweaks reload) : {@link #load} lit le fichier, puis ses écouteurs sont enregistrés. À l'arrêt, ses
 * écouteurs, ses tâches répétées et sa commande lui sont retirés avant {@link #unload}.
 */
public abstract class Module implements Listener {

    protected SHTweaks plugin;
    private String id;
    // Pris par le module et rendus à son arrêt (fil du serveur : démarrage, arrêt et rechargement y passent tous)
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final List<ScheduledTask> scheduledTasks = new ArrayList<>();
    private final List<PluginCommand> commands = new ArrayList<>();
    private boolean restarting;

    /** Lit le fichier du module ; appelé avant l'enregistrement des écouteurs. */
    protected abstract void load(ConfigurationSection config);

    /** Appelé quand le module s'arrête (rechargement, arrêt du serveur), écouteurs et tâches déjà retirés. */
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

    /**
     * Sous-commandes de /shtweaks que le module tient (permission shtweaks.admin.&lt;sous-commande&gt;) : la sienne
     * quand il a une commande, plus celles que ses fonctions ajoutent.
     */
    protected List<String> subcommands() {
        return hasCommand() ? List.of(id) : List.of();
    }

    /** Lance la sous-commande « sub » de {@link #subcommands} ; la permission est déjà vérifiée. */
    protected void command(String sub, CommandSender sender, String[] args) {
        command(sender, args);
    }

    /**
     * Vrai si la sous-commande « sub » suivie de ces arguments est ouverte à tous les joueurs, sans permission
     * d'administration : le module vérifie lui-même qui peut quoi. Elle n'est proposée à personne avec Tab.
     */
    protected boolean open(String sub, String[] args) {
        return false;
    }

    /** Propositions pour le dernier argument de la sous-commande « sub ». */
    protected List<String> complete(String sub, CommandSender sender, String[] args) {
        return complete(sender, args);
    }

    /** Valeur de %shtweaks_&lt;module&gt;_&lt;clé&gt;% pour un joueur connecté, null si la clé n'existe pas. */
    protected String placeholder(Player player, String key) {
        return null;
    }

    /** Nom du module : celui de son fichier, de sa section de messages.yml et de ses permissions. */
    protected final String id() {
        return id;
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

    /** Minutes depuis cet instant ({@link System#nanoTime}), pour un message de mesures. */
    protected static String minutesSince(long startedNanos) {
        return String.valueOf((System.nanoTime() - startedNanos) / 60_000_000_000L);
    }

    /** Durée moyenne en microsecondes, pour un message de mesures ; 0 quand rien n'a été mesuré. */
    protected static String micros(long nanos, long count, int decimals) {
        return String.format(Locale.ROOT, "%." + decimals + "f", count == 0 ? 0.0 : nanos / 1000.0 / count);
    }

    /** Vrai quand le module démarre à cause de /shtweaks reload, sur un serveur qui tourne. */
    protected final boolean reloading() {
        return plugin.isReloading();
    }

    /** Pendant {@link #unload} : vrai si le module est relancé aussitôt par /shtweaks reload, faux s'il s'arrête pour de bon. */
    protected final boolean restarting() {
        return restarting;
    }

    /** Fichier et option, pour les avertissements : « modules/void.yml › worlds.spawn ». */
    protected final String path(String key) {
        return ModuleFiles.fileName(id) + " › " + key;
    }

    /** Avertissement de la console sur une option du fichier du module. */
    protected final void warn(String key, String problem) {
        plugin.getLogger().warning(path(key) + " : " + problem);
    }

    /** Tâche répétée sur le fil du serveur, arrêtée avec le module. */
    protected final BukkitTask repeat(Runnable action, long delayTicks, long periodTicks) {
        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, action, delayTicks, periodTicks);
        tasks.add(task);
        return task;
    }

    /** Tâche répétée sur le fil global des régions, arrêtée avec le module. */
    protected final ScheduledTask repeatGlobal(Consumer<ScheduledTask> action, long delayTicks, long periodTicks) {
        ScheduledTask task = plugin.getServer().getGlobalRegionScheduler()
                .runAtFixedRate(plugin, action, delayTicks, periodTicks);
        scheduledTasks.add(task);
        return task;
    }

    /** Tâche répétée hors des fils de jeu, arrêtée avec le module. */
    protected final ScheduledTask repeatAsync(Consumer<ScheduledTask> action, long delay, long period, TimeUnit unit) {
        ScheduledTask task = plugin.getServer().getAsyncScheduler().runAtFixedRate(plugin, action, delay, period, unit);
        scheduledTasks.add(task);
        return task;
    }

    /**
     * La commande « name » de plugin.yml passe à ce module tant qu'il tourne. Module coupé, elle répond comme une
     * commande inconnue.
     */
    protected final void bindCommand(String name, CommandExecutor executor) {
        PluginCommand command = plugin.getCommand(name);
        if (command == null) {
            return;
        }
        command.setExecutor(executor);
        if (executor instanceof TabCompleter completer) {
            command.setTabCompleter(completer);
        }
        commands.add(command);
    }

    final void start(SHTweaks plugin, String id, ConfigurationSection config) {
        this.plugin = plugin;
        this.id = id;
        try {
            load(config);
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
        } catch (RuntimeException | LinkageError e) {
            // Rien de ce qu'il a pris ne doit lui survivre : tâches et commande sont rendues
            try {
                stop(false);
            } catch (RuntimeException ignored) {
                // unload sur un module à moitié lu : l'erreur d'origine compte seule
            }
            throw e;
        }
    }

    final void stop(boolean restarting) {
        this.restarting = restarting;
        HandlerList.unregisterAll(this);
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        scheduledTasks.forEach(ScheduledTask::cancel);
        scheduledTasks.clear();
        for (PluginCommand command : commands) {
            command.setExecutor(null);
            command.setTabCompleter(null);
        }
        commands.clear();
        unload();
    }
}
