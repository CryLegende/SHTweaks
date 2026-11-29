package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Record personnel de KoTH (modules.kothrecord) : à la fin d'un KoTH AxKoth en mode score, chaque participant connecté
 * qui a marqué lit une ligne sous les annonces d'AxKoth (record battu, record à battre, premier record). Un seul record
 * par joueur, tous KoTH confondus, gardé dans ses données.
 *
 * <p>AxKoth lance AxKothCapturedEvent quand le 1er du KoTH est connecté, avant d'annoncer le vainqueur ; il donne ses
 * récompenses et remet les scores à zéro au tick suivant. Les scores sont donc lus dans l'évènement, et la ligne part
 * delay-ticks plus tard, sur le thread principal, après ces annonces. Un KoTH arrêté sans vainqueur (aucun point, 1er
 * déconnecté) ne lance que AxKothStopEvent, avec des scores déjà effacés : rien n'est dit.</p>
 *
 * <p>L'API d'AxKoth est lue par réflexion : SHTweaks se construit sans son jar, et le module reste coupé si une
 * version d'AxKoth n'a plus ces classes.</p>
 */
public final class KothRecordModule extends Module {

    private static final String CAPTURED_EVENT = "com.artillexstudios.axkoth.api.events.AxKothCapturedEvent";
    private static final String SCORE_KOTH = "com.artillexstudios.axkoth.koth.types.ScoreKoth";

    private NamespacedKey recordKey;
    private long delayTicks;
    private boolean log;
    private Method getKoth;
    private Method getName;
    private Class<?> scoreKoth;
    private Method getScoreOfPlayer;

    @Override
    protected void load(ConfigurationSection config) {
        recordKey = new NamespacedKey(plugin, "kothrecord");
        delayTicks = Math.max(1, config.getInt("delay-ticks", 2));
        log = config.getBoolean("log", false);
        Plugin axKoth = plugin.getServer().getPluginManager().getPlugin("AxKoth");
        if (axKoth == null) {
            throw new IllegalStateException("AxKoth absent");
        }
        ClassLoader loader = axKoth.getClass().getClassLoader();
        Class<? extends Event> captured;
        try {
            captured = Class.forName(CAPTURED_EVENT, true, loader).asSubclass(Event.class);
            getKoth = captured.getMethod("getKoth");
            getName = getKoth.getReturnType().getMethod("getName");
            scoreKoth = Class.forName(SCORE_KOTH, true, loader);
            getScoreOfPlayer = scoreKoth.getMethod("getScoreOfPlayer", Player.class);
        } catch (ReflectiveOperationException | ClassCastException e) {
            throw new IllegalStateException("API d'AxKoth introuvable : " + e);
        }
        plugin.getServer().getPluginManager().registerEvent(captured, this, EventPriority.MONITOR,
                (listener, event) -> onCaptured(event), plugin);
    }

    /** Fin d'un KoTH gagné : scores des joueurs connectés lus tout de suite, avant la remise à zéro d'AxKoth. */
    private void onCaptured(Event event) {
        Map<UUID, Integer> scores = new LinkedHashMap<>();
        String kothName;
        try {
            Object koth = getKoth.invoke(event);
            if (!scoreKoth.isInstance(koth)) {
                return;
            }
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                if (getScoreOfPlayer.invoke(koth, player) instanceof Integer score && score > 0) {
                    scores.put(player.getUniqueId(), score);
                }
            }
            kothName = String.valueOf(getName.invoke(koth));
        } catch (IllegalAccessException | InvocationTargetException e) {
            plugin.getLogger().warning("kothrecord : scores du KoTH illisibles : " + e);
            return;
        }
        if (!scores.isEmpty()) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> announce(kothName, scores), delayTicks);
        }
    }

    /** Thread principal : record de chaque participant encore connecté, et sa ligne. */
    private void announce(String kothName, Map<UUID, Integer> scores) {
        for (Map.Entry<UUID, Integer> entry : scores.entrySet()) {
            Player player = plugin.getServer().getPlayer(entry.getKey());
            if (player == null) {
                continue;
            }
            int score = entry.getValue();
            PersistentDataContainer data = player.getPersistentDataContainer();
            Integer previous = data.get(recordKey, PersistentDataType.INTEGER);
            KothRecordRules.Result result = KothRecordRules.decide(previous, score);
            if (result.kind() != KothRecordRules.Kind.KEPT) {
                data.set(recordKey, PersistentDataType.INTEGER, result.record());
            }
            switch (result.kind()) {
                case FIRST -> send(player, "first", "points", points(score));
                case BEATEN -> send(player, "beaten", "points", points(score), "previous", String.valueOf(previous));
                case KEPT -> send(player, "kept", "record", points(previous));
            }
            if (log) {
                plugin.getLogger().info("kothrecord : " + player.getName() + " " + score + " points dans " + kothName
                        + ", " + result.kind().name().toLowerCase(Locale.ROOT) + ", record " + previous + " -> " + result.record());
            }
        }
    }

    /** « 1 point », « 17 points » (kothrecord.points-one / points-many). */
    private String points(int n) {
        return n == 1 ? text("points-one", "n", "1") : text("points-many", "n", String.valueOf(n));
    }
}
