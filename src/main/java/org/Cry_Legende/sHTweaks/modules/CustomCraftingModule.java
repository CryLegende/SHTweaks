package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recettes SkyHand et crafts vanilla désactivés : retire des recettes vanilla, bloque des crafts (le résultat affiche un
 * objet explicatif) et ajoute des recettes, avec un livre de recettes pour les joueurs.
 * <p>
 * Les recettes gardent l'espace de noms « shcustomcrafting » : les joueurs les ont dans leur livre de recettes sous ce
 * nom. Les recettes vanilla retirées sont gardées d'un chargement à l'autre pour pouvoir être rétablies à chaud.
 */
public final class CustomCraftingModule extends Module {

    @SuppressWarnings("deprecation")
    private static NamespacedKey key(String id) {
        return new NamespacedKey("shcustomcrafting", id);
    }

    // Recettes vanilla retirées, gardées d'un chargement à l'autre (le serveur ne les rend pas tant qu'on ne les remet pas)
    private static final Map<NamespacedKey, Recipe> REMOVED_VANILLA = new ConcurrentHashMap<>();

    // Recettes enregistrées au chargement d'avant : celles qui ne reviennent pas sont retirées du livre des joueurs en ligne
    private static final Set<NamespacedKey> PREVIOUS = ConcurrentHashMap.newKeySet();

    // Recettes enregistrées par le module (pour les retirer au rechargement)
    private final List<NamespacedKey> registered = new ArrayList<>();
    // Recettes à afficher dans le livre des joueurs
    private final Set<NamespacedKey> bookRecipes = ConcurrentHashMap.newKeySet();
    // Crafts bloqués : l'objet résultat sert uniquement d'affichage
    private final Set<NamespacedKey> blocked = ConcurrentHashMap.newKeySet();
    // Recettes qui n'acceptent l'ingrédient que si son nom contient un texte
    private final Map<NamespacedKey, String> nameFilters = new ConcurrentHashMap<>();
    // Résumé des recettes personnalisées pour /shtweaks customcrafting list (id -> « type, résultat »)
    private final Map<String, String> recipeSummary = new LinkedHashMap<>();
    private final List<String> blockedSummary = new ArrayList<>();
    private final List<String> unknownDisabled = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();
    private final List<String> notRestored = new ArrayList<>();
    private int restored;

    @Override
    protected void load(ConfigurationSection settings) {
        // Recettes vanilla : celles de la liste sont retirées (et mémorisées), celles qui n'y sont plus sont rétablies
        Set<NamespacedKey> disabled = new LinkedHashSet<>();
        for (String raw : settings.getStringList("recettes-desactivees")) {
            NamespacedKey key = NamespacedKey.fromString(raw);
            if (key == null) {
                unknownDisabled.add(raw);
                continue;
            }
            disabled.add(key);
            if (REMOVED_VANILLA.containsKey(key)) {
                continue;
            }
            Recipe recipe = Bukkit.getRecipe(key);
            if (recipe == null || !Bukkit.removeRecipe(key)) {
                unknownDisabled.add(raw);
                continue;
            }
            REMOVED_VANILLA.put(key, recipe);
        }
        for (Iterator<Map.Entry<NamespacedKey, Recipe>> it = REMOVED_VANILLA.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<NamespacedKey, Recipe> entry = it.next();
            if (disabled.contains(entry.getKey())) {
                continue;
            }
            if (Bukkit.addRecipe(entry.getValue())) {
                restored++;
            } else {
                notRestored.add(entry.getKey().toString());
            }
            it.remove();
        }

        ConfigurationSection blockedSection = settings.getConfigurationSection("crafts-bloques");
        if (blockedSection != null) {
            for (String id : blockedSection.getKeys(false)) {
                ConfigurationSection s = blockedSection.getConfigurationSection(id);
                if (s == null) {
                    problem("problem-blocked-invalid", "id", id);
                    continue;
                }
                ItemStack display = displayItem(s.getConfigurationSection("affichage"));
                NamespacedKey key = key("bloque_" + id);
                if (registerShaped(key, s, display)) {
                    blocked.add(key);
                    blockedSummary.add(id);
                }
            }
        }

        ConfigurationSection recipes = settings.getConfigurationSection("recettes");
        if (recipes != null) {
            for (String id : recipes.getKeys(false)) {
                ConfigurationSection s = recipes.getConfigurationSection(id);
                if (s == null) {
                    problem("problem-recipe-invalid", "id", id);
                    continue;
                }
                Material result = Material.matchMaterial(s.getString("resultat", ""));
                if (result == null) {
                    problem("problem-unknown-result", "id", id);
                    continue;
                }
                NamespacedKey key = key(id);
                ItemStack out = new ItemStack(result, Math.max(1, s.getInt("quantite", 1)));
                boolean shaped = "shaped".equalsIgnoreCase(s.getString("type"));
                boolean ok = shaped ? registerShaped(key, s, out) : registerShapeless(key, s, out);
                if (!ok) {
                    continue;
                }
                recipeSummary.put(id, (shaped ? "shaped" : "shapeless") + ", " + result.name().toLowerCase(Locale.ROOT)
                        + (s.getBoolean("livre", true) ? text("list-book") : ""));
                if (s.getBoolean("livre", true)) {
                    bookRecipes.add(key);
                }
                String filter = s.getString("nom-contient");
                if (filter != null && !filter.isEmpty()) {
                    nameFilters.put(key, filter.toLowerCase(Locale.ROOT));
                }
            }
        }
        for (String raw : unknownDisabled) {
            warn("recettes-desactivees", raw + " n'existe pas.");
        }
        for (String raw : notRestored) {
            warn("recettes-desactivees", raw + " ne peut pas être rétablie à chaud (redémarrage nécessaire).");
        }
        // Les joueurs en ligne perdent les recettes qui n'existent plus et découvrent les nouvelles
        Set<NamespacedKey> gone = new HashSet<>(PREVIOUS);
        gone.removeAll(registered);
        PREVIOUS.clear();
        PREVIOUS.addAll(registered);
        Bukkit.getOnlinePlayers().forEach(p -> {
            if (!gone.isEmpty()) {
                p.undiscoverRecipes(gone);
            }
            p.discoverRecipes(bookRecipes);
        });
        plugin.getLogger().info("customcrafting : " + registered.size() + " recettes enregistrées, "
                + REMOVED_VANILLA.size() + " recettes vanilla désactivées.");
    }

    @Override
    protected void unload() {
        registered.forEach(Bukkit::removeRecipe);
        registered.clear();
        bookRecipes.clear();
        blocked.clear();
        nameFilters.clear();
    }

    private void problem(String key, String... placeholders) {
        String text = text(key, placeholders);
        plugin.getLogger().warning(ChatColor.stripColor(color(text)));
        problems.add(text);
    }

    private boolean registerShaped(NamespacedKey key, ConfigurationSection s, ItemStack result) {
        List<String> shape = s.getStringList("forme");
        ConfigurationSection ingredients = s.getConfigurationSection("ingredients");
        if (shape.isEmpty() || ingredients == null) {
            problem("problem-missing-shape", "id", key.getKey());
            return false;
        }
        ShapedRecipe recipe = new ShapedRecipe(key, result);
        recipe.shape(shape.toArray(new String[0]));
        for (String symbol : ingredients.getKeys(false)) {
            Material material = Material.matchMaterial(ingredients.getString(symbol, ""));
            if (material == null || symbol.length() != 1) {
                problem("problem-invalid-ingredient", "id", key.getKey(), "ingredient", symbol);
                return false;
            }
            recipe.setIngredient(symbol.charAt(0), material);
        }
        return add(recipe, key);
    }

    private boolean registerShapeless(NamespacedKey key, ConfigurationSection s, ItemStack result) {
        ShapelessRecipe recipe = new ShapelessRecipe(key, result);
        for (String raw : s.getStringList("ingredients")) {
            Material material = Material.matchMaterial(raw);
            if (material == null) {
                problem("problem-unknown-ingredient", "id", key.getKey(), "ingredient", raw);
                return false;
            }
            recipe.addIngredient(material);
        }
        return add(recipe, key);
    }

    private boolean add(Recipe recipe, NamespacedKey key) {
        if (!Bukkit.addRecipe(recipe)) {
            problem("problem-refused", "id", key.getKey());
            return false;
        }
        registered.add(key);
        return true;
    }

    private ItemStack displayItem(ConfigurationSection s) {
        Material material = s == null ? null : Material.matchMaterial(s.getString("materiau", "BARRIER"));
        ItemStack item = new ItemStack(material == null ? Material.BARRIER : material);
        if (s == null) {
            return item;
        }
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(color(s.getString("nom", "&cCraft désactivé")));
        meta.setLore(s.getStringList("lore").stream().map(this::color).toList());
        item.setItemMeta(meta);
        return item;
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    // ------------------------------------------------------------------ événements

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent event) {
        if (nameFilters.isEmpty() || !(event.getRecipe() instanceof Keyed keyed)) {
            return;
        }
        String filter = nameFilters.get(keyed.getKey());
        if (filter != null && !matrixMatches(event.getInventory(), filter)) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCraft(CraftItemEvent event) {
        if (event.getRecipe() instanceof Keyed keyed && blocked.contains(keyed.getKey())) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player) {
                send(player, "craft-blocked");
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipes(bookRecipes);
    }

    /** Tous les objets non vides de la grille doivent porter un nom contenant le texte demandé. */
    private static boolean matrixMatches(CraftingInventory inventory, String filter) {
        for (ItemStack item : inventory.getMatrix()) {
            if (item == null || item.getType().isAir()) {
                continue;
            }
            ItemMeta meta = item.getItemMeta();
            String name = meta != null && meta.hasDisplayName() ? ChatColor.stripColor(meta.getDisplayName()) : "";
            if (!name.toLowerCase(Locale.ROOT).contains(filter)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ commande

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("list")) {
            send(sender, "usage");
            return;
        }
        send(sender, "list-header", "count", String.valueOf(recipeSummary.size()));
        for (Map.Entry<String, String> entry : recipeSummary.entrySet()) {
            send(sender, "list-recipe", "id", entry.getKey(), "detail", entry.getValue());
        }
        send(sender, "list-blocked", "count", String.valueOf(blockedSummary.size()),
                "names", blockedSummary.isEmpty() ? text("list-none") : String.join(", ", blockedSummary));
        send(sender, "list-vanilla", "count", String.valueOf(REMOVED_VANILLA.size()));
        if (!unknownDisabled.isEmpty()) {
            send(sender, "list-unknown", "names", String.join(", ", unknownDisabled));
        }
        if (!notRestored.isEmpty()) {
            send(sender, "list-restart", "names", String.join(", ", notRestored));
        }
        for (String text : problems) {
            send(sender, "list-problem", "detail", text);
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("list") : List.of();
    }
}
