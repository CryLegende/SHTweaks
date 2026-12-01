package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHInventoryPages.api.ISHInventoryPagesAPI;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.function.IntConsumer;

/**
 * Lien du module condense avec SHInventoryPages : chaque autre page du joueur est posée comme inventaire porté le temps
 * de la compacter. Seule classe du module qui référence SHInventoryPages. L'API est relue à chaque appel : un
 * SHInventoryPages rechargé ne laisse aucune référence périmée.
 */
final class CondensePages {

    /** Où en sont les pages d'un joueur. */
    enum State {
        /** Chargées et ouvertes : on peut les compacter. */
        READY,
        /** Pas encore chargées (connexion, changement de serveur). */
        LOADING,
        /** Fermées : monde interdit, parcours, arène ; l'inventaire porté appartient à un autre plugin. */
        CLOSED
    }

    private CondensePages() {
    }

    static State state(Player player) {
        ISHInventoryPagesAPI api = api();
        if (api == null) {
            return State.CLOSED;
        }
        if (!api.isLoaded(player)) {
            return State.LOADING;
        }
        return api.arePagesOpen(player) ? State.READY : State.CLOSED;
    }

    /** Thread principal : {@code action} sur chaque autre page non vide du joueur ; nombre de pages traitées. */
    static int apply(Player player, String operation, IntConsumer action) {
        ISHInventoryPagesAPI api = api();
        return api == null ? 0 : api.applyToStoredPages(player, operation, action);
    }

    private static ISHInventoryPagesAPI api() {
        return Bukkit.getServicesManager().load(ISHInventoryPagesAPI.class);
    }
}
