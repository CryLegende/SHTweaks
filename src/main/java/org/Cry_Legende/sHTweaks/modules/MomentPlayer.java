package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Joue un {@link Moment} : tout de suite ce qui est au tick 0, le reste à son heure. Rien n'est envoyé entre deux moments, et tout
 * va au seul joueur concerné. Appelé depuis le fil du monde du joueur ; la suite part du fil principal.
 */
final class MomentPlayer {

    /** Recul du texte devant ce qui est touché, en blocs : un peu plus qu'un demi-bloc vu de coin. */
    private static final double IN_FRONT = 0.95;
    /** Écart au hasard sur le côté : deux textes qui se suivent ne se recouvrent pas. */
    private static final double SIDE = 0.6;

    private final Map<Integer, Queue<Runnable>> later = new ConcurrentHashMap<>();
    /** Sans PacketEvents : ni texte ni caméra, le reste marche. */
    private final boolean packets;

    MomentPlayer(boolean packets) {
        this.packets = packets;
    }

    /** Fil principal, à chaque tick. */
    void tick() {
        Queue<Runnable> due = later.remove(Bukkit.getCurrentTick());
        if (due != null) {
            due.forEach(Runnable::run);
        }
    }

    /** Arrêt du module : les textes affichés sont retirés, le champ de vision est rendu. */
    void flush() {
        later.values().forEach(due -> due.forEach(Runnable::run));
        later.clear();
    }

    private void at(Player player, int tick, Runnable action) {
        if (tick <= 0) {
            action.run();
            return;
        }
        later.computeIfAbsent(Bukkit.getCurrentTick() + tick, t -> new ConcurrentLinkedQueue<>()).add(() -> {
            if (player.isOnline()) {
                action.run();
            }
        });
    }

    /**
     * @param pitch hauteur des notes écrites « {hauteur} »
     * @param color couleur du texte et des particules DUST
     * @param name  ce qui a été trouvé
     */
    void play(Player player, Moment moment, Location where, double pitch, TextColor color, Component name) {
        for (Moment.Note note : moment.notes()) {
            float tone = (float) Math.clamp(Float.isNaN(note.pitch()) ? pitch : note.pitch(), 0.5, 2.0);
            at(player, note.tick(), () -> player.playSound(Sound.sound(note.sound(), Sound.Source.PLAYER, note.volume(), tone), Sound.Emitter.self()));
        }
        for (Moment.Burst burst : moment.bursts()) {
            Object data = burst.particle() == Particle.DUST ? new Particle.DustOptions(Color.fromRGB(color.value()), 1f) : null;
            at(player, burst.tick(), () -> player.spawnParticle(burst.particle(), where, burst.count(), burst.spread(), burst.spread(),
                    burst.spread(), burst.speed(), data));
        }
        if (!packets) {
            return;
        }
        if (moment.camera() > 0 && moment.cameraTicks() > 0 && MomentPackets.canMoveCamera(player)) {
            MomentPackets.camera(player, moment.camera());
            at(player, moment.cameraTicks(), () -> MomentPackets.camera(player, 0));
        }
        if (!moment.text().isEmpty()) {
            showText(player, moment, where, Component.text().color(color).append(moment.text().fill("nom", name, null, null)).build());
        }
    }

    /**
     * Le texte jaillit, se pose, monte un peu et s'efface, juste au-dessus du viseur : c'est là que le joueur regarde. Sa taille
     * suit la distance, il a donc toujours la même à l'écran.
     */
    private void showText(Player player, Moment moment, Location where, Component text) {
        Location eye = player.getEyeLocation();
        Vector look = eye.getDirection();
        double front = Math.clamp(eye.toVector().distance(where.toVector()) - IN_FRONT, 1, 3);
        float ratio = (float) (front / 3);
        double side = SIDE * ratio * (ThreadLocalRandom.current().nextDouble() - 0.5);
        double yaw = Math.toRadians(eye.getYaw());
        int id = MomentPackets.spawn(player, eye.getX() + look.getX() * front + Math.cos(yaw) * side, eye.getY() + look.getY() * front + 0.15 * ratio,
                eye.getZ() + look.getZ() * front + Math.sin(yaw) * side, text);
        float size = moment.size() * ratio;
        at(player, 1, () -> MomentPackets.glide(player, id, size * 1.25f, 0.35f * ratio, 3));
        at(player, 4, () -> MomentPackets.glide(player, id, size, 0.55f * ratio, moment.ticks() - 7));
        at(player, moment.ticks() - 3, () -> MomentPackets.glide(player, id, 0.05f, 0.7f * ratio, 3));
        at(player, moment.ticks() + 1, () -> MomentPackets.remove(player, id));
    }
}
