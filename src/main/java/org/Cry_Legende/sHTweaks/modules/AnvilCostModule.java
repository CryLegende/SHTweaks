package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.Repairable;
import org.bukkit.inventory.view.AnvilView;

/**
 * Une opération d'enclume (réparer, combiner, renommer) ne coûte jamais plus de max-cost niveaux et n'est jamais
 * « Trop cher ! ». Le jeu vide le résultat avant que les plugins ne le voient quand le coût atteint 40 : la limite
 * de l'enclume est levée dès son ouverture, puis le coût calculé est ramené à max-cost. Le travail déjà fait gardé sur
 * l'objet (qui double à chaque passage) est lui aussi ramené à max-cost : sans ça, il finirait par déborder et l'objet
 * redeviendrait « Trop cher ! » pour toujours.
 */
public final class AnvilCostModule extends Module {

    private int maxCost;

    @Override
    protected void load(ConfigurationSection config) {
        maxCost = config.getInt("max-cost", 39);
        if (maxCost < 1) {
            plugin.getLogger().warning(path("max-cost") + " : au moins 1 niveau, 39 utilisé.");
            maxCost = 39;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getView() instanceof AnvilView anvil) {
            anvil.setMaximumRepairCost(Integer.MAX_VALUE);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepare(PrepareAnvilEvent event) {
        AnvilView anvil = event.getView();
        // Enclume ouverte avant le démarrage du module : la limite est levée pour les calculs suivants
        if (anvil.getMaximumRepairCost() != Integer.MAX_VALUE) {
            anvil.setMaximumRepairCost(Integer.MAX_VALUE);
        }
        ItemStack result = event.getResult();
        if (result == null || result.isEmpty()) {
            return;
        }
        if (anvil.getRepairCost() > maxCost) {
            anvil.setRepairCost(maxCost);
        }
        ItemMeta meta = result.getItemMeta();
        if (meta instanceof Repairable repairable && repairable.getRepairCost() > maxCost) {
            repairable.setRepairCost(maxCost);
            result.setItemMeta(meta);
            event.setResult(result);
        }
    }
}
