package org.Cry_Legende.sHTweaks.modules;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.Cry_Legende.socle.Numeros;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;

import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/**
 * Les textes flottants « +X SHCoins » du module mobmoney : des text displays qui n'existent que chez le joueur qui
 * gagne l'argent (paquets PacketEvents).
 * <p>
 * Le serveur ne tient aucune entité : rien n'est tické, suivi ni sauvé avec un chunk, rien ne reste quand un chunk se
 * décharge ou que le serveur s'arrête. Chaque texte coûte un paquet d'apparition, un de métadonnées et un de
 * téléportation, envoyés ensemble (le client le fait monter tout seul, par l'interpolation de position des displays),
 * puis un paquet de destruction, tous pour ce seul joueur. Tant qu'un texte est affiché, les montants suivants s'y
 * ajoutent au lieu d'en faire apparaître un autre. Une tâche ne tourne que pendant qu'un texte est affiché.
 * <p>
 * L'argent se gagne sur le fil du monde du joueur (mondes en parallèle), la tâche tourne sur le fil principal : les
 * textes d'un joueur ne changent que dans un {@code compute} atomique de la table, un texte ne peut donc pas se
 * perdre avant son paquet de destruction (un texte perdu resterait figé en l'air chez ce joueur).
 * <p>
 * Cette classe est la seule à toucher PacketEvents : le module ne la charge que si le plugin est là.
 */
final class MobMoneyTexts implements Listener {

    // Métadonnées des displays et des text displays (protocole 26.x, traduit par ViaBackwards pour les clients plus anciens)
    private static final int POS_ROT_DURATION = Numeros.DUREE_DEPLACEMENT;
    private static final int BILLBOARD = Numeros.FACE_AU_JOUEUR;
    private static final int BRIGHTNESS = Numeros.LUMIERE;
    private static final int TEXT = Numeros.TEXTE;
    private static final int TEXT_FLAGS = Numeros.STYLE_TEXTE;

    private static final byte BILLBOARD_CENTER = 3;
    /** Pleine lumière de bloc et de ciel : aussi lisible qu'un nom de joueur, même dans le noir. */
    private static final int FULL_BRIGHT = (15 << 4) | (15 << 20);
    /** Visible à travers les blocs, comme un nom de joueur. */
    private static final byte SEE_THROUGH = 0x02;
    /** Montée par tick de l'ancien porte-armure mobile, gardée pour le même rendu. */
    private static final double RISE_PER_TICK = 0.1;
    /** Plus longue interpolation de position qu'un client accepte, en ticks. */
    private static final int MAX_MOVE_TICKS = 59;

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&').hexColors().build();
    private static final Vector3d NO_VELOCITY = new Vector3d(0, 0, 0);

    /** Réglages d'affichage, relus à chaque texte. */
    interface Settings {
        boolean combine();
        boolean rise();
        int durationTicks();
        double height();
        double distance();
    }

    private final Plugin plugin;
    private final Settings settings;
    private final Function<Double, String> format;
    private final Map<UUID, Deque<Shown>> shown = new ConcurrentHashMap<>();
    private BukkitTask task;
    private volatile long tick;

    private static final class Shown {
        final int id = SpigotReflectionUtil.generateEntityId();
        final UUID uuid = UUID.randomUUID();
        double amount;
        long removeAt;
    }

    /**
     * @param format le texte montré pour un total (codes couleur &)
     */
    MobMoneyTexts(Plugin plugin, Settings settings, Function<Double, String> format) {
        this.plugin = plugin;
        this.settings = settings;
        this.format = format;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    /** Montre le montant au joueur, devant lui, ou l'ajoute au texte qu'il voit encore. */
    void show(Player player, double amount) {
        int duration = Math.max(1, settings.durationTicks());
        Location at = frontOf(player);
        shown.compute(player.getUniqueId(), (uuid, texts) -> {
            Deque<Shown> list = texts == null ? new ArrayDeque<>() : texts;
            show(player, list, amount, at, duration);
            return list;
        });
        startTask();
    }

    private void show(Player player, Deque<Shown> texts, double amount, Location at, int duration) {
        long tick = this.tick;
        Shown last = texts.peekLast();
        List<PacketWrapper<?>> packets = new ArrayList<>(6);
        if (settings.combine() && last != null && last.removeAt > tick) {
            last.amount += amount;
            // nouveau total, aussitôt devant le joueur, puis il remonte
            packets.add(new WrapperPlayServerEntityMetadata(last.id, List.of(
                    new EntityData<>(TEXT, EntityDataTypes.ADV_COMPONENT, text(last.amount)),
                    new EntityData<>(POS_ROT_DURATION, EntityDataTypes.INT, 0))));
            packets.add(new WrapperPlayServerEntityTeleport(last.id, position(at), 0f, 0f, false));
            rise(packets, last.id, at, duration);
            last.removeAt = tick + duration;
        } else {
            Shown text = new Shown();
            text.amount = amount;
            text.removeAt = tick + duration;
            packets.add(new WrapperPlayServerSpawnEntity(text.id, Optional.of(text.uuid), EntityTypes.TEXT_DISPLAY,
                    position(at), 0f, 0f, 0f, 0, Optional.of(NO_VELOCITY)));
            packets.add(new WrapperPlayServerEntityMetadata(text.id, List.of(
                    new EntityData<>(BILLBOARD, EntityDataTypes.BYTE, BILLBOARD_CENTER),
                    new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, FULL_BRIGHT),
                    new EntityData<>(TEXT, EntityDataTypes.ADV_COMPONENT, text(amount)),
                    new EntityData<>(TEXT_FLAGS, EntityDataTypes.BYTE, SEE_THROUGH))));
            rise(packets, text.id, at, duration);
            texts.addLast(text);
        }
        send(player, packets);
    }

    private synchronized void startTask() {
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
    }

    /** Le client fait monter le texte tout seul pendant tout son affichage (59 ticks au plus). */
    private void rise(List<PacketWrapper<?>> packets, int id, Location at, int duration) {
        if (!settings.rise()) {
            return;
        }
        int ticks = Math.min(duration, MAX_MOVE_TICKS);
        packets.add(new WrapperPlayServerEntityMetadata(id, List.of(new EntityData<>(POS_ROT_DURATION, EntityDataTypes.INT, ticks))));
        packets.add(new WrapperPlayServerEntityTeleport(id, new Vector3d(at.getX(), at.getY() + RISE_PER_TICK * ticks, at.getZ()),
                0f, 0f, false));
    }

    private void tick() {
        long now = ++tick;
        for (UUID uuid : shown.keySet()) {
            shown.computeIfPresent(uuid, (key, texts) -> {
                Player player = Bukkit.getPlayer(key);
                if (player == null) {
                    return null;
                }
                for (Iterator<Shown> it = texts.iterator(); it.hasNext(); ) {
                    Shown text = it.next();
                    if (text.removeAt <= now) {
                        it.remove();
                        send(player, List.of(new WrapperPlayServerDestroyEntities(text.id)));
                    }
                }
                return texts.isEmpty() ? null : texts;
            });
        }
        synchronized (this) {
            if (shown.isEmpty() && task != null) {
                task.cancel();
                task = null;
            }
        }
    }

    /** Retire les textes du joueur chez lui, puis les oublie. */
    private void drop(UUID uuid) {
        shown.computeIfPresent(uuid, (key, texts) -> {
            Player player = Bukkit.getPlayer(key);
            if (player != null && !texts.isEmpty()) {
                send(player, List.of(new WrapperPlayServerDestroyEntities(texts.stream().mapToInt(text -> text.id).toArray())));
            }
            return null;
        });
    }

    /** Retire tous les textes chez les clients (module coupé). */
    void clear() {
        for (UUID uuid : shown.keySet()) {
            drop(uuid);
        }
        synchronized (this) {
            if (task != null) {
                task.cancel();
                task = null;
            }
        }
        HandlerList.unregisterAll(this);
    }

    /** Parti : rien à envoyer. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        shown.remove(event.getPlayer().getUniqueId());
    }

    /** Le client a abandonné ses entités avec l'ancien monde ; la destruction ne coûte rien et ne laisse rien au hasard. */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        drop(event.getPlayer().getUniqueId());
    }

    /** Devant le joueur, à la distance et à la hauteur réglées. */
    private Location frontOf(Player player) {
        Location at = player.getLocation();
        Vector direction = at.getDirection();
        direction.setY(settings.height());
        return at.add(direction.multiply(settings.distance()));
    }

    private Component text(double amount) {
        return LEGACY.deserialize(format.apply(amount));
    }

    private static Vector3d position(Location at) {
        return new Vector3d(at.getX(), at.getY(), at.getZ());
    }

    private static void send(Player player, List<PacketWrapper<?>> packets) {
        for (PacketWrapper<?> packet : packets) {
            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, packet);
        }
    }
}
