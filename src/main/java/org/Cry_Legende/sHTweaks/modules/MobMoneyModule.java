package org.Cry_Legende.sHTweaks.modules;

import net.milkbowl.vault.economy.Economy;
import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.RegisteredServiceProvider;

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
 * table concurrente ({@link MobMoneyTexts}). Le dépôt passe par Vault, quel que soit le plugin qui tient l'argent : SHMoney le
 * range dans la source « mobs » d'après le nom de cette classe (regles-par-classe de son sources.yml).
 * <p>
 * Une pile WildStacker tuée d'un coup arrive comme un seul événement de mort : un seul gain, comme avant.
 * <p>
 * Section exp : le joueur gagne aussi un peu d'XP pour chaque mob qu'il tue lui-même, d'un coup d'arme ou d'un
 * projectile (causes de la section). L'XP d'un seul mob par mort, jamais celle de la pile : une pile tuée d'un coup par
 * une chute, le vide ou le feu ne donne rien, même juste après un coup du joueur. L'XP va directement dans sa barre,
 * comme celle des minerais d'un générateur ; une valeur décimale se joue au hasard (0,4 = 40 % de chance d'1 XP).
 */
public final class MobMoneyModule extends Module {

    /** Gain d'un type de mob : montant tiré entre min et max, chance en pourcent. */
    private record Mob(double min, double max, double chance) {
    }

    /** Réglages lus dans modules/mobmoney.yml, remplacés d'un bloc au rechargement. Son ou particule null : aucun. */
    private record Settings(Map<EntityType, Mob> mobs, Set<String> disabledWorlds, Set<SpawnReason> excludedReasons,
                            boolean babies, boolean creative, double lootingPercent,
                            Sound sound, float soundVolume, float soundPitch,
                            Particle particle, int particleCount, double particleHeight, Exp exp) {
    }

    /** XP des mobs tués par le joueur lui-même : par type de mob, causes de mort acceptées, son au gain. */
    private record Exp(boolean enabled, boolean spawnerOnly, Map<EntityType, Double> mobs, Set<DamageCause> causes,
                       Sound sound, float soundVolume, float soundPitch) {
    }

    private static final Exp NO_EXP = new Exp(false, true, Map.of(), Set.of(), null, 0f, 1f);

    private volatile Settings settings = new Settings(Map.of(), Set.of(), Set.of(), true, true, 0, null, 1f, 1f, null, 0, 0, NO_EXP);
    private MobMoneyTexts texts;

    @Override
    protected void load(ConfigurationSection config) {
        Map<EntityType, Mob> mobs = new EnumMap<>(EntityType.class);
        ConfigurationSection table = config.getConfigurationSection("mobs");
        if (table != null) {
            for (String key : table.getKeys(false)) {
                ConfigurationSection entry = table.getConfigurationSection(key);
                EntityType type = NomsJeu.entite(key, null, null);
                if (type == null || entry == null) {
                    warn("mobs." + key, "type de mob inconnu, ignoré.");
                    continue;
                }
                double min = entry.getDouble("min");
                double max = Math.max(min, entry.getDouble("max", min));
                double chance = entry.getDouble("chance", 100);
                if (min < 0 || chance <= 0) {
                    warn("mobs." + key, "montant négatif ou chance à 0, ignoré.");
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
                warn("excluded-spawn-reasons", "origine inconnue « " + name + " ».");
            }
        }
        settings = new Settings(mobs, Set.copyOf(config.getStringList("disabled-worlds")), excluded,
                config.getBoolean("babies", true), config.getBoolean("creative", true),
                config.getDouble("looting-percent"),
                sound(config, "", "entity.item.pickup"),
                (float) config.getDouble("sound.volume", 0.5), (float) config.getDouble("sound.pitch", 1),
                particle(config), config.getInt("particle.count", 5), config.getDouble("particle.height", 3),
                readExp(config.getConfigurationSection("exp")));
        startTexts(config.getConfigurationSection("floating-text"));
    }

    /** Son de la section « sound » d'une partie du fichier ; null s'il est coupé, ou inconnu (avec un avertissement). */
    private Sound sound(ConfigurationSection config, String part, String usual) {
        String name = config.getString("sound.name", usual);
        if (!config.getBoolean("sound.enabled", true) || Sounds.silent(name)) {
            return null;
        }
        Sound sound = Sounds.sound(name);
        if (sound == null) {
            warn(part + "sound.name", "son inconnu « " + name + " », ignoré.");
        }
        return sound;
    }

    /** Particule du gain ; null si elle est coupée, ou si elle ne peut pas être montrée telle quelle (avec un avertissement). */
    private Particle particle(ConfigurationSection config) {
        String name = config.getString("particle.type", "HAPPY_VILLAGER");
        if (!config.getBoolean("particle.enabled", true) || Sounds.silent(name)) {
            return null;
        }
        Particle particle = NomsJeu.particule(name, null, null);
        if (particle == null || particle.getDataType() != Void.class) {
            warn("particle.type", "particule « " + name + " » inconnue, ou qui demande une couleur ou un bloc en plus, ignorée.");
            return null;
        }
        return particle;
    }

    private Exp readExp(ConfigurationSection config) {
        if (config == null || !config.getBoolean("enabled", true)) {
            return NO_EXP;
        }
        Map<EntityType, Double> mobs = new EnumMap<>(EntityType.class);
        ConfigurationSection table = config.getConfigurationSection("mobs");
        if (table != null) {
            for (String key : table.getKeys(false)) {
                EntityType type = NomsJeu.entite(key, null, null);
                double value = table.getDouble(key, -1);
                if (type == null) {
                    warn("exp.mobs." + key, "type de mob inconnu, ignoré.");
                } else if (value < 0 || (!table.isInt(key) && !table.isDouble(key))) {
                    warn("exp.mobs." + key, "nombre positif attendu, ignoré.");
                } else if (value > 0) {
                    mobs.put(type, value);
                }
            }
        }
        Set<DamageCause> causes = EnumSet.noneOf(DamageCause.class);
        for (String name : config.getStringList("causes")) {
            try {
                causes.add(DamageCause.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                warn("exp.causes", "cause inconnue « " + name + " ».");
            }
        }
        return new Exp(true, config.getBoolean("spawner-only", true), mobs, causes,
                sound(config, "exp.", "entity.experience_orb.pickup"),
                (float) config.getDouble("sound.volume", 0.2), (float) config.getDouble("sound.pitch", 1));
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
        Double exp = s.exp.mobs.get(entity.getType());
        if (mob == null && exp == null) {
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
        if (mob != null) {
            money(s, mob, killer);
        }
        if (exp != null) {
            exp(s.exp, exp, event, killer);
        }
    }

    private void money(Settings s, Mob mob, Player killer) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (random.nextDouble(100) > mob.chance) {
            return;
        }
        double base = mob.min < mob.max ? random.nextDouble(mob.min, mob.max) : mob.min;
        ItemStack weapon = killer.getInventory().getItemInMainHand();
        double total = base + base * s.lootingPercent / 100 * weapon.getEnchantmentLevel(Enchantment.LOOTING);
        BigDecimal amount = BigDecimal.valueOf(total).setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            return;
        }
        // lu à chaque fois : le plugin qui tient l'argent peut avoir été rechargé. Refusé (solde au maximum, comptes fermés), le joueur
        // ne voit aucun gain.
        RegisteredServiceProvider<Economy> economy = plugin.getServer().getServicesManager().getRegistration(Economy.class);
        if (economy == null || !economy.getProvider().depositPlayer(killer, amount.doubleValue()).transactionSuccess()) {
            return;
        }
        feedback(s, killer, amount.doubleValue());
    }

    /** XP d'un seul mob, si le joueur l'a tué lui-même (coup d'arme ou projectile qu'il a tiré). */
    private void exp(Exp e, double value, EntityDeathEvent event, Player killer) {
        if (e.spawnerOnly && event.getEntity().getEntitySpawnReason() != SpawnReason.SPAWNER) {
            return;
        }
        DamageCause cause = ownBlow(event.getDamageSource(), killer);
        if (cause == null || !e.causes.contains(cause)) {
            return;
        }
        int points = (int) Math.floor(value);
        if (value - points > 0 && ThreadLocalRandom.current().nextDouble() < value - points) {
            points++;
        }
        if (points <= 0) {
            return;
        }
        killer.giveExp(points);
        if (e.sound != null) {
            killer.playSound(killer.getLocation(), e.sound, e.soundVolume, e.soundPitch);
        }
    }

    /**
     * Le coup du tueur lui-même : ENTITY_ATTACK (balayage compris) ou PROJECTILE, null pour tout le reste (feu, chute, Épines,
     * explosion). La source est celle de l'annonce de mort : le dernier coup gardé par le mob n'est pas sûr, la mort d'une pile
     * est annoncée un instant après le coup et la brûlure d'Aura de feu l'a déjà remplacé.
     */
    private static DamageCause ownBlow(DamageSource source, Player killer) {
        if (!killer.equals(source.getCausingEntity()) || source.getDamageType() == DamageType.THORNS) {
            return null;
        }
        Entity direct = source.getDirectEntity();
        return killer.equals(direct) ? DamageCause.ENTITY_ATTACK : direct instanceof Projectile ? DamageCause.PROJECTILE : null;
    }

    /** Son, particule et texte flottant, pour le seul joueur qui gagne l'argent. */
    private void feedback(Settings s, Player killer, double amount) {
        Location at = killer.getLocation();
        if (s.sound != null) {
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
