package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;

import java.util.ArrayList;
import java.util.List;

/**
 * Un message de messages.yml découpé une fois : ses {variables} reçoivent ensuite un composant (le nom d'un objet, que le jeu
 * du joueur traduit) ou un texte, dans la couleur où elles sont écrites, sans relire le message ni y chercher de motif à
 * chaque envoi. Une valeur n'est jamais lue comme des codes couleur.
 */
final class TextTemplate {

    /** Un morceau de même style : du texte, ou une variable (son nom sans accolades). */
    private record Run(String text, String variable, Style style) {
    }

    private final List<Run> runs = new ArrayList<>();

    /** @param message le message mis en forme, ses {variables} encore écrites telles quelles */
    TextTemplate(Component message) {
        split(message, Style.empty());
    }

    private void split(Component part, Style parent) {
        Style style = part.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (part instanceof TextComponent text) {
            String content = text.content();
            int from = 0;
            for (int open = content.indexOf('{'); open >= 0; open = content.indexOf('{', open + 1)) {
                int close = content.indexOf('}', open);
                if (close < 0) {
                    break;
                }
                add(content.substring(from, open), style);
                runs.add(new Run(null, content.substring(open + 1, close), style));
                from = close + 1;
                open = close;
            }
            add(content.substring(from), style);
        }
        for (Component child : part.children()) {
            split(child, style);
        }
    }

    private void add(String text, Style style) {
        if (!text.isEmpty()) {
            runs.add(new Run(text, null, style));
        }
    }

    /** Vrai si le message est vide : rien à envoyer. */
    boolean isEmpty() {
        return runs.isEmpty();
    }

    /** Le message, chaque {nom} remplacé par sa valeur ; une variable sans valeur reste écrite. */
    Component fill(String firstName, Component firstValue, String secondName, Component secondValue) {
        TextComponent.Builder out = Component.text();
        for (Run run : runs) {
            if (run.variable() == null) {
                out.append(Component.text(run.text(), run.style()));
                continue;
            }
            Component value = run.variable().equals(firstName) ? firstValue : run.variable().equals(secondName) ? secondValue : null;
            // Le style de la valeur passe devant celui du message : un nom déjà coloré garde ses couleurs
            out.append(value == null ? Component.text("{" + run.variable() + "}", run.style())
                    : value.style(value.style().merge(run.style(), Style.Merge.Strategy.IF_ABSENT_ON_TARGET)));
        }
        return out.build();
    }

    /** Nombre avec une espace entre les milliers (1 240), comme le reste du serveur. */
    static String grouped(int value) {
        String digits = Integer.toString(value);
        if (value > -1000 && value < 1000) {
            return digits;
        }
        StringBuilder out = new StringBuilder(digits.length() + 4);
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0 && digits.charAt(i - 1) != '-') {
                out.append(' ');
            }
            out.append(digits.charAt(i));
        }
        return out.toString();
    }
}
