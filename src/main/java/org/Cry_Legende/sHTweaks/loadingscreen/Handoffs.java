package org.Cry_Legende.sHTweaks.loadingscreen;

import com.github.retrooper.packetevents.PacketEvents;
import org.Cry_Legende.sHTweaks.SHTweaks;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPong;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPing;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRespawn;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Level;

/**
 * A world change without loading screen, from the teleport event to the moment the client has its chunks.
 *
 * <ol>
 *   <li>The teleport event marks the player as pending when the change qualifies.</li>
 *   <li>The respawn packet that follows is dropped, so the client keeps playing without a loading screen. In its
 *       place the client is told to remove every entity it holds, as the new level it no longer builds would have
 *       done: without it, entities drawn by plugins with packets stay on screen in the new world.</li>
 *   <li>Right behind the position packet the client's gravity is cut and the server is told the client is loaded.</li>
 *   <li>Once the chunks around the player were sent, a ping is queued behind them. The pong proves the client read
 *       everything sent before the ping, chunks included, and the gravity is given back.</li>
 * </ol>
 */
final class Handoffs {

    enum Result { CONFIRMED, TIMEOUT, ABORTED }

    private record Pending(long nanos, String route) {
    }

    private static final long PENDING_NANOS = 1_000_000_000L;
    private static final int PING_BASE = 0x53480000;

    private final class Handoff {
        final UUID id;
        final User user;
        final String route;
        final long start = System.nanoTime();
        final AtomicBoolean done = new AtomicBoolean();
        volatile boolean positionSent;
        // True while the client's gravity must stay at zero
        volatile boolean gated;
        volatile int pingId = -1;
        // Only touched by the player's own thread
        int ticks;

        Handoff(UUID id, User user, String route) {
            this.id = id;
            this.user = user;
            this.route = route;
        }
    }

    private final SHTweaks plugin;
    private final ClientLoaded loaded;
    private final ClientEntities entities;
    private final NamespacedKey resyncKey;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Map<UUID, Handoff> active = new ConcurrentHashMap<>();
    private final Map<Integer, Handoff> pings = new ConcurrentHashMap<>();
    /** The sea level of the world each client really holds: the one of its last respawn packet that was not dropped. */
    private final Map<UUID, Integer> heldSeaLevels = new ConcurrentHashMap<>();
    /** The world changes that kept the loading screen because of the worlds themselves, with the reason and how many times. */
    private final Map<String, Integer> kept = new ConcurrentHashMap<>();
    private final AtomicInteger pingIds = new AtomicInteger();
    private final LongAdder handled = new LongAdder();
    private final LongAdder confirmed = new LongAdder();
    private final LongAdder timeouts = new LongAdder();
    private final LongAdder aborted = new LongAdder();
    private final Settings settings;

    Handoffs(SHTweaks plugin, ClientLoaded loaded, ClientEntities entities, Settings settings) {
        this.plugin = plugin;
        this.loaded = loaded;
        this.entities = entities;
        this.settings = settings;
        this.resyncKey = new NamespacedKey(plugin, "resync");
    }

    long handled() {
        return handled.sum();
    }

    long confirmed() {
        return confirmed.sum();
    }

    long timeouts() {
        return timeouts.sum();
    }

    long aborted() {
        return aborted.sum();
    }

    Map<String, Integer> kept() {
        return Map.copyOf(kept);
    }

    int activeCount() {
        return active.size();
    }

    // ---- Bukkit side ----

    void onTeleport(Player player, Location from, Location to) {
        World fromWorld = from.getWorld();
        World toWorld = to.getWorld();
        if (fromWorld == null || toWorld == null || fromWorld.equals(toWorld)) {
            return;
        }
        UUID id = player.getUniqueId();
        pending.remove(id);
        // A new world change ends the previous one, so a respawn packet sent for it is never rewritten
        Handoff previous = active.get(id);
        if (previous != null) {
            finish(previous, Result.ABORTED);
        }
        int held = heldSeaLevels.getOrDefault(id, fromWorld.getSeaLevel());
        if (eligible(player, fromWorld, toWorld, held)) {
            pending.put(id, new Pending(System.nanoTime(), fromWorld.getName() + " -> " + toWorld.getName()));
        } else {
            held = toWorld.getSeaLevel();
        }
        heldSeaLevels.put(id, held);
    }

    /** A respawn packet always goes through: the client holds this world again. */
    void onRespawn(Player player, World world) {
        forget(player.getUniqueId());
        heldSeaLevels.put(player.getUniqueId(), world.getSeaLevel());
    }

    void onQuit(UUID id) {
        forget(id);
        heldSeaLevels.remove(id);
    }

    /** Death, respawn or quit: nothing of what was prepared may touch the packets that follow. */
    void forget(UUID id) {
        pending.remove(id);
        Handoff handoff = active.get(id);
        if (handoff != null) {
            finish(handoff, Result.ABORTED);
        }
    }

    private boolean eligible(Player player, World from, World to, int heldSeaLevel) {
        Settings s = settings;
        if (!s.enabled() || loaded == null) {
            return false;
        }
        if (s.excludedWorlds().contains(from.getName()) || s.excludedWorlds().contains(to.getName())) {
            return false;
        }
        String name = player.getName();
        for (String prefix : s.excludedNamePrefixes()) {
            if (!prefix.isEmpty() && name.startsWith(prefix)) {
                return false;
            }
        }
        if (player.isDead() || player.isInsideVehicle()) {
            return false;
        }
        ClientVersion client = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
        if (client == null || client == ClientVersion.UNKNOWN || !client.isNewerThanOrEquals(s.minimumClient())) {
            return false;
        }
        String difference = WorldRules.difference(from, to, heldSeaLevel);
        if (difference != null) {
            kept.merge(from.getName() + " -> " + to.getName() + " : " + difference, 1, Integer::sum);
        }
        return difference == null;
    }

    // ---- Packet side ----

    void onRespawnPacket(PacketSendEvent event) {
        if (pending.isEmpty() || event.isCancelled()) {
            return;
        }
        UUID id = event.getUser().getUUID();
        Pending mark = id == null ? null : pending.remove(id);
        if (mark == null || System.nanoTime() - mark.nanos() > PENDING_NANOS) {
            return;
        }
        // A world change keeps all the player's data, a respawn after a death does not and must reach the client
        if (new WrapperPlayServerRespawn(event).getKeptData() != WrapperPlayServerRespawn.KEEP_ALL_DATA) {
            return;
        }
        event.setCancelled(true);
        // Written right where the respawn packet was: after the old world's packets, before the new world's
        int[] held = entities.takeAll(event.getUser());
        if (held.length > 0) {
            event.getUser().writePacketSilently(new WrapperPlayServerDestroyEntities(held));
        }
        Handoff handoff = new Handoff(id, event.getUser(), mark.route());
        Handoff previous = active.put(id, handoff);
        if (previous != null) {
            retire(previous);
        }
        handled.increment();
    }

    void onPositionPacket(PacketSendEvent event) {
        if (active.isEmpty()) {
            return;
        }
        UUID id = event.getUser().getUUID();
        Handoff handoff = id == null ? null : active.get(id);
        if (handoff == null || handoff.positionSent || handoff.done.get()) {
            return;
        }
        handoff.positionSent = true;
        handoff.gated = true;
        // Runs right after the position packet is written, so the client reads both before its next tick
        event.getTasksAfterSend().add(() -> begin(handoff));
    }

    /** While the gravity is cut, the server's own attribute updates must not give it back. */
    void onAttributesPacket(PacketSendEvent event) {
        if (active.isEmpty()) {
            return;
        }
        UUID id = event.getUser().getUUID();
        Handoff handoff = id == null ? null : active.get(id);
        if (handoff == null || !handoff.gated) {
            return;
        }
        WrapperPlayServerUpdateAttributes packet = new WrapperPlayServerUpdateAttributes(event);
        if (packet.getEntityId() != event.getUser().getEntityId()) {
            return;
        }
        boolean changed = false;
        for (WrapperPlayServerUpdateAttributes.Property property : packet.getProperties()) {
            if (Attributes.GRAVITY.equals(property.getAttribute())) {
                property.setValue(0.0D);
                property.setModifiers(new ArrayList<>());
                changed = true;
            }
        }
        if (changed) {
            event.markForReEncode(true);
        }
    }

    void onPong(PacketReceiveEvent event) {
        if (pings.isEmpty()) {
            return;
        }
        int pingId = new WrapperPlayClientPong(event).getId();
        Handoff handoff = pings.get(pingId);
        if (handoff == null || !handoff.id.equals(event.getUser().getUUID())) {
            return;
        }
        pings.remove(pingId, handoff);
        event.setCancelled(true);
        finish(handoff, Result.CONFIRMED);
    }

    // ---- Lifecycle of one handoff ----

    private void begin(Handoff handoff) {
        if (handoff.done.get()) {
            return;
        }
        Player player = Bukkit.getPlayer(handoff.id);
        if (player == null) {
            finish(handoff, Result.ABORTED);
            return;
        }
        List<WrapperPlayServerUpdateAttributes.Property> gravity = List.of(
            new WrapperPlayServerUpdateAttributes.Property(Attributes.GRAVITY, 0.0D, new ArrayList<>()));
        handoff.user.writePacketSilently(new WrapperPlayServerUpdateAttributes(player.getEntityId(), gravity));
        handoff.user.flushPackets();
        player.getScheduler().runAtFixedRate(plugin, task -> tick(handoff, player, task),
            () -> finish(handoff, Result.ABORTED), 1L, 1L);
        player.getScheduler().run(plugin, task -> markLoaded(player), null);
    }

    private void markLoaded(Player player) {
        try {
            loaded.mark(player);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "loadingscreen : le serveur n'a pas pu être prévenu que le client de " + player.getName() + " est prêt", e);
        }
    }

    private void tick(Handoff handoff, Player player, ScheduledTask task) {
        if (handoff.done.get()) {
            task.cancel();
            return;
        }
        Settings s = settings;
        if (++handoff.ticks > s.maxWaitTicks()) {
            task.cancel();
            finish(handoff, Result.TIMEOUT);
            return;
        }
        if (handoff.pingId < 0 && chunksSent(player, s.chunkRadius())) {
            int pingId = PING_BASE + (pingIds.incrementAndGet() & 0xFFFF);
            handoff.pingId = pingId;
            pings.put(pingId, handoff);
            // Queued behind the chunk packets: the answer comes only after the client read them
            handoff.user.sendPacketSilently(new WrapperPlayServerPing(pingId));
        }
    }

    private static boolean chunksSent(Player player, int radius) {
        Location location = player.getLocation();
        int chunkX = location.getBlockX() >> 4;
        int chunkZ = location.getBlockZ() >> 4;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (!player.isChunkSent(Chunk.getChunkKey(chunkX + dx, chunkZ + dz))) {
                    return false;
                }
            }
        }
        return true;
    }

    private void finish(Handoff handoff, Result result) {
        if (!end(handoff)) {
            return;
        }
        switch (result) {
            case CONFIRMED -> confirmed.increment();
            case TIMEOUT -> timeouts.increment();
            case ABORTED -> aborted.increment();
        }
        Player player = Bukkit.getPlayer(handoff.id);
        if (player != null && handoff.positionSent) {
            player.getScheduler().run(plugin, task -> resync(player), null);
        }
        if (settings.debug()) {
            String end = switch (result) {
                case CONFIRMED -> "arrivée confirmée";
                case TIMEOUT -> "délai dépassé";
                case ABORTED -> "interrompu";
            };
            plugin.getLogger().info("loadingscreen : " + handoff.user.getName() + ", " + handoff.route + ", " + end
                + " après " + (System.nanoTime() - handoff.start) / 1_000_000L + " ms");
        }
    }

    /** Drops a handoff replaced by a newer one; the newer one takes care of the gravity. */
    private void retire(Handoff handoff) {
        end(handoff);
    }

    private boolean end(Handoff handoff) {
        if (!handoff.done.compareAndSet(false, true)) {
            return false;
        }
        handoff.gated = false;
        active.remove(handoff.id, handoff);
        if (handoff.pingId >= 0) {
            pings.remove(handoff.pingId, handoff);
        }
        return true;
    }

    /**
     * Gives the gravity back by marking the attribute as changed: the server then sends its real value, base and
     * modifiers, to the client. Nothing is rebuilt here, so a modifier added by another plugin is kept.
     */
    private void resync(Player player) {
        AttributeInstance gravity = player.getAttribute(Attribute.GRAVITY);
        if (gravity == null) {
            return;
        }
        AttributeModifier touch = new AttributeModifier(resyncKey, 0.0D, AttributeModifier.Operation.ADD_NUMBER);
        gravity.removeModifier(resyncKey);
        gravity.addTransientModifier(touch);
        gravity.removeModifier(touch);
    }

    /** Plugin disabled: every client still waiting gets its gravity back at once. */
    void shutdown() {
        for (Handoff handoff : List.copyOf(active.values())) {
            if (end(handoff) && handoff.positionSent) {
                Player player = Bukkit.getPlayer(handoff.id);
                if (player != null) {
                    try {
                        resync(player);
                    } catch (RuntimeException e) {
                        plugin.getLogger().log(Level.WARNING, "loadingscreen : gravité non rendue à " + player.getName(), e);
                    }
                }
            }
        }
        pending.clear();
        pings.clear();
    }
}
