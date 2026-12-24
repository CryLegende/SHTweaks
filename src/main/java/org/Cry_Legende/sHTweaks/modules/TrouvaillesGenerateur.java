package org.Cry_Legende.sHTweaks.modules;

import me.kafein.elitegenerator.EliteGenerator;
import me.kafein.elitegenerator.event.GeneratorBreakEvent;
import me.kafein.elitegenerator.generator.Generator;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

/** Le bloc générateur d'EliteGenerator : la chance est celle du bloc à son niveau, ou dans son générateur temporaire. */
final class TrouvaillesGenerateur implements Listener {

    private final TrouvaillesModule module;
    private final EliteGenerator generators = JavaPlugin.getPlugin(EliteGenerator.class);

    TrouvaillesGenerateur(TrouvaillesModule module) {
        this.module = module;
    }

    /** Pas de joueur : casse automatique, personne n'a rien trouvé. */
    @EventHandler
    public void onBreak(GeneratorBreakEvent event) {
        if (event.getPlayer() == null) {
            return;
        }
        Generator generator = event.getGenerator();
        double chance = generators.settings().tableFor(generator.level(), generator.boost()).chanceOf(event.getBlock().getType());
        if (chance > 0) {
            module.mined(event.getPlayer(), event.getBlock(), chance);
        }
    }
}
