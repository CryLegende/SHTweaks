package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le fichier livré, et le moment qui répond à chaque minerai des générateurs d'Opale. */
class TrouvaillesTest {

    private static YamlConfiguration shipped() throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(new File("src/main/resources/modules/trouvailles.yml"));
        return yaml;
    }

    /** Les seuils du fichier, avec des moments réduits à leur nom : les sons et les particules demandent un serveur. */
    private static List<TrouvaillesModule.Step> steps(YamlConfiguration yaml) {
        List<TrouvaillesModule.Step> steps = new ArrayList<>();
        for (String line : yaml.getStringList("seuils")) {
            String[] x = line.split(" ");
            steps.add(new TrouvaillesModule.Step(Moment.number(x[0]), new Moment(x[1], List.of(), List.of(), 0, 0, null, 1, 20, 0)));
        }
        return steps;
    }

    private static String moment(List<TrouvaillesModule.Step> steps, double chance) {
        TrouvaillesModule.Step step = TrouvaillesModule.step(steps, chance);
        return step == null ? null : step.moment().name();
    }

    @Test
    void laReponseSuitLaVraieChance() throws Exception {
        List<TrouvaillesModule.Step> steps = steps(shipped());
        assertEquals("leger", moment(steps, 7), "charbon du générateur à lave");
        assertEquals("petit", moment(steps, 3), "fer du générateur à lave, charbon du bloc générateur");
        assertEquals("moyen", moment(steps, 1), "or, et fer du premier niveau");
        assertEquals("grand", moment(steps, 0.3), "cuivre");
        assertEquals("grand", moment(steps, 0.1), "diamant");
        assertEquals("grand", moment(steps, 0.08), "objet caché d'une récolte");
        assertNull(moment(steps, 20), "charbon d'un générateur temporaire de minerais : un bloc sur cinq, rien");
        assertNull(moment(steps, 75), "pierre");
    }

    @Test
    void chaqueSeuilNommeUnMomentDuFichier() throws Exception {
        YamlConfiguration yaml = shipped();
        Set<String> moments = yaml.getConfigurationSection("moments").getKeys(false);
        List<String> lines = yaml.getStringList("seuils");
        assertEquals(moments.size(), lines.size());
        lines.forEach(line -> assertTrue(moments.contains(line.split(" ")[1]), line));
    }

    @Test
    void lesLignesDesMomentsOntLaBonneForme() throws Exception {
        Pattern note = Pattern.compile("\\d+ [a-z_.]+ [\\d.]+ (\\{hauteur}|[\\d.]+)");
        Pattern burst = Pattern.compile("\\d+ [A-Z_]+ \\d+ [\\d.]+ [\\d.]+");
        ConfigurationSection moments = shipped().getConfigurationSection("moments");
        for (String name : moments.getKeys(false)) {
            moments.getStringList(name + ".notes").forEach(line -> assertTrue(note.matcher(line).matches(), name + " : " + line));
            moments.getStringList(name + ".particules").forEach(line -> assertTrue(burst.matcher(line).matches(), name + " : " + line));
            assertTrue(moments.getString(name + ".texte", "{nom}").contains("{nom}"), name);
        }
    }

    @Test
    void chaqueBlocAUneCouleur() throws Exception {
        ConfigurationSection blocks = shipped().getConfigurationSection("blocs");
        for (String name : blocks.getKeys(false)) {
            assertTrue(blocks.getString(name).matches("#[0-9A-F]{6}"), name);
        }
    }

    @Test
    void lesReponsesSEspacentQuandLesMineraisSEnchainent() {
        assertTrue(TrouvaillesModule.tooSoon(900, 1000, 0));
        assertFalse(TrouvaillesModule.tooSoon(1100, 1000, 0));
        assertTrue(TrouvaillesModule.tooSoon(1100, 1000, 3));
        assertFalse(TrouvaillesModule.tooSoon(0, 0, 7), "un moment sans repos répond toujours");
        // un mur de générateurs qui sort du fer à chaque coup : combien de réponses en une minute
        int answers = 0;
        int streak = 0;
        long last = -60_000;
        for (long now = 0; now < 60_000; now += 100) {
            if (!TrouvaillesModule.tooSoon(now - last, 1000, streak)) {
                streak = now - last <= 12_000 ? Math.min(streak + 1, 7) : 0;
                last = now;
                answers++;
            }
        }
        assertTrue(answers <= 12, answers + " réponses par minute");
    }

    @Test
    void laNoteMonteDUnTonParTrouvaille() {
        assertEquals(1, TrouvaillesModule.pitch(0));
        assertEquals(1.5, TrouvaillesModule.pitch(3) + 0.0858, 0.001);
        assertEquals(2, TrouvaillesModule.pitch(6), 1e-9);
    }
}
