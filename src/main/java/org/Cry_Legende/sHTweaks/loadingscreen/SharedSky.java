package org.Cry_Legende.sHTweaks.loadingscreen;

import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerJoinGame;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRespawn;

/**
 * Shows every world to the client as the same kind of world, so that any of them can replace another without a loading
 * screen.
 *
 * <p>A client only learns the nature of a world, flat or not, and its sea level from the packet that builds it. Up to
 * 26.3 it draws a black void below y 63 unless the world is flat, and the sea level decides where rain turns to snow.
 * A client that entered on an island would have to load the flat mini-games world once to look right in it. It is told
 * at login, and by every respawn packet that goes through, that the world is flat with its sea at the usual height:
 * nothing is left to correct afterwards.</p>
 */
final class SharedSky {

    /** The sea level of the game's normal worlds. */
    private static final int SEA_LEVEL = 63;

    private SharedSky() {
    }

    static void onJoin(PacketSendEvent event) {
        fresh(event);
        WrapperPlayServerJoinGame packet = new WrapperPlayServerJoinGame(event);
        if (known(event) && !(packet.isFlat() && packet.getSeaLevel() == SEA_LEVEL)) {
            packet.setFlat(true);
            packet.setSeaLevel(SEA_LEVEL);
            event.markForReEncode(true);
        }
    }

    static void onRespawn(PacketSendEvent event) {
        fresh(event);
        WrapperPlayServerRespawn packet = new WrapperPlayServerRespawn(event);
        if (known(event) && !(packet.isWorldFlat() && packet.getSeaLevel() == SEA_LEVEL)) {
            packet.setWorldFlat(true);
            packet.setSeaLevel(SEA_LEVEL);
            event.markForReEncode(true);
        }
    }

    /** Another listener may have read the packet already; unless it changed something, it is read again, from the bytes. */
    private static void fresh(PacketSendEvent event) {
        if (!event.needsReEncode()) {
            event.setLastUsedWrapper(null);
        }
    }

    /**
     * Bytes left after the read mean that packetevents does not know this version of the packet. It must then leave as
     * the server wrote it: a login packet rewritten wrong keeps everybody out.
     */
    private static boolean known(PacketSendEvent event) {
        return event.needsReEncode() || ByteBufHelper.readableBytes(event.getByteBuf()) == 0;
    }
}
