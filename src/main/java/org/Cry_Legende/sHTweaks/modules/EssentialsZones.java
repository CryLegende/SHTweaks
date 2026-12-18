package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.NomsJeu;
import org.Cry_Legende.sHTweaks.SHTweaks;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Logger;

/**
 * Fonction « zones » du module essentials : des réglages par région WorldGuard (monde + nom de région, ou
 * {@code __global__} pour tout le monde), appliqués au joueur tant qu'il y est : vitesse de marche, effets, commandes à
 * l'entrée, objets et expérience gardés à la mort.
 * <p>
 * Aucun écouteur de mouvement ici : l'entrée et la sortie sont signalées par le gestionnaire de session de WorldGuard
 * ({@link EssentialsWorldGuard}), qui connaît déjà les régions où se trouve le joueur et ne rappelle que lorsqu'il
 * change de région. Un joueur qui ne franchit aucune limite ne coûte rien.
 * <p>
 * Ce qui est donné au joueur se reprend toujours : l'état de chacun est tenu ici (un objet par joueur, verrouillé le
 * temps d'une mise à jour, car les évènements d'un même joueur peuvent venir de fils de région différents d'un moment
 * à l'autre), et laisse deux traces sur le joueur pour survivre à un arrêt brutal : la vitesse d'origine est écrite dans
 * ses données (clé {@code essentials_walk_base}) et un effet donné par une zone est infini et « ambiant », ce qu'aucun
 * effet venu d'ailleurs n'est en pratique. Un effet que le joueur avait déjà d'une autre source n'est pas touché : s'il
 * est infini et au moins aussi fort, il reste tel quel ; sinon il est remplacé le temps de la zone puis rendu avec le
 * temps qui lui restait.
 */
final class EssentialsZones {

    /** Région qui couvre tout un monde. */
    static final String GLOBAL = "__global__";

    /** Retrouve les régions WorldGuard d'une position, la plus prioritaire d'abord (sans WorldGuard : aucune). */
    interface RegionLookup {
        List<String> regionsAt(Location location);
    }

    /**
     * Ce que règle une zone.
     *
     * @param walkSpeed vitesse de marche, NaN si la zone n'y touche pas
     * @param effects   effets donnés : nom du jeu (sans espace de noms) vers niveau (1 = niveau I)
     */
    record Zone(String world, String region, float walkSpeed, Map<String, Integer> effects,
                List<String> playerCommands, List<String> consoleCommands, boolean keepInventory, boolean keepExp) {

        String key() {
            return world + "/" + region;
        }
    }

    /** Réglages utiles pour un joueur, fusionnés depuis les zones où il est (la plus prioritaire gagne). */
    record Wanted(Map<String, Integer> effects, float walk) {
        static final Wanted NONE = new Wanted(Map.of(), Float.NaN);
    }

    /** Effet pris à un joueur le temps d'une zone : son niveau, et ce qu'il avait avant (null : rien). */
    private record Saved(int level, PotionEffect previous, long takenMillis) {
    }

    private static final class PlayerState {
        final Set<String> inside = new HashSet<>();
        final Map<String, Saved> effects = new HashMap<>();
        float walk = Float.NaN;

        boolean empty() {
            return inside.isEmpty() && effects.isEmpty() && Float.isNaN(walk);
        }
    }

    // Partagé entre les instances du module : un rechargement reprend ce qui est déjà donné aux joueurs
    private static final Map<UUID, PlayerState> STATES = new ConcurrentHashMap<>();
    private static volatile EssentialsZones current;

    private static final float SPEED_EPSILON = 1e-4F;

    private final SHTweaks plugin;
    private final Map<String, Map<String, Zone>> zones;
    private final boolean icon;
    private final boolean particles;
    private final RegionLookup lookup;
    private final NamespacedKey walkBase;
    private final boolean anyKeep;

    // Mesures du module
    final LongAdder crossings = new LongAdder();
    final LongAdder concerned = new LongAdder();
    final LongAdder crossNanos = new LongAdder();
    final LongAdder updates = new LongAdder();
    final LongAdder updateNanos = new LongAdder();
    final LongAdder entries = new LongAdder();

    EssentialsZones(SHTweaks plugin, Map<String, Map<String, Zone>> zones, boolean icon, boolean particles,
                    RegionLookup lookup) {
        this.plugin = plugin;
        this.zones = zones;
        this.icon = icon;
        this.particles = particles;
        this.lookup = lookup;
        this.walkBase = new NamespacedKey(plugin, "essentials_walk_base");
        this.anyKeep = zones.values().stream().flatMap(m -> m.values().stream())
                .anyMatch(z -> z.keepInventory() || z.keepExp());
    }

    static EssentialsZones current() {
        return current;
    }

    // ------------------------------------------------------------------------------------------------ lecture

    /**
     * Lit la section zones.areas : monde, puis région, puis ses options. Ce qui est illisible est ignoré avec un
     * avertissement de la console.
     */
    static Map<String, Map<String, Zone>> parse(ConfigurationSection areas, Logger log, String file) {
        Map<String, Map<String, Zone>> result = new HashMap<>();
        if (areas == null) {
            return result;
        }
        for (String world : areas.getKeys(false)) {
            ConfigurationSection regions = areas.getConfigurationSection(world);
            if (regions == null) {
                log.warning(file + " › zones.areas." + world + " : un monde contient des régions (nom de région, puis options), ignoré.");
                continue;
            }
            Map<String, Zone> inWorld = new HashMap<>();
            for (String region : regions.getKeys(false)) {
                String where = file + " › zones.areas." + world + "." + region;
                ConfigurationSection section = regions.getConfigurationSection(region);
                if (section == null) {
                    log.warning(where + " : une région contient ses options (walk-speed, effects...), ignorée.");
                    continue;
                }
                Zone zone = zone(world, region.toLowerCase(Locale.ROOT), section, log, where);
                if (zone != null) {
                    inWorld.put(zone.region(), zone);
                }
            }
            if (!inWorld.isEmpty()) {
                result.put(world, inWorld);
            }
        }
        return result;
    }

    private static final Set<String> OPTIONS = Set.of("walk-speed", "effects", "command-on-entry",
            "console-command-on-entry", "keep-inventory", "keep-exp");

    private static Zone zone(String world, String region, ConfigurationSection s, Logger log, String where) {
        for (String key : s.getKeys(false)) {
            if (!OPTIONS.contains(key)) {
                log.warning(where + "." + key + " : option inconnue, ignorée (options : " + String.join(", ", OPTIONS) + ").");
            }
        }
        float walk = Float.NaN;
        if (s.contains("walk-speed")) {
            double speed = s.getDouble("walk-speed", Double.NaN);
            if (Double.isNaN(speed)) {
                log.warning(where + ".walk-speed : un nombre est attendu (0.2 = vitesse normale), ignoré.");
            } else if (speed < -1 || speed > 1) {
                walk = (float) Math.clamp(speed, -1, 1);
                log.warning(where + ".walk-speed : " + speed + " est hors de -1 à 1, ramené à " + walk + ".");
            } else {
                walk = (float) speed;
            }
        }
        Map<String, Integer> effects = new LinkedHashMap<>();
        ConfigurationSection given = s.getConfigurationSection("effects");
        if (given != null) {
            for (String name : given.getKeys(false)) {
                PotionEffectType type = NomsJeu.effet(name, log, where + ".effects");
                int level = given.getInt(name, 1);
                if (type == null) {
                    continue;
                }
                if (level < 1 || level > 255) {
                    log.warning(where + ".effects." + name + " : niveau " + level + " hors de 1 à 255, ignoré (1 = niveau I).");
                    continue;
                }
                effects.put(type.getKey().getKey(), level);
            }
        } else if (s.contains("effects")) {
            log.warning(where + ".effects : une liste « effet: niveau » est attendue, ignorée.");
        }
        return new Zone(world, region, walk, Map.copyOf(effects), commands(s, "command-on-entry"),
                commands(s, "console-command-on-entry"), s.getBoolean("keep-inventory"), s.getBoolean("keep-exp"));
    }

    private static List<String> commands(ConfigurationSection s, String key) {
        List<String> list = new ArrayList<>();
        if (s.isString(key)) {
            list.add(s.getString(key));
        } else {
            list.addAll(s.getStringList(key));
        }
        list.removeIf(c -> c == null || c.isBlank());
        return List.copyOf(list);
    }

    int zoneCount() {
        return zones.values().stream().mapToInt(Map::size).sum();
    }

    int playersAffected() {
        return STATES.size();
    }

    // ------------------------------------------------------------------------------------------------ cycle de vie

    /** Prend la place d'une instance précédente et remet à jour les joueurs déjà connectés. */
    void start() {
        current = this;
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> refresh(player, false, true), null);
        }
    }

    /** Rend aux joueurs connectés ce que les zones leur avaient donné (rechargement ou module coupé). */
    void stop() {
        if (current == this) {
            current = null;
        }
        if (Bukkit.isStopping() || !plugin.isEnabled()) {
            // Arrêt du serveur ou du plugin (rechargement à chaud) : aucune tâche ne peut plus être lancée. Les joueurs
            // gardent leurs traces (vitesse d'origine, effets ambiants), reconnues à la connexion ou au prochain start()
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> release(player), null);
        }
    }

    Map<String, Zone> world(String world) {
        return zones.get(world);
    }

    // ------------------------------------------------------------------------------------------------ évènements

    /** Le joueur vient d'entrer ou de sortir d'une région réglée : ses régions sont connues, la plus prioritaire d'abord. */
    void update(Player player, List<String> regions, boolean fire) {
        long start = System.nanoTime();
        evaluate(player, regions, fire, false);
        updates.increment();
        updateNanos.add(System.nanoTime() - start);
    }

    /** Relit les régions de la position du joueur (connexion, changement de monde, téléportation, réapparition...). */
    void refresh(Player player, boolean fire, boolean sweep) {
        List<String> regions = lookup == null ? List.of() : lookup.regionsAt(player.getLocation());
        evaluate(player, regions, fire, sweep);
    }

    /** Un joueur qui se téléporte ou réapparaît : la position n'est sûre qu'au tick suivant. */
    void refreshLater(Player player, boolean fire) {
        player.getScheduler().runDelayed(plugin, task -> refresh(player, fire, false), null, 1L);
    }

    /** Le joueur est mort : ses effets sont partis avec lui, sa vitesse reste. */
    void died(Player player) {
        PlayerState state = STATES.get(player.getUniqueId());
        if (state != null) {
            synchronized (state) {
                state.effects.clear();
            }
        }
    }

    /** Le joueur part : tout ce qui lui a été donné est repris avant l'enregistrement de ses données. */
    void release(Player player) {
        PlayerState state = STATES.remove(player.getUniqueId());
        if (state == null) {
            // Rien en mémoire : un arrêt brutal a pu laisser la vitesse d'origine dans ses données
            state = new PlayerState();
        }
        synchronized (state) {
            state.inside.clear();
            apply(player, state, Wanted.NONE);
        }
    }

    /** Objets et expérience gardés à la mort dans les régions qui le demandent. */
    void death(PlayerDeathEvent event) {
        if (!anyKeep) {
            return;
        }
        Player player = event.getEntity();
        Map<String, Zone> inWorld = zones.get(player.getWorld().getName());
        if (inWorld == null) {
            return;
        }
        boolean inventory = false;
        boolean exp = false;
        Zone global = inWorld.get(GLOBAL);
        if (global != null) {
            inventory = global.keepInventory();
            exp = global.keepExp();
        }
        if (lookup != null) {
            for (String id : lookup.regionsAt(player.getLocation())) {
                Zone zone = inWorld.get(id);
                if (zone != null) {
                    inventory |= zone.keepInventory();
                    exp |= zone.keepExp();
                }
            }
        }
        if (inventory) {
            event.setKeepInventory(true);
            event.getDrops().clear();
        }
        if (exp) {
            event.setKeepLevel(true);
            event.setDroppedExp(0);
        }
    }

    // ------------------------------------------------------------------------------------------------ état voulu

    private void evaluate(Player player, List<String> regions, boolean fire, boolean sweep) {
        Map<String, Zone> inWorld = zones.get(player.getWorld().getName());
        List<Zone> active = List.of();
        if (inWorld != null) {
            active = new ArrayList<>(3);
            for (String id : regions) {
                Zone zone = inWorld.get(id);
                if (zone != null) {
                    active.add(zone);
                }
            }
            Zone global = inWorld.get(GLOBAL);
            if (global != null) {
                active.add(global);
            }
        }
        UUID id = player.getUniqueId();
        PlayerState state = STATES.get(id);
        if (state == null) {
            if (active.isEmpty() && !sweep) {
                return;
            }
            state = STATES.computeIfAbsent(id, k -> new PlayerState());
        }
        List<Zone> entered = new ArrayList<>(2);
        synchronized (state) {
            Set<String> now = new HashSet<>();
            for (Zone zone : active) {
                now.add(zone.key());
                if (!state.inside.contains(zone.key())) {
                    entered.add(zone);
                }
            }
            state.inside.clear();
            state.inside.addAll(now);
            Wanted wanted = merge(active);
            if (sweep) {
                adoptOrClean(player, state, wanted);
            }
            apply(player, state, wanted);
            if (state.empty()) {
                STATES.remove(id, state);
            }
        }
        if (fire) {
            for (Zone zone : entered) {
                run(player, zone);
            }
        }
    }

    /** Fusionne les zones du joueur, la plus prioritaire d'abord : pour chaque réglage, la première qui le donne gagne. */
    static Wanted merge(List<Zone> byPriority) {
        Map<String, Integer> effects = new LinkedHashMap<>();
        float walk = Float.NaN;
        for (Zone zone : byPriority) {
            zone.effects().forEach(effects::putIfAbsent);
            if (Float.isNaN(walk)) {
                walk = zone.walkSpeed();
            }
        }
        return effects.isEmpty() && Float.isNaN(walk) ? Wanted.NONE : new Wanted(effects, walk);
    }

    private void apply(Player player, PlayerState state, Wanted wanted) {
        syncEffects(player, state, wanted.effects());
        syncWalk(player, state, wanted.walk());
    }

    // ------------------------------------------------------------------------------------------------ effets

    private static boolean ours(PotionEffect effect) {
        return effect.isInfinite() && effect.isAmbient();
    }

    private static PotionEffectType type(String key) {
        return NomsJeu.effet(key, null, null);
    }

    private void syncEffects(Player player, PlayerState state, Map<String, Integer> wanted) {
        for (Iterator<Map.Entry<String, Saved>> it = state.effects.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Saved> entry = it.next();
            Integer level = wanted.get(entry.getKey());
            if (level == null || level != entry.getValue().level()) {
                giveBack(player, entry.getKey(), entry.getValue());
                it.remove();
            }
        }
        for (Map.Entry<String, Integer> entry : wanted.entrySet()) {
            if (!state.effects.containsKey(entry.getKey())) {
                take(player, state, entry.getKey(), entry.getValue());
            }
        }
    }

    private void take(Player player, PlayerState state, String key, int level) {
        PotionEffectType type = type(key);
        if (type == null) {
            return;
        }
        int amplifier = level - 1;
        PotionEffect current = player.getPotionEffect(type);
        PotionEffect previous = null;
        if (current != null && !ours(current)) {
            if (current.isInfinite() && current.getAmplifier() >= amplifier) {
                // Déjà là, d'une autre source, et au moins aussi fort : il reste tel quel et la zone n'y touche pas
                return;
            }
            previous = current;
        }
        player.addPotionEffect(new PotionEffect(type, PotionEffect.INFINITE_DURATION, amplifier, true, particles, icon));
        state.effects.put(key, new Saved(level, previous, System.currentTimeMillis()));
    }

    private void giveBack(Player player, String key, Saved saved) {
        PotionEffectType type = type(key);
        if (type == null) {
            return;
        }
        PotionEffect current = player.getPotionEffect(type);
        if (current == null) {
            return;
        }
        player.removePotionEffect(type);
        if (!ours(current)) {
            // Un effet plus fort venu d'ailleurs masquait celui de la zone : il est remis tel qu'il est, sans celui-ci
            player.addPotionEffect(current);
            return;
        }
        PotionEffect previous = saved.previous();
        if (previous == null) {
            return;
        }
        if (previous.isInfinite()) {
            player.addPotionEffect(previous);
            return;
        }
        long elapsedTicks = (System.currentTimeMillis() - saved.takenMillis()) / 50L;
        int remaining = (int) Math.min(Integer.MAX_VALUE, previous.getDuration() - elapsedTicks);
        if (remaining > 0) {
            player.addPotionEffect(new PotionEffect(previous.getType(), remaining, previous.getAmplifier(),
                    previous.isAmbient(), previous.hasParticles(), previous.hasIcon()));
        }
    }

    /**
     * À la connexion ou au rechargement : un effet de zone resté sur le joueur (arrêt brutal, plugin rechargé) est repris
     * s'il est toujours voulu, retiré sinon.
     */
    private void adoptOrClean(Player player, PlayerState state, Wanted wanted) {
        for (PotionEffect effect : player.getActivePotionEffects()) {
            if (!ours(effect)) {
                continue;
            }
            String key = effect.getType().getKey().getKey();
            Integer level = wanted.effects().get(key);
            if (state.effects.containsKey(key)) {
                continue;
            }
            if (level != null && level == effect.getAmplifier() + 1) {
                state.effects.put(key, new Saved(level, null, System.currentTimeMillis()));
            } else {
                player.removePotionEffect(effect.getType());
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ vitesse

    private void syncWalk(Player player, PlayerState state, float wanted) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        Float base = data.get(walkBase, PersistentDataType.FLOAT);
        if (!Float.isNaN(wanted)) {
            if (base == null) {
                data.set(walkBase, PersistentDataType.FLOAT, player.getWalkSpeed());
            }
            if (Math.abs(player.getWalkSpeed() - wanted) > SPEED_EPSILON) {
                player.setWalkSpeed(wanted);
            }
            state.walk = wanted;
        } else if (base != null) {
            // Rendue seulement si personne d'autre n'y a touché depuis (la vitesse est encore celle de la zone)
            if (Float.isNaN(state.walk) || Math.abs(player.getWalkSpeed() - state.walk) <= SPEED_EPSILON) {
                player.setWalkSpeed(base);
            }
            data.remove(walkBase);
            state.walk = Float.NaN;
        } else {
            state.walk = Float.NaN;
        }
    }

    // ------------------------------------------------------------------------------------------------ commandes

    private void run(Player player, Zone zone) {
        if (zone.playerCommands().isEmpty() && zone.consoleCommands().isEmpty()) {
            return;
        }
        entries.increment();
        // Un tick plus tard : jamais une commande (ouverture de menu...) au milieu du déplacement qui la déclenche
        player.getScheduler().run(plugin, task -> {
            for (String command : zone.playerCommands()) {
                player.performCommand(expand(command, player, zone));
            }
        }, null);
        if (!zone.consoleCommands().isEmpty()) {
            Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
                for (String command : zone.consoleCommands()) {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), expand(command, player, zone));
                }
            });
        }
    }

    static String expand(String command, Player player, Zone zone) {
        String text = command.strip();
        if (text.startsWith("/")) {
            text = text.substring(1);
        }
        return text.replace("{player}", player.getName())
                .replace("{world}", zone.world())
                .replace("{region}", zone.region());
    }
}
