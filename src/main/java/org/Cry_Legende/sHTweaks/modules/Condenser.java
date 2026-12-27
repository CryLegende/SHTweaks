package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.Iterator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compactage d'objets en blocs, avec les règles de /condense sans argument (Essentials) : un objet se compacte quand une
 * recette carrée ou sans forme, faite de 4 ou 9 exemplaires de cet objet seul, donne moins d'objets qu'elle n'en prend,
 * et qu'une recette refait l'objet à partir du résultat (lingot et bloc oui, boule de neige et bloc de neige non). Un
 * objet renommé ou modifié par un plugin n'est pas l'ingrédient de la recette : il n'est jamais compacté. Les recettes
 * du serveur sont lues en un seul passage au premier compactage, puis gardées jusqu'au rechargement du module.
 */
final class Condenser {

    /** Recette de compactage : {@code count} exemplaires de l'objet donnent {@code result}. */
    record Rule(int count, ItemStack result) {
    }

    /** Objets pris et blocs obtenus par un compactage. */
    record Outcome(int consumed, int produced) {
        static final Outcome NONE = new Outcome(0, 0);
    }

    /** Un objet plus grand ne s'enregistre pas (codec d'objets de Minecraft). */
    private static final int MAX_AMOUNT = 99;
    /** Main secondaire : reçoit des blocs seulement si ses objets viennent d'être compactés. */
    private static final int OFF_HAND_SLOT = 40;

    /** Recettes faites d'un seul objet ; null tant qu'aucun compactage n'a eu lieu. */
    private volatile Index index;

    /** Lit les recettes d'avance, si ce n'est pas déjà fait. Thread principal. */
    void prepare() {
        index();
    }

    /**
     * Compacte les emplacements {@code slots} de {@code inventory}. Chaque objet est compacté autant que possible ; les
     * objets sont pris en partant du dernier emplacement, le reste demeure donc en haut. Les blocs vont sur les piles
     * entamées du même bloc, puis sur les emplacements que le compactage vient de vider, puis sur les emplacements
     * vides de l'inventaire (jamais la main secondaire si elle était vide). Un compactage dont tous les blocs ne
     * tiennent pas est réduit jusqu'à ce qu'ils tiennent. Un bloc obtenu qui se compacte à son tour (pépites, lingots,
     * blocs) l'est aussi. L'inventaire n'est modifié qu'à la fin, seulement là où quelque chose a changé.
     *
     * <p>Thread principal.</p>
     */
    Outcome condense(Inventory inventory, int[] slots) {
        ItemStack[] before = new ItemStack[slots.length];
        for (int i = 0; i < slots.length; i++) {
            ItemStack item = inventory.getItem(slots[i]);
            before[i] = item == null || item.isEmpty() ? null : item;
        }
        ItemStack[] items = before.clone();
        Deque<ItemStack> queue = new ArrayDeque<>();
        for (ItemStack item : items) {
            if (item != null) {
                enqueue(queue, item);
            }
        }
        int consumed = 0;
        int produced = 0;
        while (!queue.isEmpty()) {
            ItemStack type = queue.poll();
            Rule rule = ruleFor(type);
            if (rule == null) {
                continue;
            }
            int perBatch = rule.result().getAmount();
            int batches = count(items, type) / rule.count();
            while (batches > 0) {
                ItemStack[] trial = items.clone();
                boolean[] freed = new boolean[trial.length];
                take(trial, freed, type, batches * rule.count());
                int left = put(trial, freed, slots, rule.result(), batches * perBatch);
                if (left == 0) {
                    items = trial;
                    consumed += batches * rule.count();
                    produced += batches * perBatch;
                    enqueue(queue, rule.result());
                    break;
                }
                batches -= Math.ceilDiv(left, perBatch);
            }
        }
        if (consumed == 0) {
            return Outcome.NONE;
        }
        for (int i = 0; i < slots.length; i++) {
            if (items[i] != before[i]) {
                inventory.setItem(slots[i], items[i]);
            }
        }
        return new Outcome(consumed, produced);
    }

    /** Ajoute l'objet à la file s'il n'y est pas déjà. */
    private static void enqueue(Deque<ItemStack> queue, ItemStack item) {
        for (ItemStack queued : queue) {
            if (queued.isSimilar(item)) {
                return;
            }
        }
        queue.add(item.asOne());
    }

    private static int count(ItemStack[] items, ItemStack type) {
        int total = 0;
        for (ItemStack item : items) {
            if (item != null && item.isSimilar(type)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    /** Retire {@code amount} exemplaires en partant de la fin ; les emplacements vidés sont notés dans {@code freed}. */
    private static void take(ItemStack[] items, boolean[] freed, ItemStack type, int amount) {
        for (int i = items.length - 1; i >= 0 && amount > 0; i--) {
            ItemStack item = items[i];
            if (item == null || !item.isSimilar(type)) {
                continue;
            }
            int taken = Math.min(amount, item.getAmount());
            amount -= taken;
            if (taken == item.getAmount()) {
                items[i] = null;
                freed[i] = true;
            } else {
                items[i] = withAmount(item, item.getAmount() - taken);
            }
        }
    }

    /** Pose {@code amount} exemplaires de {@code result} ; rend ce qui n'a pas trouvé de place. */
    private static int put(ItemStack[] items, boolean[] freed, int[] slots, ItemStack result, int amount) {
        int limit = Math.max(1, Math.min(result.getMaxStackSize(), MAX_AMOUNT));
        for (int i = 0; i < items.length && amount > 0; i++) {
            ItemStack item = items[i];
            if (item != null && item.getAmount() < limit && item.isSimilar(result)) {
                int added = Math.min(limit - item.getAmount(), amount);
                items[i] = withAmount(item, item.getAmount() + added);
                amount -= added;
            }
        }
        for (int pass = 0; pass < 2 && amount > 0; pass++) {
            for (int i = 0; i < items.length && amount > 0; i++) {
                boolean wanted = pass == 0 ? freed[i] : !freed[i] && slots[i] != OFF_HAND_SLOT;
                if (items[i] == null && wanted) {
                    int added = Math.min(limit, amount);
                    items[i] = withAmount(result, added);
                    amount -= added;
                }
            }
        }
        return amount;
    }

    /** Copie de l'objet avec une autre quantité : les objets lus dans l'inventaire ne sont jamais modifiés sur place. */
    private static ItemStack withAmount(ItemStack item, int amount) {
        ItemStack copy = item.clone();
        copy.setAmount(amount);
        return copy;
    }

    /**
     * Recette de compactage de l'objet, ou null s'il ne se compacte pas : la recette faite de l'objet seul qui en prend
     * le plus (9 avant 4, la première trouvée à égalité) et donne moins d'objets qu'elle n'en prend, gardée seulement si
     * une recette refait l'objet à partir de son résultat seul.
     */
    Rule ruleFor(ItemStack item) {
        Index recipes = index();
        Uniform best = null;
        for (Uniform uniform : recipes.byIngredient().getOrDefault(item.getType(), List.of())) {
            int count = uniform.count();
            if ((count == 4 || count == 9) && count > uniform.result().getAmount()
                    && (best == null || count > best.count()) && uniform.ingredient().isSimilar(item)) {
                best = uniform;
            }
        }
        if (best == null) {
            return null;
        }
        for (Uniform reverse : recipes.byResult().getOrDefault(item.getType(), List.of())) {
            if (reverse.ingredient().isSimilar(best.result())) {
                return new Rule(best.count(), best.result());
            }
        }
        return null;
    }

    /** Recette carrée ou sans forme faite de {@code count} exemplaires de {@code ingredient} seul. */
    private record Uniform(ItemStack ingredient, int count, ItemStack result) {
    }

    /** Recettes faites d'un seul objet, par type de cet objet et par type de leur résultat. */
    private record Index(Map<Material, List<Uniform>> byIngredient, Map<Material, List<Uniform>> byResult) {
    }

    /** Lu quelques secondes après le chargement du module (toutes les recettes des plugins sont alors posées), ou au premier compactage. */
    private Index index() {
        Index current = index;
        if (current == null) {
            current = buildIndex();
            index = current;
        }
        return current;
    }

    /** Un seul passage sur les recettes du serveur. */
    private static Index buildIndex() {
        Map<Material, List<Uniform>> byIngredient = new HashMap<>();
        Map<Material, List<Uniform>> byResult = new HashMap<>();
        Iterator<Recipe> recipes = Bukkit.recipeIterator();
        while (recipes.hasNext()) {
            Uniform uniform;
            try {
                uniform = uniform(recipes.next());
            } catch (RuntimeException e) {
                // Recette d'un plugin illisible : elle ne sert simplement pas au compactage
                continue;
            }
            if (uniform != null) {
                byIngredient.computeIfAbsent(uniform.ingredient().getType(), type -> new ArrayList<>()).add(uniform);
                byResult.computeIfAbsent(uniform.result().getType(), type -> new ArrayList<>()).add(uniform);
            }
        }
        return new Index(byIngredient, byResult);
    }

    /** La recette si elle est carrée ou sans forme et que ses ingrédients sont tous le même objet, sinon null. */
    @SuppressWarnings("deprecation")
    private static Uniform uniform(Recipe recipe) {
        Collection<ItemStack> ingredients;
        if (recipe instanceof ShapedRecipe shaped) {
            String[] shape = shaped.getShape();
            if (shape.length == 0 || shape.length != shape[0].length()) {
                return null;
            }
            ingredients = shaped.getIngredientMap().values();
        } else if (recipe instanceof ShapelessRecipe shapeless) {
            ingredients = shapeless.getIngredientList();
        } else {
            return null;
        }
        ItemStack first = null;
        int count = 0;
        for (ItemStack ingredient : ingredients) {
            if (ingredient == null || ingredient.isEmpty()) {
                continue;
            }
            if (first == null) {
                first = ingredient;
            } else if (!ingredient.isSimilar(first)) {
                return null;
            }
            count++;
        }
        ItemStack result = recipe.getResult();
        if (first == null || result.isEmpty()) {
            return null;
        }
        return new Uniform(first.clone(), count, result.clone());
    }
}
