package org.Cry_Legende.sHTweaks.modules;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.Cry_Legende.sHTweaks.SHTweaks;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Réparation des objets abîmés entre la migration 1.21.11 et l'installation de LegacyItemMeta : relus
 * sans leurs tags de plugin, ils ont gardé leur nom et leur lore. reparations.yml, généré depuis les
 * données d'avant migration (phase8/signatures.py), associe type + nom + lore en texte brut aux tags
 * perdus ; on les remet, sans rien dire au joueur, à la connexion et à l'ouverture d'un inventaire de stockage. Le lore ne se
 * forge pas en jeu, d'où sa présence obligatoire dans la signature.
 * <p>
 * Un objet dont les données portent déjà une marque d'un plugin actuel (PublicBukkitValues) n'est jamais réparé : il a été
 * fait ou converti par ce plugin, il n'a rien perdu. Le réparer lui remettrait l'ancienne marque, que le plugin reconvertirait
 * à son tour, sans fin. Seuls les objets sans aucune donnée de plugin sont réparés.
 */
final class ItemRepair implements Listener {

    private record Entry(String tags, Pattern presentKey) {
    }

    // La clé PublicBukkitValues dans les données d'un objet (SNBT de Paper, avec ou sans guillemets)
    private static final Pattern MARQUE_ACTUELLE = Pattern.compile("[{,]\\s*\"?PublicBukkitValues\"?\\s*:");
    private static final Pattern FIRST_KEY = Pattern.compile("^\\{\"((?:[^\"\\\\]|\\\\.)*)\":");

    private final SHTweaks plugin;
    // Remplacé en bloc par reload() : lu depuis les fils des joueurs et des mondes
    private volatile Map<String, Entry> catalogue = Map.of();

    ItemRepair(SHTweaks plugin, File file) {
        this.plugin = plugin;
        reload(file);
    }

    /** Relit reparations.yml (lecture seule) et remplace le catalogue d'un coup. */
    void reload(File file) {
        Map<String, Entry> loaded = new HashMap<>();
        for (Map<?, ?> raw : YamlConfiguration.loadConfiguration(file).getMapList("entrees")) {
            String tags = String.valueOf(raw.get("tags"));
            var key = FIRST_KEY.matcher(tags);
            if (!key.find() || !(raw.get("lore") instanceof List<?> lore)) {
                continue;
            }
            // La clé peut être écrite avec ou sans guillemets dans le SNBT de Paper
            Pattern present = Pattern.compile("[{,]\\s*\"?" + Pattern.quote(key.group(1)) + "\"?\\s*:");
            String name = raw.get("nom") == null ? "" : String.valueOf(raw.get("nom"));
            loaded.put(signature(String.valueOf(raw.get("type")), name, lore.stream().map(String::valueOf).toList()),
                new Entry(tags, present));
        }
        catalogue = loaded;
    }

    int size() {
        return catalogue.size();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // Après le chargement des pages d'inventaire (SHInventoryPages charge en asynchrone)
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                report(player, repair(player.getInventory()) + repair(player.getEnderChest()));
            }
        }, 60L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        int repaired = repair(player.getInventory());
        // Les menus comparent souvent leurs icônes à l'identique : on ne touche qu'aux vrais stockages
        if (isStorage(event.getInventory())) {
            repaired += repair(event.getInventory());
        }
        report(player, repaired);
    }

    private static boolean isStorage(Inventory inventory) {
        InventoryHolder holder = inventory.getHolder(false);
        // Un grand coffre n'est pas un Container pour Bukkit ; les pages de SHCoffres ont leur propre propriétaire
        return holder instanceof Container || holder instanceof DoubleChest
                || holder != null && holder.getClass().getName().toLowerCase(Locale.ROOT).contains("shcoffres");
    }

    private int repair(Inventory inventory) {
        int repaired = 0;
        ItemStack[] contents = inventory.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack fixed = repair(contents[i]);
            if (fixed != null) {
                inventory.setItem(i, fixed);
                repaired += fixed.getAmount();
            }
        }
        return repaired;
    }

    @SuppressWarnings("unchecked")
    private ItemStack repair(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        Entry entry = catalogue.get(signature(item));
        if (entry == null) {
            return null;
        }
        Map<String, Object> map = new LinkedHashMap<>(item.serialize());
        Map<String, Object> components = map.get("components") instanceof Map<?, ?> existing
            ? new LinkedHashMap<>((Map<String, Object>) existing) : new LinkedHashMap<>();
        String custom = components.get("minecraft:custom_data") instanceof String s ? s.trim() : null;
        if (custom != null && (entry.presentKey().matcher(custom).find() || MARQUE_ACTUELLE.matcher(custom).find())) {
            return null;
        }
        String added = entry.tags().substring(1, entry.tags().length() - 1);
        String kept = custom == null || custom.length() < 2 ? "" : custom.substring(1, custom.length() - 1).trim();
        components.put("minecraft:custom_data", "{" + added + (kept.isEmpty() ? "" : "," + kept) + "}");
        map.put("components", components);
        return ItemStack.deserialize(map);
    }

    // Réparation invisible pour le joueur : console seulement
    private void report(Player player, int repaired) {
        if (repaired > 0) {
            plugin.getLogger().info(repaired + " objet(s) d'avant la mise à jour réparé(s) chez " + player.getName());
        }
    }

    private static String signature(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        List<Component> lore = meta.lore();
        if (lore == null || lore.isEmpty()) {
            return null;
        }
        List<String> lines = new ArrayList<>(lore.size());
        lore.forEach(line -> lines.add(plain(line)));
        return signature(item.getType().name(), meta.hasDisplayName() ? plain(meta.displayName()) : "", lines);
    }

    private static String signature(String type, String name, List<String> lore) {
        return type + '\u0000' + name + '\u0000' + String.join("\u0001", lore);
    }

    private static String plain(Component component) {
        return component == null ? "" : PlainTextComponentSerializer.plainText().serialize(component);
    }
}
