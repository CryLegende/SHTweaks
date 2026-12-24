package org.Cry_Legende.sHTweaks.modules;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import org.Cry_Legende.socle.Numeros;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Les blocs freinés entourés pour un joueur : des blocs au contour lumineux, visibles à travers les murs, qui n'existent
 * que chez lui (paquets PacketEvents). Le serveur ne tient aucune entité ; un clic envoie deux paquets par bloc, la fin un
 * seul pour tous. Rien n'est envoyé ni gardé tant que personne n'a cliqué.
 * <p>
 * Thread principal. Seule classe du module qui touche à PacketEvents : chargée seulement si le plugin est là.
 */
final class RedstoneOutlines implements Listener {

    // Métadonnées d'une entité et d'un block display (protocole 26.x, traduit par ViaBackwards pour les clients plus anciens)
    private static final int FLAGS = Numeros.DRAPEAUX;
    private static final byte GLOWING = 0x40;
    private static final int TRANSLATION = Numeros.DECALAGE;
    private static final int SCALE = Numeros.ECHELLE;
    private static final int BRIGHTNESS = Numeros.LUMIERE;
    private static final int VIEW_RANGE = Numeros.PORTEE;
    private static final int GLOW_COLOR = Numeros.COULEUR_CONTOUR;
    private static final int BLOCK_STATE = Numeros.BLOC;

    /** Le cadre dépasse à peine du bloc : les deux faces ne scintillent pas. */
    private static final float MARGIN = 0.01f;
    /** Pleine lumière de bloc et de ciel : dessiné dans un bloc plein, le cadre serait noir. */
    private static final int FULL_BRIGHT = (15 << 4) | (15 << 20);
    /** Distance d'affichage chez le client, en multiples de 64 blocs. */
    private static final float RANGE = 2f;

    /** Les contours d'un joueur et la tâche qui les retire. */
    private record Shown(int[] ids, BukkitTask end) {
    }

    private final Plugin plugin;
    private final Map<UUID, Shown> shown = new ConcurrentHashMap<>();

    RedstoneOutlines(Plugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    /** Entoure ces blocs pour ce joueur, à la place de ceux qu'il voyait encore. */
    void show(Player player, List<Block> blocks, BlockData frame, int color, int seconds) {
        remove(player);
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        if (user == null || blocks.isEmpty()) {
            return;
        }
        List<EntityData<?>> data = List.of(
                new EntityData<>(FLAGS, EntityDataTypes.BYTE, GLOWING),
                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(-MARGIN, -MARGIN, -MARGIN)),
                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, new Vector3f(1 + 2 * MARGIN, 1 + 2 * MARGIN, 1 + 2 * MARGIN)),
                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, FULL_BRIGHT),
                new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, RANGE),
                new EntityData<>(GLOW_COLOR, EntityDataTypes.INT, color),
                new EntityData<>(BLOCK_STATE, EntityDataTypes.BLOCK_STATE, SpigotConversionUtil.fromBukkitBlockData(frame).getGlobalId()));
        int[] ids = new int[blocks.size()];
        for (int i = 0; i < ids.length; i++) {
            Block block = blocks.get(i);
            ids[i] = SpigotReflectionUtil.generateEntityId();
            user.writePacketSilently(new WrapperPlayServerSpawnEntity(ids[i], Optional.of(UUID.randomUUID()), EntityTypes.BLOCK_DISPLAY,
                    new Vector3d(block.getX(), block.getY(), block.getZ()), 0f, 0f, 0f, 0, Optional.empty()));
            user.writePacketSilently(new WrapperPlayServerEntityMetadata(ids[i], data));
        }
        user.flushPackets();
        shown.put(player.getUniqueId(), new Shown(ids,
                Bukkit.getScheduler().runTaskLater(plugin, () -> remove(player), seconds * 20L)));
    }

    private void remove(Player player) {
        Shown old = shown.remove(player.getUniqueId());
        if (old == null) {
            return;
        }
        old.end().cancel();
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        if (user != null) {
            user.sendPacketSilently(new WrapperPlayServerDestroyEntities(old.ids()));
        }
    }

    /** Retire tous les contours chez les joueurs (module coupé). */
    void clear() {
        for (UUID id : shown.keySet()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                remove(player);
            }
        }
        shown.clear();
        HandlerList.unregisterAll(this);
    }

    /** Parti : rien à envoyer. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Shown old = shown.remove(event.getPlayer().getUniqueId());
        if (old != null) {
            old.end().cancel();
        }
    }

    /** Le client a oublié ces entités avec l'ancien monde ; le retrait ne coûte rien et ne laisse rien au hasard. */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        remove(event.getPlayer());
    }
}
