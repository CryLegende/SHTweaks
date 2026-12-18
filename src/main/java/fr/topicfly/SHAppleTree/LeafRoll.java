package fr.topicfly.SHAppleTree;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.LeavesDecayEvent;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Drops en plus quand des feuilles naturelles disparaissent ou sont cassées : tire chaque item de la table pour le bloc
 * et le fait tomber à son centre. Les feuilles posées par un joueur ne donnent rien, ni les feuilles cassées en
 * créatif.
 * <p>
 * Code de Topicfly (SHAppleTree), repris dans SHTweaks avec son paquet.
 */
public final class LeafRoll {

    private final Supplier<Settings> settings;
    private final Logger logger;

    public LeafRoll(Supplier<Settings> settings, Logger logger) {
        this.settings = settings;
        this.logger = logger;
    }

    /** Disparition naturelle des feuilles. */
    public void onLeavesDecay(LeavesDecayEvent event) {
        Settings current = settings.get();
        if (current.decay().active()) {
            roll(event.getBlock(), current, current.decay(), "decay");
        }
    }

    /** Feuilles cassées par un joueur (aucun drop en créatif). */
    public void onBlockBreak(BlockBreakEvent event) {
        Settings current = settings.get();
        if (!current.breaking().active() || event.getPlayer().getGameMode() == GameMode.CREATIVE) {
            return;
        }
        roll(event.getBlock(), current, current.breaking(), "break");
    }

    private void roll(Block block, Settings current, Settings.DropTable table, String origin) {
        // Le type du bloc d'abord : cet événement passe pour chaque bloc cassé du serveur.
        if (!Tag.LEAVES.isTagged(block.getType())) {
            return;
        }
        World world = block.getWorld();
        if (!current.worldAllowed(world.getName())) {
            return;
        }
        // persistent vaut true pour une feuille posée par un joueur
        if (!(block.getBlockData() instanceof Leaves leaves) || leaves.isPersistent()) {
            if (current.debug()) {
                logger.info("appletree : feuille ignorée (" + origin + "), posée par un joueur.");
            }
            return;
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        Location center = null;
        for (DropItem drop : table.items()) {
            if (random.nextDouble() * 100.0 < drop.chance()) {
                if (center == null) {
                    center = block.getLocation().add(0.5, 0.5, 0.5);
                }
                world.dropItem(center, drop.itemStack().clone());
                if (current.debug()) {
                    logger.info("appletree : drop généré (" + origin + ") : " + drop.itemStack().getType());
                }
            }
        }
    }
}
