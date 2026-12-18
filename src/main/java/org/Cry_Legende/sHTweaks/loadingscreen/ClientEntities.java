package org.Cry_Legende.sHTweaks.loadingscreen;

import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * The entities each client holds, read from the spawn and remove packets it is sent.
 *
 * <p>A real world change makes the client build a new level, which drops every entity it had. That respawn packet
 * is dropped by this plugin, so the client would keep them all. The server removes the entities it tracks itself,
 * but the ones that plugins draw with packets only (decorations, holograms, models) would stay on screen in the new
 * world, frozen where they were in the old one. Removing everything listed here does what the new level did.</p>
 *
 * <p>Only the entity id is read, straight from the packet, so no wrapper of another plugin is replaced.</p>
 */
final class ClientEntities {

    private static final int[] NONE = new int[0];
    // A client never holds that many entities; past it the packets are not read any more for that player
    private static final int LIMIT = 65_536;

    private final Map<User, IntOpenHashSet> known = new ConcurrentHashMap<>();
    private final LongAdder removed = new LongAdder();

    long removed() {
        return removed.sum();
    }

    void onSpawn(PacketSendEvent event) {
        int id = firstVarInt(event);
        if (id == Integer.MIN_VALUE) {
            return;
        }
        IntOpenHashSet ids = known.computeIfAbsent(event.getUser(), user -> new IntOpenHashSet());
        synchronized (ids) {
            if (ids.size() < LIMIT) {
                ids.add(id);
            }
        }
    }

    void onDestroy(PacketSendEvent event) {
        IntOpenHashSet ids = known.get(event.getUser());
        if (ids == null) {
            return;
        }
        int[] gone = destroyed(event);
        synchronized (ids) {
            for (int id : gone) {
                ids.remove(id);
            }
        }
    }

    /** Every entity the client holds, except itself; the list starts empty again for the new world. */
    int[] takeAll(User user) {
        IntOpenHashSet ids = known.get(user);
        if (ids == null) {
            return NONE;
        }
        int[] all;
        synchronized (ids) {
            ids.remove(user.getEntityId());
            all = ids.toIntArray();
            ids.clear();
            ids.trim();
        }
        removed.add(all.length);
        return all;
    }

    void forget(User user) {
        known.remove(user);
    }

    /** The entity id is the packet's first field; another plugin's wrapper, if any, holds the final value. */
    private static int firstVarInt(PacketSendEvent event) {
        PacketWrapper<?> last = event.getLastUsedWrapper();
        if (last != null) {
            return switch (last) {
                case com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity w -> w.getEntityId();
                case com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnLivingEntity w -> w.getEntityId();
                case com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPlayer w -> w.getEntityId();
                case com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPainting w -> w.getEntityId();
                case com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnExperienceOrb w -> w.getEntityId();
                default -> Integer.MIN_VALUE;
            };
        }
        Object buffer = event.getByteBuf();
        int start = ByteBufHelper.readerIndex(buffer);
        try {
            return ByteBufHelper.readVarInt(buffer);
        } catch (RuntimeException e) {
            return Integer.MIN_VALUE;
        } finally {
            ByteBufHelper.readerIndex(buffer, start);
        }
    }

    private static int[] destroyed(PacketSendEvent event) {
        if (event.getLastUsedWrapper() instanceof WrapperPlayServerDestroyEntities w) {
            return w.getEntityIds();
        }
        if (event.getLastUsedWrapper() != null) {
            return NONE;
        }
        Object buffer = event.getByteBuf();
        int start = ByteBufHelper.readerIndex(buffer);
        try {
            int count = ByteBufHelper.readVarInt(buffer);
            if (count < 0 || count > ByteBufHelper.readableBytes(buffer)) {
                return NONE;
            }
            int[] ids = new int[count];
            for (int i = 0; i < count; i++) {
                ids[i] = ByteBufHelper.readVarInt(buffer);
            }
            return ids;
        } catch (RuntimeException e) {
            return NONE;
        } finally {
            ByteBufHelper.readerIndex(buffer, start);
        }
    }
}
