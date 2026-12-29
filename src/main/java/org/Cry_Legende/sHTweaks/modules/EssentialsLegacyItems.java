package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.SHTweaks;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;

import java.io.File;
import java.io.IOException;

/**
 * Objets enregistrés avant la 1.20.5 : leurs tags de plugin (coffres, bons, bâtons de vente, SHLuckyBlocks...) ne sont
 * plus relus par Paper, l'objet perdrait sa fonction. Deux parties : la relecture ({@link LegacyItemMeta}, branchée
 * une fois au chargement du plugin, avant que les autres plugins ne relisent leurs objets : {@link #install}) et la
 * réparation de ceux qui ont déjà été relus sans leurs tags ({@link ItemRepair}, catalogue reparations.yml), qui
 * suit le rechargement.
 */
public final class EssentialsLegacyItems extends EssentialsFeature {

    private ItemRepair repair;

    /** Notre serveur (DivineMC, build 210 et suivants) garde lui-même les tags de plugin d'un objet d'avant 1.20.5. */
    private static boolean serverKeepsTags() {
        try {
            Class.forName("org.bxteam.divinemc.util.OldItemTags", false, Bukkit.getServer().getClass().getClassLoader());
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }

    /**
     * Branche la relecture des anciens objets ; appelé au chargement du plugin, avant tous les autres. Rien à brancher sur
     * un serveur qui le fait déjà : elle ne sert plus que de secours ailleurs, où l'objet perdrait ses tags pour de bon.
     *
     * @return vrai si elle est branchée
     */
    public static boolean install(SHTweaks plugin) {
        if (serverKeepsTags()) {
            return false;
        }
        try {
            LegacyItemMeta.install();
            plugin.getLogger().info("essentials : relecture des objets d'avant 1.20.5, tags des plugins conservés");
            return true;
        } catch (Throwable e) {
            // Classe interne du serveur changée par une mise à jour : seule cette relecture est coupée
            plugin.getLogger().severe("essentials : relecture des objets d'avant 1.20.5 non branchée : " + e);
            return false;
        }
    }

    /** Remet la relecture de Paper en place, à l'arrêt du plugin. */
    public static void uninstall() {
        LegacyItemMeta.uninstall();
    }

    /** Fichier du catalogue, dans le dossier du plugin. */
    static final String CATALOGUE = "reparations.yml";

    @Override
    protected void load(ConfigurationSection config) {
        File file = new File(plugin.getDataFolder(), CATALOGUE);
        if (!file.exists()) {
            return;
        }
        try {
            new YamlConfiguration().load(file);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning(CATALOGUE + " illisible, réparation des objets coupée : " + e.getMessage().lines().findFirst().orElse(""));
            return;
        }
        repair = new ItemRepair(plugin, file);
        plugin.getServer().getPluginManager().registerEvents(repair, plugin);
        plugin.getLogger().info(repair.size() + " signature(s) d'objets à réparer chargée(s)");
    }

    @Override
    protected void unload() {
        if (repair != null) {
            HandlerList.unregisterAll(repair);
            repair = null;
        }
        int relu = LegacyItemMeta.repaired();
        if (relu > 0) {
            plugin.getLogger().info(relu + " objet(s) d'avant 1.20.5 relu(s) avec leurs tags de plugin depuis le démarrage");
        }
    }
}
