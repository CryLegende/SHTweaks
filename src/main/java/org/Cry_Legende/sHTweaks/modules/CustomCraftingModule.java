package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Crafter;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Recettes SkyHand et crafts vanilla désactivés : retire des recettes vanilla, bloque des crafts (le résultat affiche un
 * objet explicatif) et ajoute des recettes, avec un livre de recettes pour les joueurs.
 * <p>
 * Les recettes gardent l'espace de noms « shcustomcrafting » : les joueurs les ont dans leur livre de recettes sous ce
 * nom.
 * <p>
 * À chaque ajout ou retrait, le serveur renvoie à tous les joueurs leurs recettes, leurs progrès et les étiquettes du
 * jeu (addRecipe et removeRecipe le font même avec resendRecipes à false). Les changements partent donc groupés, un
 * retrait puis un ajout, et rien ne part quand le fichier relu donne les mêmes recettes. Un module qui s'arrête pour de
 * bon retire ses recettes et rend les recettes vanilla : le chargement suivant les retrouve.
 */
public final class CustomCraftingModule extends Module {

    @SuppressWarnings("deprecation")
    private static NamespacedKey key(String id) {
        return new NamespacedKey("shcustomcrafting", id);
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9._-]+");
    /** Plus grande pile que le jeu accepte comme résultat d'une recette. */
    private static final int MAX_RESULT = 99;

    // Recettes vanilla retirées, gardées d'un /shtweaks reload à l'autre (le serveur ne les rend pas de lui-même)
    private static final Map<NamespacedKey, Recipe> REMOVED_VANILLA = new ConcurrentHashMap<>();

    // Recettes du module en place sur le serveur, dans l'ordre du fichier, gardées d'un /shtweaks reload à l'autre
    private static final Map<NamespacedKey, Recipe> REGISTERED = new LinkedHashMap<>();

    // Recettes enregistrées au chargement d'avant : celles qui ne reviennent pas sont retirées du livre des joueurs en ligne
    private static final Set<NamespacedKey> PREVIOUS = ConcurrentHashMap.newKeySet();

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

    @Override
    protected void load(ConfigurationSection settings) {
        List<NamespacedKey> remove = new ArrayList<>();
        List<Recipe> add = new ArrayList<>();
        // Recettes vanilla : celles de la liste sont retirées (et mémorisées), celles qui n'y sont plus sont rétablies
        Set<NamespacedKey> disabled = new LinkedHashSet<>();
        for (String raw : settings.getStringList("recettes-desactivees")) {
            NamespacedKey key = NamespacedKey.fromString(raw);
            Recipe recipe = key == null ? null : Bukkit.getRecipe(key);
            if (recipe != null && disabled.add(key)) {
                REMOVED_VANILLA.put(key, recipe);
                remove.add(key);
            } else if (key != null && REMOVED_VANILLA.containsKey(key)) {
                disabled.add(key);
            } else {
                unknownDisabled.add(raw);
            }
        }
        List<NamespacedKey> restored = REMOVED_VANILLA.keySet().stream().filter(key -> !disabled.contains(key)).toList();
        restored.forEach(key -> add.add(REMOVED_VANILLA.get(key)));

        Map<NamespacedKey, Recipe> wanted = new LinkedHashMap<>();
        ConfigurationSection blockedSection = settings.getConfigurationSection("crafts-bloques");
        if (blockedSection != null) {
            for (String id : blockedSection.getKeys(false)) {
                ConfigurationSection s = blockedSection.getConfigurationSection(id);
                if (s == null) {
                    problem("problem-blocked-invalid", "id", id);
                    continue;
                }
                if (!validId(id)) {
                    continue;
                }
                ItemStack display = displayItem(s.getConfigurationSection("affichage"));
                NamespacedKey key = key("bloque_" + id);
                if (keep(wanted, key, shaped(key, s, display))) {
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
                if (!validId(id)) {
                    continue;
                }
                Material result = item(s.getString("resultat", ""));
                if (result == null) {
                    problem("problem-unknown-result", "id", id);
                    continue;
                }
                NamespacedKey key = key(id);
                ItemStack out = new ItemStack(result, Math.clamp(s.getInt("quantite", 1), 1, MAX_RESULT));
                boolean shaped = "shaped".equalsIgnoreCase(s.getString("type"));
                if (!keep(wanted, key, shaped ? shaped(key, s, out) : shapeless(key, s, out))) {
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
        // Une recette vanilla rétablie passerait devant celles du module : elles sont remises après elle
        if (!add.isEmpty() || !same(REGISTERED, wanted)) {
            remove.addAll(REGISTERED.keySet());
            add.addAll(wanted.values());
            REGISTERED.clear();
            REGISTERED.putAll(wanted);
        }
        change(remove, add);
        for (NamespacedKey key : restored) {
            REMOVED_VANILLA.remove(key);
            if (!Bukkit.hasRecipe(key)) {
                notRestored.add(key.toString());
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
        gone.removeAll(wanted.keySet());
        PREVIOUS.clear();
        PREVIOUS.addAll(wanted.keySet());
        Bukkit.getOnlinePlayers().forEach(p -> {
            if (!gone.isEmpty()) {
                p.undiscoverRecipes(gone);
            }
            p.discoverRecipes(bookRecipes);
        });
        plugin.getLogger().info("customcrafting : " + wanted.size() + " recettes enregistrées, "
                + REMOVED_VANILLA.size() + " recettes vanilla désactivées"
                + (remove.isEmpty() && add.isEmpty() ? ", rien n'a changé." : "."));
    }

    @Override
    protected void unload() {
        bookRecipes.clear();
        blocked.clear();
        nameFilters.clear();
        // Relancé aussitôt : le chargement part de ce qui est en place. Arrêt du serveur : rien à rendre
        if (restarting() || Bukkit.isStopping()) {
            return;
        }
        List<Recipe> vanilla = new ArrayList<>();
        REMOVED_VANILLA.forEach((key, recipe) -> {
            if (!Bukkit.hasRecipe(key)) {
                vanilla.add(recipe);
            }
        });
        change(REGISTERED.keySet(), vanilla);
        REGISTERED.clear();
        REMOVED_VANILLA.clear();
    }

    /** Un retrait puis un ajout, groupés : à chaque appel, le serveur renvoie tout aux joueurs en ligne. */
    private static void change(Collection<NamespacedKey> remove, Collection<Recipe> add) {
        if (!remove.isEmpty()) {
            Bukkit.removeRecipes(remove);
        }
        if (!add.isEmpty()) {
            Bukkit.addRecipes(add);
        }
    }

    /** Les recettes en place sont-elles déjà celles du fichier, dans le même ordre (la dernière ajoutée l'emporte) ? */
    private static boolean same(Map<NamespacedKey, Recipe> placed, Map<NamespacedKey, Recipe> wanted) {
        if (!List.copyOf(placed.keySet()).equals(List.copyOf(wanted.keySet()))) {
            return false;
        }
        for (Map.Entry<NamespacedKey, Recipe> entry : wanted.entrySet()) {
            // Un rechargement des données du serveur (/minecraft:reload) les perd toutes
            if (!Bukkit.hasRecipe(entry.getKey()) || !same(placed.get(entry.getKey()), entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static boolean same(Recipe a, Recipe b) {
        if (!a.getResult().equals(b.getResult())) {
            return false;
        }
        if (a instanceof ShapedRecipe x && b instanceof ShapedRecipe y) {
            return Arrays.equals(x.getShape(), y.getShape()) && x.getChoiceMap().equals(y.getChoiceMap());
        }
        return a instanceof ShapelessRecipe x && b instanceof ShapelessRecipe y
                && x.getChoiceList().equals(y.getChoiceList());
    }

    private void problem(String key, String... placeholders) {
        String text = text(key, placeholders);
        plugin.getLogger().warning(ChatColor.stripColor(color(text)));
        problems.add(text);
    }

    /** Le nom d'une recette devient son identifiant dans le jeu ; un nom impossible est noté. */
    private boolean validId(String id) {
        if (ID.matcher(id).matches()) {
            return true;
        }
        problem("problem-invalid-id", "id", id);
        return false;
    }

    /** L'objet de ce nom, ou null s'il n'existe pas ou n'est qu'un bloc du décor (eau, feu...). */
    private static Material item(String name) {
        Material material = Material.matchMaterial(name);
        return material == null || material.isAir() || !material.isItem() ? null : material;
    }

    /** Recette à forme, ou null si elle ne peut pas exister telle qu'elle est écrite (le problème est noté). */
    private ShapedRecipe shaped(NamespacedKey key, ConfigurationSection s, ItemStack result) {
        List<String> shape = s.getStringList("forme");
        ConfigurationSection ingredients = s.getConfigurationSection("ingredients");
        if (shape.isEmpty() || ingredients == null) {
            problem("problem-missing-shape", "id", key.getKey());
            return null;
        }
        if (!rectangular(shape)) {
            problem("problem-invalid-shape", "id", key.getKey());
            return null;
        }
        String symbols = String.join("", shape);
        ShapedRecipe recipe = new ShapedRecipe(key, result);
        recipe.shape(shape.toArray(new String[0]));
        for (String symbol : ingredients.getKeys(false)) {
            Material material = item(ingredients.getString(symbol, ""));
            if (material == null || symbol.length() != 1 || symbol.isBlank() || !symbols.contains(symbol)) {
                problem("problem-invalid-ingredient", "id", key.getKey(), "ingredient", symbol);
                return null;
            }
            recipe.setIngredient(symbol.charAt(0), material);
        }
        // Un signe sans ingrédient serait une case vide pour le jeu : la recette coûterait moins que prévu
        for (char symbol : symbols.toCharArray()) {
            if (symbol != ' ' && !ingredients.contains(String.valueOf(symbol))) {
                problem("problem-missing-ingredient", "id", key.getKey(), "ingredient", String.valueOf(symbol));
                return null;
            }
        }
        return recipe;
    }

    /** Une à trois lignes d'un à trois signes, toutes de la même longueur. */
    static boolean rectangular(List<String> shape) {
        int width = shape.isEmpty() ? 0 : shape.getFirst().length();
        return shape.size() <= 3 && width >= 1 && width <= 3 && shape.stream().allMatch(row -> row.length() == width);
    }

    /** Recette sans forme, ou null si elle ne peut pas exister telle qu'elle est écrite (le problème est noté). */
    private ShapelessRecipe shapeless(NamespacedKey key, ConfigurationSection s, ItemStack result) {
        List<String> ingredients = s.getStringList("ingredients");
        if (ingredients.isEmpty()) {
            problem("problem-missing-shape", "id", key.getKey());
            return null;
        }
        if (ingredients.size() > 9) {
            problem("problem-too-many-ingredients", "id", key.getKey());
            return null;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(key, result);
        for (String raw : ingredients) {
            Material material = item(raw);
            if (material == null) {
                problem("problem-unknown-ingredient", "id", key.getKey(), "ingredient", raw);
                return null;
            }
            recipe.addIngredient(material);
        }
        return recipe;
    }

    /** Retient la recette pour le serveur ; refusée si une autre porte déjà son nom. */
    private boolean keep(Map<NamespacedKey, Recipe> wanted, NamespacedKey key, Recipe recipe) {
        if (recipe == null) {
            return false;
        }
        if (wanted.containsKey(key) || !REGISTERED.containsKey(key) && Bukkit.hasRecipe(key)) {
            problem("problem-refused", "id", key.getKey());
            return false;
        }
        wanted.put(key, recipe);
        return true;
    }

    private ItemStack displayItem(ConfigurationSection s) {
        Material material = s == null ? null : item(s.getString("materiau", "BARRIER"));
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
        if (filter != null && !allNamed(event.getInventory().getMatrix(), filter)) {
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

    /**
     * Première partie d'un joueur : les recettes entrent dans son livre sans bulle « Nouvelle recette ». À l'arrivée, elles
     * couvraient le coin de son écran pendant dix secondes, au moment où il cherche quoi faire.
     */
    @EventHandler
    public void onDiscover(org.bukkit.event.player.PlayerRecipeDiscoverEvent event) {
        if (!event.getPlayer().hasPlayedBefore()) {
            event.shouldShowNotification(false);
        }
    }

    /** Le crafter fabrique sans grille ouverte par un joueur : les mêmes recettes y sont refusées. */
    @EventHandler(ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent event) {
        NamespacedKey key = event.getRecipe().getKey();
        String filter = nameFilters.get(key);
        if (blocked.contains(key) || filter != null && !(event.getBlock().getState(false) instanceof Crafter crafter
                && allNamed(crafter.getInventory().getContents(), filter))) {
            event.setCancelled(true);
        }
    }

    /** Tous les objets non vides de la grille doivent porter un nom contenant le texte demandé. */
    private static boolean allNamed(ItemStack[] grid, String filter) {
        for (ItemStack item : grid) {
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
