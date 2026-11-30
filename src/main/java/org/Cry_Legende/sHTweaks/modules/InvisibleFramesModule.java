package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.Locale;

/**
 * Accroupi + clic droit sur un cadre qui tient un objet : le cadre devient invisible, l'objet reste. Accroupi + clic
 * droit sur un cadre invisible, ou un coup dessus (main, flèche ou trident d'un joueur), le rend visible sans faire
 * tomber l'objet. Ce que les protections (îles, régions) refusent avant ce module n'est pas touché, pas plus que les
 * cadres fixés (« Fixed ») que posent les plugins et le staff.
 */
public final class InvisibleFramesModule extends Module {

    private Particle particle;
    private int particleCount;
    private Sound sound;
    private float volume;
    private float pitch;

    @Override
    protected void load(ConfigurationSection config) {
        String particleName = config.getString("particle.type", "FIREWORK");
        particle = null;
        if (!Sounds.silent(particleName)) {
            try {
                particle = Particle.valueOf(particleName.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                particle = null;
            }
            if (particle == null || particle.getDataType() != Void.class) {
                plugin.getLogger().warning(path("particle.type") + " : « " + particleName
                        + " » n'est pas une particule sans données, FIREWORK utilisée.");
                particle = Particle.FIREWORK;
            }
        }
        particleCount = Math.max(1, config.getInt("particle.count", 8));
        String soundName = config.getString("sound.name", "ENTITY_EXPERIENCE_ORB_PICKUP");
        sound = Sounds.sound(soundName);
        if (sound == null && !Sounds.silent(soundName)) {
            plugin.getLogger().warning(path("sound.name") + " : son inconnu « " + soundName + " », aucun son.");
        }
        volume = (float) config.getDouble("sound.volume", 0.35);
        pitch = (float) Math.clamp(config.getDouble("sound.pitch", 1.2), 0.5, 2.0);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof ItemFrame frame)
                || frame.isFixed()) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.isSneaking()) {
            return;
        }
        if (!frame.isVisible()) {
            event.setCancelled(true);
            show(frame, player, true);
            return;
        }
        // Un cadre vide reste visible : invisible, on ne le retrouverait plus
        if (frame.getItem().isEmpty()) {
            return;
        }
        if (!has(player, "use")) {
            send(player, "no-permission");
            return;
        }
        event.setCancelled(true);
        show(frame, player, false);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof ItemFrame frame) || frame.isVisible() || frame.isFixed()) {
            return;
        }
        Entity damager = event.getDamager();
        Player player = damager instanceof Player direct ? direct
                : damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter ? shooter : null;
        if (player == null) {
            return;
        }
        event.setCancelled(true);
        show(frame, player, true);
    }

    private void show(ItemFrame frame, Player player, boolean visible) {
        frame.setVisible(visible);
        Location at = frame.getLocation();
        if (particle != null) {
            frame.getWorld().spawnParticle(particle, at.getX(), at.getY(), at.getZ(), particleCount, 0.2, 0.2, 0.2, 0.02);
        }
        if (sound != null) {
            player.playSound(at, sound, SoundCategory.PLAYERS, volume, pitch);
        }
        Component bar = message(visible ? "shown" : "hidden");
        if (bar != Component.empty()) {
            player.sendActionBar(bar);
        }
    }
}
