package fr.topicfly.SHAppleTree;

import org.bukkit.inventory.ItemStack;

/**
 * Un item de drop, son nom dans le fichier du module et sa chance en pourcentage, par feuille.
 * <p>
 * Code de Topicfly (SHAppleTree), repris dans SHTweaks avec son paquet.
 */
public record DropItem(String name, ItemStack itemStack, double chance) {
}
