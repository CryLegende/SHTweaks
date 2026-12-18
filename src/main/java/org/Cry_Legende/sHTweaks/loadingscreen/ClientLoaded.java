package org.Cry_Legende.sHTweaks.loadingscreen;

import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Tells the server that a player's client finished loading, what the client itself does when its loading screen
 * closes. After a world change the server ignores the player's movement and actions until then (or for 3 seconds).
 * Without the respawn packet the client never sends it, so it is delivered here, as if it came from the client.
 */
final class ClientLoaded {

    private final Method getHandle;
    private final Field connection;
    private final Method accept;
    private final Object packet;

    private ClientLoaded(Method getHandle, Field connection, Method accept, Object packet) {
        this.getHandle = getHandle;
        this.connection = connection;
        this.accept = accept;
        this.packet = packet;
    }

    static ClientLoaded create() throws ReflectiveOperationException {
        Class<?> craftPlayer = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer");
        Class<?> packetClass = Class.forName("net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket");
        Constructor<?> constructor = packetClass.getDeclaredConstructor();
        Method getHandle = craftPlayer.getMethod("getHandle");
        Field connection = getHandle.getReturnType().getField("connection");
        Method accept = connection.getType().getMethod("handleAcceptPlayerLoad", packetClass);
        return new ClientLoaded(getHandle, connection, accept, constructor.newInstance());
    }

    /** Runs the server-side handling of the packet; call it from the player's own thread. */
    void mark(Player player) throws ReflectiveOperationException {
        accept.invoke(connection.get(getHandle.invoke(player)), packet);
    }
}
