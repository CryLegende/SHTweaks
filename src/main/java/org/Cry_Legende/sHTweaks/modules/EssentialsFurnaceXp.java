package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import org.Cry_Legende.sHTweaks.NomsJeu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Furnace;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExpEvent;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.SmokingRecipe;

import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.IntSupplier;

/**
 * L'expérience d'un four, d'un fumoir ou d'un haut fourneau n'est donnée que pour les objets qu'un joueur en sort
 * lui-même. En vanilla le four garde l'XP de tout ce qu'il a cuit, y compris ce que des entonnoirs ont retiré de sa
 * sortie, et la rend en entier au premier objet pris à la main ou quand on le casse : une chaîne automatique (varech,
 * cactus, viande de spawner) y accumule de l'XP sans fin.
 * <p>
 * Le jeu lance un événement par recette gardée dans le four : {@link FurnaceExtractEvent} quand un joueur prend la
 * sortie, un {@link BlockExpEvent} simple quand le four disparaît (son bloc est déjà remplacé à ce moment ; la meule
 * est le seul autre bloc du jeu qui lance cet événement simple). Au premier événement, la part du joueur est fixée :
 * objets sortis × XP de leur recette. Chaque événement en prend ce qu'il peut, le reste est perdu. Un four cassé par
 * un joueur rend l'XP des objets de sa case de sortie, qui tombent au sol ; détruit autrement (explosion, outil
 * d'édition), il ne rend rien.
 */
public final class EssentialsFurnaceXp extends EssentialsFeature {

    private static final Map<Material, Class<?>> FURNACES = Map.of(
            Material.FURNACE, FurnaceRecipe.class,
            Material.SMOKER, SmokingRecipe.class,
            Material.BLAST_FURNACE, BlastingRecipe.class);

    /** Au-delà, les parts des ticks passés sont retirées (un four cassé sans XP gardée laisse la sienne). */
    private static final int MAX_SHARES = 256;

    private Map<Material, Double> xpPerItem = Map.of();
    /** Type de four, puis objet cuit : la plus grande XP des recettes qui le donnent. */
    private volatile Map<Material, Map<Material, Float>> recipes = Map.of();
    private final Map<Spot, Share> shares = new ConcurrentHashMap<>();
    private final LongAdder given = new LongAdder();
    private final LongAdder refused = new LongAdder();

    /** Position d'un four ; les événements d'un même four arrivent tous sur le fil de sa région. */
    private record Spot(UUID world, int x, int y, int z) {
        static Spot of(Block block) {
            return new Spot(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    /** XP qu'il reste à donner pour la sortie (ou la casse) d'un four pendant un tick. */
    private static final class Share {
        final int tick;
        int left;

        Share(int tick, int left) {
            this.tick = tick;
            this.left = left;
        }
    }

    @Override
    protected void load(ConfigurationSection config) {
        Map<Material, Double> parsed = new EnumMap<>(Material.class);
        ConfigurationSection section = config.getConfigurationSection("xp-per-item");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                Material material = NomsJeu.materiau(key, null, null);
                double value = section.getDouble(key, -1);
                if (material == null) {
                    warn("xp-per-item." + key, "matériau inconnu, ignoré.");
                } else if ((!section.isInt(key) && !section.isDouble(key)) || value < 0) {
                    warn("xp-per-item." + key, "nombre positif attendu, ignoré.");
                } else {
                    parsed.put(material, value);
                }
            }
        }
        xpPerItem = parsed;
        recipes = readRecipes();
        // Les recettes ajoutées par les plugins activés après SHTweaks n'existent qu'au premier tick
        track(Bukkit.getGlobalRegionScheduler().run(plugin, task -> recipes = readRecipes()));
    }

    @EventHandler
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        recipes = readRecipes();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTake(FurnaceExtractEvent event) {
        Block block = event.getBlock();
        apply(event, share(block, () -> allowed(block.getType(), event.getItemType(), event.getItemAmount())));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!FURNACES.containsKey(block.getType()) || !(block.getState(false) instanceof Furnace furnace)) {
            return;
        }
        ItemStack result = furnace.getInventory().getResult();
        int left = result == null || result.isEmpty() ? 0 : allowed(block.getType(), result.getType(), result.getAmount());
        put(Spot.of(block), new Share(Bukkit.getCurrentTick(), left));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRemoved(BlockExpEvent event) {
        // FurnaceExtractEvent et BlockBreakEvent passent aussi ici (même liste d'écouteurs) : seul l'événement simple
        if (event.getClass() != BlockExpEvent.class || event.getBlock().getType() == Material.GRINDSTONE) {
            return;
        }
        apply(event, share(event.getBlock(), () -> 0));
    }

    private void apply(BlockExpEvent event, Share share) {
        int xp = event.getExpToDrop();
        if (xp <= 0) {
            return;
        }
        int give = Math.min(xp, Math.max(0, share.left));
        share.left -= give;
        event.setExpToDrop(give);
        given.add(give);
        refused.add(xp - give);
    }

    private Share share(Block block, IntSupplier start) {
        int tick = Bukkit.getCurrentTick();
        Spot spot = Spot.of(block);
        Share share = shares.get(spot);
        if (share == null || share.tick != tick) {
            share = new Share(tick, start.getAsInt());
            put(spot, share);
        }
        return share;
    }

    private void put(Spot spot, Share share) {
        if (shares.size() >= MAX_SHARES) {
            shares.values().removeIf(old -> old.tick != share.tick);
        }
        shares.put(spot, share);
    }

    /** XP due pour « amount » objets « result » sortis d'un four de type « furnace », partie décimale tirée au sort. */
    private int allowed(Material furnace, Material result, int amount) {
        if (amount <= 0) {
            return 0;
        }
        double perItem = recipes.getOrDefault(furnace, Map.of()).getOrDefault(result, 0f);
        Double fixed = xpPerItem.get(result);
        if (fixed != null) {
            perItem = Math.min(perItem, fixed);
        }
        double total = amount * perItem;
        int whole = (int) Math.floor(total);
        if (total - whole > 0 && ThreadLocalRandom.current().nextDouble() < total - whole) {
            whole++;
        }
        return whole;
    }

    private static Map<Material, Map<Material, Float>> readRecipes() {
        Map<Material, Map<Material, Float>> byFurnace = new EnumMap<>(Material.class);
        Iterator<Recipe> it = Bukkit.recipeIterator();
        while (it.hasNext()) {
            if (!(it.next() instanceof CookingRecipe<?> cooking)) {
                continue;
            }
            for (Map.Entry<Material, Class<?>> type : FURNACES.entrySet()) {
                if (type.getValue().isInstance(cooking)) {
                    byFurnace.computeIfAbsent(type.getKey(), k -> new EnumMap<>(Material.class))
                            .merge(cooking.getResult().getType(), cooking.getExperience(), Math::max);
                }
            }
        }
        return byFurnace;
    }

    @Override
    protected List<String> subcommands() {
        return List.of("furnacexp");
    }

    @Override
    protected void command(String sub, CommandSender sender, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("stats")) {
            send(sender, "usage");
            return;
        }
        send(sender, "stats", "given", String.valueOf(given.sum()), "refused", String.valueOf(refused.sum()));
    }

    @Override
    protected List<String> complete(String sub, CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("stats") : List.of();
    }
}
