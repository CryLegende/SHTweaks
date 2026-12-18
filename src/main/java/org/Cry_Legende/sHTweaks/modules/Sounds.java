package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.NomsJeu;
import org.bukkit.Particle;
import org.bukkit.Sound;

/** Lecture des sons des fichiers des modules. */
final class Sounds {

    private Sounds() {
    }

    /** Pas de son voulu : nom vide ou « none ». */
    static boolean silent(String raw) {
        return raw == null || raw.isBlank() || raw.trim().equalsIgnoreCase("none");
    }

    /** Son lu en config : ancien nom (ENTITY_PLAYER_LEVELUP) ou clé (minecraft:entity.player.levelup), null si inconnu. */
    static Sound sound(String raw) {
        if (silent(raw)) return null;
        return NomsJeu.son(raw, null, null);
    }

    /**
     * Particule lue en config : identifiant (minecraft:smoke, smoke) ou ancien nom (SMOKE).
     *
     * @throws IllegalArgumentException si le jeu ne la connaît pas
     */
    static Particle particle(String raw) {
        Particle particle = NomsJeu.particule(raw, null, null);
        if (particle == null) {
            throw new IllegalArgumentException(raw);
        }
        return particle;
    }
}
