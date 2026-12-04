package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

import java.util.Set;
import java.util.UUID;

/**
 * Un joueur ne blesse pas son propre animal apprivoisé (loup, chat, perroquet, cheval...) : ni de la main, ni avec un
 * projectile qu'il a tiré. La flèche qui touche l'animal disparaît au lieu de retomber ; un trident revient comme
 * d'habitude. Les coups des autres joueurs et des mobs ne changent pas.
 * <p>
 * Les coups arrivent sur les fils de région : les réglages sont remplacés d'un bloc au rechargement.
 */
public final class PetsModule extends Module {

    private volatile Set<String> worlds = Set.of();
    private volatile boolean projectiles = true;

    @Override
    protected void load(ConfigurationSection config) {
        worlds = Set.copyOf(config.getStringList("worlds"));
        projectiles = config.getBoolean("projectiles", true);
    }

    private boolean applies(World world) {
        Set<String> listed = worlds;
        return listed.isEmpty() || listed.contains(world.getName());
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Tameable pet) || !pet.isTamed()) {
            return;
        }
        UUID owner = pet.getOwnerUniqueId();
        if (owner == null) {
            return;
        }
        Entity damager = event.getDamager();
        Player attacker;
        if (damager instanceof Player player) {
            attacker = player;
        } else if (projectiles && damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            attacker = shooter;
        } else {
            return;
        }
        if (!owner.equals(attacker.getUniqueId()) || !applies(pet.getWorld())) {
            return;
        }
        event.setCancelled(true);
        if (damager instanceof AbstractArrow arrow && !(damager instanceof Trident)) {
            arrow.remove();
        }
    }
}
