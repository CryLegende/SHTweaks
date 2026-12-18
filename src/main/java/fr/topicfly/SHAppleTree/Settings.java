package fr.topicfly.SHAppleTree;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Valeurs du fichier du module appletree, lues une fois par chargement.
 * <p>
 * Code de Topicfly (SHAppleTree), repris dans SHTweaks avec son paquet.
 */
public record Settings(boolean debug, boolean whitelist, Set<String> worlds, DropTable decay, DropTable breaking) {

    /** Les drops d'une origine (disparition naturelle ou casse par un joueur). */
    public record DropTable(boolean enabled, List<DropItem> items) {

        public boolean active() {
            return enabled && !items.isEmpty();
        }
    }

    public static Settings load(ConfigurationSection config, Logger logger, String file) {
        boolean whitelist = "whitelist".equalsIgnoreCase(config.getString("worlds.mode", "blacklist"));
        return new Settings(
                config.getBoolean("debug", false),
                whitelist,
                Set.copyOf(new HashSet<>(config.getStringList("worlds.list"))),
                table(config, "decay", logger, file),
                table(config, "break", logger, file));
    }

    /** Le monde est-il concerné ? Liste blanche : seuls les mondes listés. Liste noire : tous sauf eux. */
    public boolean worldAllowed(String worldName) {
        return worlds.contains(worldName) == whitelist;
    }

    private static DropTable table(ConfigurationSection config, String origin, Logger logger, String file) {
        String base = "drops." + origin;
        List<DropItem> items = new ArrayList<>();
        ConfigurationSection section = config.getConfigurationSection(base + ".items");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                DropItem item = item(section.getConfigurationSection(key), key, file + " › " + base + ".items." + key, logger);
                if (item != null) {
                    items.add(item);
                }
            }
        }
        return new DropTable(config.getBoolean(base + ".enabled", true), List.copyOf(items));
    }

    private static DropItem item(ConfigurationSection section, String entry, String path, Logger logger) {
        if (section == null) {
            logger.warning(path + " : entrée ignorée, un item doit avoir un nom puis material et chance en dessous.");
            return null;
        }
        double chance = section.getDouble("chance", 0.0);
        if (chance < 0 || chance > 100) {
            logger.warning(path + ".chance : " + chance + " n'est pas un pourcentage entre 0 et 100.");
        }
        ItemStack stack = null;
        if (section.isItemStack("itemstack")) {
            stack = section.getItemStack("itemstack");
        } else if (section.isString("material")) {
            String name = section.getString("material");
            Material material = name == null ? null : Material.matchMaterial(name);
            if (material == null || !material.isItem() || material.isAir()) {
                logger.warning(path + ".material : matériau invalide « " + name + " ».");
            } else {
                stack = new ItemStack(material);
            }
        }
        if (stack == null) {
            logger.warning(path + " : item introuvable, entrée ignorée.");
            return null;
        }
        return new DropItem(entry, stack.clone(), chance);
    }
}
