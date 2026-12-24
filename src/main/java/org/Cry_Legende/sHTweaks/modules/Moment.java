package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&').hexCharacter('#').hexColors().build();

    /** @param pitch NaN : la hauteur du moment, qui monte quand les trouvailles se suivent */
    record Note(int tick, Key sound, float volume, float pitch) {
    }

    record Burst(int tick, Particle particle, int count, double spread, double speed) {
    }

    /** @throws IllegalArgumentException ligne illisible, avec ce qui ne va pas */
    static Moment read(String name, ConfigurationSection s) {
        List<Note> notes = new ArrayList<>();
        for (String line : s.getStringList("notes")) {
            String[] x = words(line, 4);
            try {
                notes.add(new Note((int) number(x[0]), Key.key(x[1].toLowerCase(Locale.ROOT)), (float) number(x[2]),
                        x[3].equals("{hauteur}") ? Float.NaN : (float) number(x[3])));
            } catch (InvalidKeyException e) {
                throw new IllegalArgumentException("son « " + x[1] + " » illisible");
            }
        }
        List<Burst> bursts = new ArrayList<>();
        for (String line : s.getStringList("particules")) {
            String[] x = words(line, 5);
            bursts.add(new Burst((int) number(x[0]), particle(x[1]), (int) number(x[2]), number(x[3]), number(x[4])));
        }
        String[] camera = words(s.getString("camera", "0 0"), 2);
        return new Moment(name, List.copyOf(notes), List.copyOf(bursts), Math.clamp((float) number(camera[0]), 0, 15),
                Math.clamp((int) number(camera[1]), 0, 20), new TextTemplate(LEGACY.deserialize(s.getString("texte", ""))),
                (float) Math.clamp(s.getDouble("taille", 1.2), 0.2, 5), Math.clamp(s.getInt("duree", 20), 8, 100),
                Math.max(0, (long) (s.getDouble("repos-secondes") * 1000)));
    }

    private static Particle particle(String name) {
        Particle particle = Sounds.particle(name);
        // DUST prend la couleur de la trouvaille ; les autres particules à couleur ou à bloc n'ont rien à recevoir
        if (particle.getDataType() != Void.class && particle != Particle.DUST) {
            throw new IllegalArgumentException("la particule « " + name + " » demande un bloc ou une couleur, prenez-en une autre (DUST a la couleur du minerai)");
        }
        return particle;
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
