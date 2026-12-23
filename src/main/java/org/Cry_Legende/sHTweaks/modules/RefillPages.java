package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHInventoryPages.api.ISHInventoryPagesAPI;
import org.Cry_Legende.sHInventoryPages.api.PageTake;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.logging.Logger;

/**
 * Lien du module refill avec SHInventoryPages : une pile prise dans les autres pages du joueur quand la page portée n'a
 * plus l'objet, et le compte de ce qu'il en reste dans toutes ses pages. Seule classe qui référence SHInventoryPages : chargée seulement quand il est activé. L'API est relue à
 * chaque prise : un SHInventoryPages rechargé ne laisse aucune référence périmée.
 */
final class RefillPages {

    /** Première version de SHInventoryPages qui sait donner une pile de ses autres pages. */
    private static final int[] REQUIRED = {2, 5, 0};

    /** Pile prise dans une autre page, et la première page d'où elle vient. */
    record Taken(ItemStack item, int page) {
    }

    private RefillPages() {
    }

    /** Lien prêt, ou null (avec une ligne dans la console) si SHInventoryPages est trop ancien. */
    static RefillPages create(Plugin pages, Logger logger) {
        String version = pages.getPluginMeta().getVersion();
        if (older(version)) {
            logger.info("refill : SHInventoryPages " + version + " ne donne pas encore de pile de ses autres pages ("
                    + REQUIRED[0] + "." + REQUIRED[1] + "." + REQUIRED[2] + " requis) : recharge depuis la page portée seulement.");
            return null;
        }
        return new RefillPages();
    }

    private static boolean older(String version) {
        String[] parts = version.split("[^0-9]+");
        for (int i = 0; i < REQUIRED.length; i++) {
            int part = 0;
            if (i < parts.length && !parts[i].isEmpty()) {
                try {
                    part = Integer.parseInt(parts[i]);
                } catch (NumberFormatException e) {
                    return true;
                }
            }
            if (part != REQUIRED[i]) {
                return part < REQUIRED[i];
            }
        }
        return false;
    }

    /** Thread principal : au plus une pile de {@code wanted} retirée des autres pages, ou null. */
    Taken take(Player player, ItemStack wanted) {
        ISHInventoryPagesAPI api = Bukkit.getServicesManager().load(ISHInventoryPagesAPI.class);
        if (api == null) {
            return null;
        }
        PageTake take = api.takeFromStoredPages(player, wanted, wanted.getMaxStackSize());
        return take.isEmpty() ? null : new Taken(take.item(), take.page());
    }

    /**
     * Thread principal : exemplaires de {@code item} dans l'inventaire porté, la seconde main et toutes les autres pages
     * du joueur, ou -1 si SHInventoryPages ne répond plus.
     */
    int count(Player player, ItemStack item) {
        ISHInventoryPagesAPI api = Bukkit.getServicesManager().load(ISHInventoryPagesAPI.class);
        return api == null ? -1 : api.countItems(player, item);
    }
}
