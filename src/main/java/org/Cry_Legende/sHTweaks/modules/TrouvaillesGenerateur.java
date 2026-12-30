package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHGenerator.GenerateurMineEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/** Le bloc générateur de SHGenerator, cassé par un joueur : la chance est celle qu'avait ce bloc d'en sortir. */
final class TrouvaillesGenerateur implements Listener {

    private final TrouvaillesModule module;

    TrouvaillesGenerateur(TrouvaillesModule module) {
        this.module = module;
    }

    @EventHandler
    public void onMine(GenerateurMineEvent event) {
        if (event.getChance() > 0) {
            module.mined(event.getPlayer(), event.getBloc(), event.getChance());
        }
    }
}
