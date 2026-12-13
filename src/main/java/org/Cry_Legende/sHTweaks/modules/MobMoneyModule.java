package org.Cry_Legende.sHTweaks.modules;

import com.earth2me.essentials.api.Economy;
import net.ess3.api.MaxMoneyException;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Un joueur qui tue un mob reçoit quelques SHCoins, directement sur son compte, avec un petit texte flottant que lui
 * seul voit.
 * <p>
 * Le module ne fait rien tant que le tueur n'est pas un joueur et que le mob n'est pas dans la table : les contrôles
 * suivants (chance, monde, créatif, bébé, origine du mob, permission) ne coûtent qu'une lecture chacun. Le tirage et le
 * dépôt se font sur le fil de l'entité, là où l'événement arrive ; le texte flottant se regroupe par joueur dans une
 * table concurrente ({@link MobMoneyTexts}). Le dépôt passe par l'économie d'Essentials : SHMoney le range dans la
 * source « mobs » d'après le nom de cette classe (regles-par-classe de son sources.yml).
 * <p>
 * Une pile WildStacker tuée d'un coup arrive comme un seul événement de mort : un seul gain, comme avant.
 */
public final class MobMoneyModule extends Module {

    /** Gain d'un type de mob : montant tiré entre min et max, chance en pourcent. */
    private record Mob(double min, double max, double chance) {
    }

    /** Réglages lus dans config.yml, remplacés d'un bloc au rechargement. */
    private record Settings(Map<EntityType, Mob> mobs, Set<String> disabledWorlds, Set<SpawnReason> excludedReasons,
                            boolean babies, boolean creative, double lootingPercent,
                            String sound, float soundVolume, float soundPitch,
                            Particle particle, int particleCount, double particleHeight) {
    }

    private volatile Settings settings = new Settings(Map.of(), Set.of(), Set.of(), true, true, 0, "", 1f, 1f, null, 0, 0);
    private MobMoneyTexts texts;

    @Override
    protected void load(ConfigurationSection config) {
        Map<EntityType, Mob> mobs = new EnumMap<>(EntityType.class);
        ConfigurationSection table = config.getConfigurationSection("mobs");
        if (table != null) {
            for (String key : table.getKeys(false)) {
                ConfigurationSection entry = table.getConfigurationSection(key);
                EntityType type = entityType(key);
                if (type == null || entry == null) {
                    plugin.getLogger().warning(path("mobs." + key) + " : type de mob inconnu, ignoré.");
                    continue;
                }
                double min = entry.getDouble("min");
                double max = Math.max(min, entry.getDouble("max", min));
                double chance = entry.getDouble("chance", 100);
                if (min < 0 || chance <= 0) {
                    plugin.getLogger().warning(path("mobs." + key) + " : montant négatif ou chance à 0, ignoré.");
                    continue;
                }
                mobs.put(type, new Mob(min, max, chance));
            }
        }
        Set<SpawnReason> excluded = EnumSet.noneOf(SpawnReason.class);
        for (String name : config.getStringList("excluded-spawn-reasons")) {
            try {
                excluded.add(SpawnReason.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning(path("excluded-spawn-reasons") + " : origine inconnue « " + name + " ».");
            }
        }
        ConfigurationSection sound = config.getConfigurationSection("sound");
        boolean soundOn = sound != null && sound.getBoolean("enabled", true);
        ConfigurationSection particle = config.getConfigurationSection("particle");
        Particle particleType = null;
        if (particle != null && particle.getBoolean("enabled", true)) {
            try {
                particleType = Particle.valueOf(particle.getString("type", "HAPPY_VILLAGER").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning(path("particle.type") + " : particule inconnue, aucune.");
            }
        }
        settings = new Settings(mobs, Set.copyOf(config.getStringList("disabled-worlds")), excluded,
                config.getBoolean("babies", true), config.getBoolean("creative", true),
                config.getDouble("looting-percent"),
                soundOn ? sound.getString("name", "entity.item.pickup") : "",
                soundOn ? (float) sound.getDouble("volume", 0.5) : 0f, soundOn ? (float) sound.getDouble("pitch", 1) : 1f,
                particleType, particle == null ? 0 : particle.getInt("count", 5),
                particle == null ? 0 : particle.getDouble("height", 3));
        startTexts(config.getConfigurationSection("floating-text"));
    }

    private static EntityType entityType(String key) {
        try {
            return EntityType.valueOf(key.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Texte flottant par paquets ; sans PacketEvents, ou coupé, le gain arrive sans texte. */
    private void startTexts(ConfigurationSection config) {
        if (config == null || !config.getBoolean("enabled", true)) {
            return;
        }
        if (!plugin.getServer().getPluginManager().isPluginEnabled("packetevents")) {
            plugin.getLogger().warning("Module mobmoney : PacketEvents absent, le texte flottant n'est pas montré.");
            return;
        }
        int ticks = (int) Math.max(1, Math.round(config.getDouble("seconds", 2) * 20));
        boolean combine = config.getBoolean("combine", true);
        boolean rise = config.getBoolean("rise", true);
        double height = config.getDouble("height", 1.0);
        double distance = config.getDouble("distance", 4);
        try {
            texts = new MobMoneyTexts(plugin, new MobMoneyTexts.Settings() {
                public boolean combine() {
                    return combine;
                }

                public boolean rise() {
                    return rise;
                }

                public int durationTicks() {
                    return ticks;
                }

                public double height() {
                    return height;
                }

                public double distance() {
                    return distance;
                }
            }, total -> text("text", "amount", amount(total)));
        } catch (LinkageError e) {
            plugin.getLogger().warning("Module mobmoney : PacketEvents inutilisable, le texte flottant n'est pas montré (" + e + ").");
        }
    }

    @Override
    protected void unload() {
        MobMoneyTexts old = texts;
        texts = null;
        if (old != null) {
            old.clear();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();
        Player killer = entity.getKiller();
        if (killer == null) {
            return;
        }
        Settings s = settings;
        Mob mob = s.mobs.get(entity.getType());
        if (mob == null) {
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (random.nextDouble(100) > mob.chance) {
            return;
        }
        if (!s.creative && killer.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        if (!s.babies && entity instanceof Ageable ageable && !ageable.isAdult()) {
            return;
        }
        if (s.disabledWorlds.contains(entity.getWorld().getName())
                || s.excludedReasons.contains(entity.getEntitySpawnReason()) || !has(killer, "earn")) {
            return;
        }
        double base = mob.min < mob.max ? random.nextDouble(mob.min, mob.max) : mob.min;
        ItemStack weapon = killer.getInventory().getItemInMainHand();
        double total = base + base * s.lootingPercent / 100 * weapon.getEnchantmentLevel(Enchantment.LOOTING);
        BigDecimal amount = BigDecimal.valueOf(total).setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            return;
        }
        try {
            Economy.add(killer.getUniqueId(), amount);
        } catch (MaxMoneyException e) {
            return;
        } catch (Exception e) {
            plugin.getLogger().warning("Module mobmoney : gain de " + killer.getName() + " refusé par Essentials (" + e + ").");
            return;
        }
        feedback(s, killer, amount.doubleValue());
    }

    /** Son, particule et texte flottant, pour le seul joueur qui gagne l'argent. */
    private void feedback(Settings s, Player killer, double amount) {
        Location at = killer.getLocation();
        if (!s.sound.isEmpty()) {
            killer.playSound(at, s.sound, s.soundVolume, s.soundPitch);
        }
        if (s.particle != null) {
            killer.spawnParticle(s.particle, at.getX(), at.getY() + s.particleHeight, at.getZ(), s.particleCount);
        }
        MobMoneyTexts shown = texts;
        if (shown != null) {
            shown.show(killer, amount);
        }
    }

    private static String amount(double total) {
        return String.format(Locale.ROOT, "%.2f", total);
    }
}
