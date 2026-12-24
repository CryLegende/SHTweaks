package org.Cry_Legende.sHTweaks.modules;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerAbilities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.socle.Numeros;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Texte flottant et coup de caméra des trouvailles, envoyés au seul joueur concerné : le serveur n'en garde aucune entité.
 * Seule classe des trouvailles qui touche à PacketEvents.
 */
final class MomentPackets {

    // Métadonnées d'un display, puis d'un text display (protocole 26.x)
    private static final int DELAY = Numeros.DELAI_FONDU;
    private static final int DURATION = Numeros.DUREE_FONDU;
    private static final int TRANSLATION = Numeros.DECALAGE;
    private static final int SCALE = Numeros.ECHELLE;
    private static final int BILLBOARD = Numeros.FACE_AU_JOUEUR;
    private static final byte VERTICAL = 1;
    private static final int BRIGHTNESS = Numeros.LUMIERE;
    private static final int FULL_BRIGHT = 15 << 4 | 15 << 20;
    private static final int TEXT = Numeros.TEXTE;
    private static final int BACKGROUND = Numeros.FOND;
    private static final int FLAGS = Numeros.STYLE_TEXTE;
    /** Ombre, et visible à travers les blocs : dans une galerie, le bloc du dessus cacherait le texte. */
    private static final byte SHADOW_SEE_THROUGH = 0x01 | 0x02;

    private MomentPackets() {
    }

    static int spawn(Player player, double x, double y, double z, Component text) {
        int id = SpigotReflectionUtil.generateEntityId();
        send(player, new WrapperPlayServerSpawnEntity(id, Optional.of(UUID.randomUUID()), EntityTypes.TEXT_DISPLAY,
                new Vector3d(x, y, z), 0, 0, 0, 0, Optional.empty()));
        send(player, new WrapperPlayServerEntityMetadata(id, List.of(
                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, new Vector3f(0.2f, 0.2f, 0.2f)),
                new EntityData<>(BILLBOARD, EntityDataTypes.BYTE, VERTICAL),
                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, FULL_BRIGHT),
                new EntityData<>(TEXT, EntityDataTypes.ADV_COMPONENT, text),
                new EntityData<>(BACKGROUND, EntityDataTypes.INT, 0),
                new EntityData<>(FLAGS, EntityDataTypes.BYTE, SHADOW_SEE_THROUGH))));
        return id;
    }

    /** Taille et hauteur atteintes en « ticks » : le client glisse de l'une à l'autre. */
    static void glide(Player player, int id, float scale, float height, int ticks) {
        send(player, new WrapperPlayServerEntityMetadata(id, List.of(
                new EntityData<>(DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(DURATION, EntityDataTypes.INT, ticks),
                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(0, height, 0)),
                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, new Vector3f(scale, scale, scale)))));
    }

    static void remove(Player player, int id) {
        send(player, new WrapperPlayServerDestroyEntities(id));
    }

    /**
     * Le paquet de la caméra porte aussi l'état du vol : chez un joueur qui peut voler, il pourrait le couper à l'instant où il
     * décolle. Sur Bedrock (pseudo en « . »), il changerait sa vraie vitesse.
     */
    static boolean canMoveCamera(Player player) {
        return !player.getAllowFlight() && !player.getName().startsWith(".");
    }

    /**
     * Resserre le champ de vision de « strength » pour cent (0 : le rend). Le client le déduit de la vitesse de marche qu'on lui
     * annonce ; sa vraie vitesse, un attribut du serveur, ne change pas.
     */
    static void camera(Player player, float strength) {
        float walk = player.getWalkSpeed() / 2;
        // champ = (vitesse / marche annoncée + 1) / 2
        float announced = strength <= 0 ? walk : walk / (1 - 2 * strength / 100);
        send(player, new WrapperPlayServerPlayerAbilities(player.getGameMode() == GameMode.CREATIVE || player.isInvulnerable(),
                player.isFlying(), player.getAllowFlight(), player.getGameMode() == GameMode.CREATIVE, player.getFlySpeed() / 2, announced));
    }

    private static void send(Player player, PacketWrapper<?> packet) {
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, packet);
        } catch (RuntimeException ignored) {
            // joueur en cours de déconnexion
        }
    }
}
