package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.CopperBulb;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Gate;
import org.bukkit.block.data.type.TrapDoor;

import java.util.UUID;

/**
 * Blocs de redstone qu'un allumage refusé laisse bloqués, et la façon de les relancer. Le jeu ne retente jamais un
 * allumage refusé : un répéteur reste éteint alors que le courant arrive, une horloge perd son impulsion. Servent aux
 * modules redstone (îles sans membre connecté) et redstonelimit (limite d'allumages).
 */
final class RedstoneBlocks {

    /** Chunk d'un monde. */
    record ChunkRef(UUID world, int x, int z) {

        static ChunkRef of(Chunk chunk) {
            return new ChunkRef(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        }

        static ChunkRef of(Block block) {
            return new ChunkRef(block.getWorld().getUID(), block.getX() >> 4, block.getZ() >> 4);
        }
    }

    private RedstoneBlocks() {
    }

    /** Vrai pour les blocs qu'un refus peut laisser bloqués et que {@link #replay} sait relancer. */
    static boolean replayable(Block block) {
        return switch (block.getType()) {
            case REPEATER, COMPARATOR, OBSERVER, REDSTONE_TORCH, REDSTONE_WALL_TORCH, REDSTONE_WIRE, REDSTONE_LAMP,
                 POWERED_RAIL, ACTIVATOR_RAIL -> true;
            default -> {
                BlockData data = block.getBlockData();
                yield data instanceof Door || data instanceof TrapDoor || data instanceof Gate || data instanceof CopperBulb;
            }
        };
    }

    /**
     * Refait le changement refusé, avec la règle du jeu pour ce bloc. Les blocs qui ne sont plus dans l'état
     * laissé par le refus (cassés, remplacés, déjà rallumés) ne bougent pas. À appeler sur un chunk qui tourne.
     *
     * @return true si le bloc a été rejoué
     */
    static boolean replay(Block block) {
        BlockData data = block.getBlockData();
        switch (block.getType()) {
            case REPEATER, OBSERVER -> {
                // Le tick allume le bloc, puis programme son extinction si l'entrée est retombée : l'impulsion perdue repart
                if (((Powerable) data).isPowered()) {
                    return false;
                }
                block.tick();
                return true;
            }
            case REDSTONE_TORCH, REDSTONE_WALL_TORCH -> {
                if (((Lightable) data).isLit()) {
                    return false;
                }
                block.tick();
                return true;
            }
            case COMPARATOR -> {
                // Le comparateur garde la valeur refusée et ne la recompare plus en soustraction :
                // reposé, il repart de zéro et le tick recalcule sa sortie
                if (((Powerable) data).isPowered()) {
                    return false;
                }
                replace(block, data, false);
                block.tick();
                return true;
            }
            case REDSTONE_WIRE -> {
                // Reposée, la poudre recalcule tout son réseau
                replace(block, data, true);
                return true;
            }
            case POWERED_RAIL, ACTIVATOR_RAIL -> {
                if (((Powerable) data).isPowered()) {
                    return false;
                }
                replace(block, data, true);
                return true;
            }
            case REDSTONE_LAMP -> {
                Lightable lamp = (Lightable) data;
                if (lamp.isLit() || !block.isBlockIndirectlyPowered()) {
                    return false;
                }
                lamp.setLit(true);
                block.setBlockData(lamp, true);
                return true;
            }
            default -> {
            }
        }
        if (data instanceof CopperBulb bulb) {
            // Front montant perdu : l'ampoule bascule, puis suit le courant actuel
            if (bulb.isPowered()) {
                return false;
            }
            bulb.setLit(!bulb.isLit());
            bulb.setPowered(block.isBlockIndirectlyPowered());
            block.setBlockData(bulb, true);
            return true;
        }
        if (data instanceof Door) {
            Block lower = ((Door) data).getHalf() == Bisected.Half.BOTTOM ? block : block.getRelative(BlockFace.DOWN);
            Block upper = lower.getRelative(BlockFace.UP);
            if (!(lower.getBlockData() instanceof Door door) || !(upper.getBlockData() instanceof Door)) {
                return false;
            }
            boolean signal = lower.isBlockIndirectlyPowered() || upper.isBlockIndirectlyPowered();
            if (!signal || door.isPowered()) {
                return false;
            }
            door.setPowered(true);
            door.setOpen(true);
            // La moitié du haut suit par la mise à jour des formes
            lower.setBlockData(door, true);
            return true;
        }
        if (data instanceof TrapDoor || data instanceof Gate) {
            Powerable powerable = (Powerable) data;
            if (powerable.isPowered() || !block.isBlockIndirectlyPowered()) {
                return false;
            }
            powerable.setPowered(true);
            ((Openable) powerable).setOpen(true);
            block.setBlockData(powerable, true);
            return true;
        }
        return false;
    }

    /** Retire puis repose le bloc, sans objet lâché ni événement. */
    private static void replace(Block block, BlockData data, boolean applyPhysics) {
        block.setType(Material.AIR, false);
        block.setBlockData(data, applyPhysics);
    }

    /** Position d'un bloc dans son chunk, sur un entier. */
    static int pack(Block block) {
        return ((block.getY() + 2048) & 0xFFF) << 8 | (block.getZ() & 15) << 4 | (block.getX() & 15);
    }

    /** Bloc noté par {@link #pack} dans ce chunk. */
    static Block unpack(World world, ChunkRef ref, int packed) {
        return world.getBlockAt((ref.x() << 4) | (packed & 15), ((packed >> 8) & 0xFFF) - 2048, (ref.z() << 4) | ((packed >> 4) & 15));
    }
}
