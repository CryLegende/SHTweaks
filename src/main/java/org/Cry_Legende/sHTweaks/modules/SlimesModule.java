package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractCubeMob;
import org.bukkit.entity.EntityType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.SlimeSplitEvent;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Les slimes (et cubes de magma) nés d'un spawner ne se divisent plus en mourant.
 * <p>
 * WildStacker tue une pile de slimes un par un sans division, sauf le dernier, qui se divise comme en vanilla : le
 * butin d'une pile restait celui d'un seul slime, quel que soit le nombre de spawners. Sans division, chaque slime de
 * la pile meurt une fois et lâche le butin de WildStacker (loottables/slime.json, selon sa taille).
 */
public final class SlimesModule extends Module {

    private Set<EntityType> types;
    private Set<SpawnReason> reasons;

    @Override
    protected void load(ConfigurationSection config) {
        types = parse(EntityType.class, config.getStringList("types"), "types");
        reasons = parse(SpawnReason.class, config.getStringList("spawn-reasons"), "spawn-reasons");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSplit(SlimeSplitEvent event) {
        AbstractCubeMob slime = event.getEntity();
        if (types.contains(slime.getType()) && (reasons.isEmpty() || reasons.contains(slime.getEntitySpawnReason()))) {
            event.setCancelled(true);
        }
    }

    /** Liste de noms d'une énumération ; un nom inconnu est signalé puis ignoré. */
    private <E extends Enum<E>> Set<E> parse(Class<E> type, List<String> names, String key) {
        Set<E> values = EnumSet.noneOf(type);
        for (String name : names) {
            try {
                values.add(Enum.valueOf(type, name.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning(path(key) + " : valeur inconnue « " + name + " », ignorée.");
            }
        }
        return values;
    }
}
