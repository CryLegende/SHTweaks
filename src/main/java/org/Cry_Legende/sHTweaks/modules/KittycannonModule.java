package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /kittycannon : lance un chat qui explose (permission shtweaks.kittycannon.use). La commande est déclarée par
 * SHTweaks : SHTweaks se charge après EssentialsX, dont /kittycannon reste joignable par /ekittycannon.
 */
public final class KittycannonModule extends Module implements CommandExecutor {

    /** Les chats en vol. */
    private final Set<UUID> cats = ConcurrentHashMap.newKeySet();
    private int babyCatChance;
    private Sound spawnSound;
    private float spawnVolume;
    private float spawnPitch;
    private Sound endSound;
    private float endVolume;
    private float endPitch;

    @Override
    protected void load(ConfigurationSection config) {
        // Chance de faire apparaître un bébé chat, en pourcentage
        babyCatChance = config.getInt("baby-cat-chance", 10);
        spawnSound = readSound(config, "sound-spawn", "ENTITY_CAT_AMBIENT", Sound.ENTITY_CAT_AMBIENT);
        spawnVolume = (float) config.getDouble("sound-spawn.volume", 0.3);
        spawnPitch = (float) config.getDouble("sound-spawn.pitch", 1.0);
        endSound = readSound(config, "sound-end", "ENTITY_GENERIC_EXPLODE", Sound.ENTITY_GENERIC_EXPLODE);
        endVolume = (float) config.getDouble("sound-end.volume", 0.1);
        endPitch = (float) config.getDouble("sound-end.pitch", 1.6);
        bindCommand("kittycannon", this);
    }

    /** Son d'une section {@code name / volume / pitch} ; vide ou none : aucun son, nom inconnu : {@code fallback}. */
    private Sound readSound(ConfigurationSection config, String section, String defaultName, Sound fallback) {
        String name = config.getString(section + ".name", defaultName);
        Sound sound = Sounds.sound(name);
        if (sound == null && !Sounds.silent(name)) {
            warn(section + ".name", "son inconnu « " + name + " », " + defaultName + " utilisé.");
            return fallback;
        }
        return sound;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player player) {
            if (has(player, "use")) {
                launchKitty(player);
            } else {
                send(player, "no-permission");
            }
            return true;
        }
        send(sender, "player-only");
        return true;
    }

    private void launchKitty(Player player) {
        // Positionner le chat un bloc au-dessus et à une distance légèrement réduite
        Location spawnLocation = player.getLocation().add(player.getLocation().getDirection().multiply(1.2)).add(0, 1, 0);
        Cat cat = player.getWorld().spawn(spawnLocation, Cat.class, launched -> {
            // Un arrêt du serveur ou un chunk déchargé pendant le vol ne le laisse pas dans le monde
            launched.setPersistent(false);
            launched.setOwner(player);
            launched.setSitting(true);
        });
        cats.add(cat.getUniqueId());

        // Jouer le son de miaulement lorsque le chat apparaît avec un volume réduit
        if (spawnSound != null) {
            cat.getWorld().playSound(cat.getLocation(), spawnSound, spawnVolume, spawnPitch);
        }

        // Générer un nombre aléatoire pour décider si le chat sera un bébé
        if (Math.random() * 100 < babyCatChance) {
            cat.setBaby();
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                cats.remove(cat.getUniqueId());
                if (cat.isValid()) {
                    Location catLocation = cat.getLocation();
                    cat.getWorld().spawnParticle(Particle.POOF, catLocation, 1, 0, 0, 0, 0);
                    if (endSound != null) {
                        cat.getWorld().playSound(catLocation, endSound, endVolume, endPitch);
                    }
                    cat.remove();
                }
            }
        }.runTaskLater(plugin, 40L); // 40L = 2 secondes (20 ticks par seconde)

        // Réduire la vélocité du chat pour le lancer moins fort
        cat.setVelocity(player.getLocation().getDirection().multiply(1.2));
    }

    /** Un chat lancé ne déclenche ni plaque de pression ni fil de déclenchement ; ceux des joueurs, si. */
    @EventHandler
    public void onEntityInteract(EntityInteractEvent event) {
        if (event.getEntity() instanceof Cat && cats.contains(event.getEntity().getUniqueId())) {
            Material material = event.getBlock().getType();
            if (material == Material.TRIPWIRE || Tag.PRESSURE_PLATES.isTagged(material)) {
                event.setCancelled(true);
            }
        }
    }
}
