package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.key.Key;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Une réponse du jeu, lue dans modules/trouvailles.yml : des notes, des particules, un coup de caméra et un texte au-dessus du
 * viseur.
 *
 * @param text       le texte, avec sa variable {nom} ; vide : pas de texte
 * @param size       taille du texte à trois blocs ; il garde la même à l'écran de près ou de loin
 * @param ticks      temps où le texte reste, en ticks
 * @param restMillis temps où ce moment se tait après une autre trouvaille du même joueur
 */
record Moment(String name, List<Note> notes, List<Burst> bursts, float camera, int cameraTicks, TextTemplate text, float size,
              int ticks, long restMillis) {

    /** @param pitch NaN : la hauteur du moment, qui monte quand les trouvailles se suivent */
    record Note(int tick, Key sound, float volume, float pitch) {
    }

    record Burst(int tick, Particle particle, int count, double spread, double speed) {
    }

    /**
     * @param warn reçoit chaque son ou particule que le jeu ne connaît pas : sa ligne est laissée de côté, le reste du moment joue
     * @throws IllegalArgumentException ligne illisible, avec ce qui ne va pas
     */
    static Moment read(String name, ConfigurationSection s, Consumer<String> warn) {
        List<Note> notes = new ArrayList<>();
        for (String line : s.getStringList("notes")) {
            String[] x = words(line, 4);
            Sound sound = NomsJeu.son(x[1], null, null);
            if (sound == null) {
                warn.accept("son « " + x[1] + " » inconnu, note ignorée.");
                continue;
            }
            notes.add(new Note((int) number(x[0]), Registry.SOUND_EVENT.getKeyOrThrow(sound), (float) number(x[2]),
                    x[3].equals("{hauteur}") ? Float.NaN : (float) number(x[3])));
        }
        List<Burst> bursts = new ArrayList<>();
        for (String line : s.getStringList("particules")) {
            String[] x = words(line, 5);
            Particle particle = NomsJeu.particule(x[1], null, null);
            // DUST prend la couleur de la trouvaille ; les autres particules à couleur ou à bloc n'ont rien à recevoir
            if (particle == null || particle.getDataType() != Void.class && particle != Particle.DUST) {
                warn.accept("particule « " + x[1] + " » " + (particle == null ? "inconnue"
                        : "qui demande un bloc ou une couleur (DUST a celle du minerai)") + ", ligne ignorée.");
                continue;
            }
            bursts.add(new Burst((int) number(x[0]), particle, (int) number(x[2]), number(x[3]), number(x[4])));
        }
        String[] camera = words(s.getString("camera", "0 0"), 2);
        return new Moment(name, List.copyOf(notes), List.copyOf(bursts), Math.clamp((float) number(camera[0]), 0, 15),
                Math.clamp((int) number(camera[1]), 0, 20), new TextTemplate(Couleurs.composant(s.getString("texte", ""))),
                (float) Math.clamp(s.getDouble("taille", 1.2), 0.2, 5), Math.clamp(s.getInt("duree", 20), 8, 100),
                Math.max(0, (long) (s.getDouble("repos-secondes") * 1000)));
    }

    private static String[] words(String line, int n) {
        String[] x = line.trim().split("\\s+");
        if (x.length != n) {
            throw new IllegalArgumentException(n + " mots attendus dans « " + line + " »");
        }
        return x;
    }

    static double number(String text) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("nombre attendu à la place de « " + text + " »");
        }
    }
}
