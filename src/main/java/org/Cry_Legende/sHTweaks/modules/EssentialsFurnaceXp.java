package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import org.Cry_Legende.socle.NomsJeu;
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
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.SmokingRecipe;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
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
 * est le seul autre bloc du jeu qui lance cet événement simple) ou quand la sortie part d'une touche de chiffre. Au premier événement, la part du joueur est fixée :
 * objets sortis × XP de leur recette. Le jeu vide la réserve du four à la première prise : les objets encore dans la case
 * de sortie comptent donc tout de suite, sinon un joueur qui prend sa pile en deux fois perdrait l'XP de la seconde.
 * Chaque événement prend dans cette part ce qu'il peut, jamais plus que ce que le four gardait ; le reste est perdu. Un
 * four cassé par un joueur rend l'XP des objets de sa case de sortie, qui tombent au sol ; détruit autrement (explosion,
 * outil d'édition), il ne rend rien.
 * <p>
 * Versements : furnacexp-versements.yml (à côté de config.yml) liste des joueurs et des points d'XP à leur verser à leur
 * prochaine connexion, par « exp give » (la ligne « +X EXP (/exp) » habituelle), après le message furnacexp.versement.
 * Le crochet de démarrage qui allume la fonction y met l'XP qui attendait dans les fours de chaque île, pour son chef.
 * Une ligne disparaît du fichier une fois versée.
 */
public final class EssentialsFurnaceXp extends EssentialsFeature {

    private static final Map<Material, Class<?>> FURNACES = Map.of(
            Material.FURNACE, FurnaceRecipe.class,
            Material.SMOKER, SmokingRecipe.class,
            Material.BLAST_FURNACE, BlastingRecipe.class);

    /** Case de sortie d'un four. */
    private static final int OUTPUT = 2;

    /** Au-delà, les parts des ticks passés sont retirées (un four cassé sans XP gardée laisse la sienne). */
    private static final int MAX_SHARES = 256;

    private Map<Material, Double> xpPerItem = Map.of();
    /** Type de four, puis objet cuit : la plus grande XP des recettes qui le donnent. */
    private volatile Map<Material, Map<Material, Float>> recipes = Map.of();
    private final Map<Spot, Share> shares = new ConcurrentHashMap<>();
    private final LongAdder given = new LongAdder();
    private final LongAdder refused = new LongAdder();
    /** XP à verser à la prochaine connexion : joueur, points. */
    private final Map<UUID, Long> payments = new ConcurrentHashMap<>();
    /** Un versement a été fait depuis la dernière écriture du fichier. */
    private final AtomicBoolean paid = new AtomicBoolean();
    private static final String PAYMENTS = "furnacexp-versements.yml";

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
        readPayments();
        // Les recettes ajoutées par les plugins activés après SHTweaks n'existent qu'au premier tick
        track(Bukkit.getGlobalRegionScheduler().run(plugin, task -> recipes = readRecipes()));
    }

    private void readPayments() {
        payments.clear();
        File file = new File(plugin.getDataFolder(), PAYMENTS);
        if (!file.exists()) {
            return;
        }
        ConfigurationSection list = YamlConfiguration.loadConfiguration(file).getConfigurationSection("versements");
        if (list == null) {
            return;
        }
        for (String key : list.getKeys(false)) {
            try {
                long points = list.getLong(key);
                if (points > 0) {
                    payments.put(UUID.fromString(key), points);
                }
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning(PAYMENTS + " › " + key + " : UUID illisible, ignoré.");
            }
        }
        if (!payments.isEmpty()) {
            plugin.getLogger().info("furnacexp : " + payments.size() + " versement(s) d'XP en attente.");
        }
        if (reloading()) {
            Bukkit.getOnlinePlayers().forEach(this::pay);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        pay(event.getPlayer());
    }

    /** Verse au joueur l'XP qui l'attend, quelques secondes après sa connexion, puis l'enlève du fichier. */
    private void pay(Player player) {
        if (!payments.containsKey(player.getUniqueId())) {
            return;
        }
        track(Bukkit.getGlobalRegionScheduler().runDelayed(plugin, task -> {
            Long points = Bukkit.getPlayer(player.getUniqueId()) == player ? payments.remove(player.getUniqueId()) : null;
            if (points == null) {
                return;
            }
            send(player, "versement");
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                    "exp give " + player.getName() + " " + Math.min(points, Integer.MAX_VALUE));
            plugin.getLogger().info("furnacexp : " + points + " XP versés à " + player.getName() + ".");
            paid.set(true);
            Bukkit.getAsyncScheduler().runNow(plugin, written -> savePayments());
        }, 60));
    }

    @Override
    protected void unload() {
        savePayments();
    }

    /** Récrit la liste si un versement a été fait depuis la dernière écriture. */
    private synchronized void savePayments() {
        if (!paid.getAndSet(false)) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("XP à verser à la prochaine connexion (fonction furnacexp) : UUID du joueur, points.",
                "Une ligne disparaît une fois versée."));
        payments.forEach((id, points) -> yaml.set("versements." + id, points));
        try {
            DataFiles.write(new File(plugin.getDataFolder(), PAYMENTS).toPath(), yaml.saveToString());
        } catch (IOException e) {
            plugin.getLogger().warning("furnacexp : " + PAYMENTS + " non écrit (" + e.getMessage() + ").");
        }
    }

    @EventHandler
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        recipes = readRecipes();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTake(FurnaceExtractEvent event) {
        Block block = event.getBlock();
        apply(event, share(block, () -> {
            ItemStack rest = output(block);
            int waiting = rest != null && rest.getType() == event.getItemType() ? rest.getAmount() : 0;
            return allowed(block.getType(), event.getItemType(), event.getItemAmount() + waiting);
        }));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!FURNACES.containsKey(block.getType())) {
            return;
        }
        expect(block);
    }

    /**
     * Sortie prise avec une touche de chiffre ou celle de la seconde main : le jeu lance alors l'événement simple, sans dire ce
     * qui sort. La part du joueur est fixée juste avant.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwap(InventoryClickEvent event) {
        if ((event.getClick() == ClickType.NUMBER_KEY || event.getClick() == ClickType.SWAP_OFFHAND) && event.getSlot() == OUTPUT
                && event.getClickedInventory() instanceof FurnaceInventory furnace && furnace.getLocation() != null) {
            expect(furnace.getLocation().getBlock());
        }
    }

    /** La part de tout ce que contient la case de sortie, pour l'événement qui suit dans ce tick. */
    private void expect(Block block) {
        ItemStack rest = output(block);
        put(Spot.of(block), new Share(Bukkit.getCurrentTick(),
                rest == null ? 0 : allowed(block.getType(), rest.getType(), rest.getAmount())));
    }

    /** Ce qui se trouve dans la case de sortie du four, null si elle est vide. */
    private static ItemStack output(Block block) {
        ItemStack result = block.getState(false) instanceof Furnace furnace ? furnace.getInventory().getResult() : null;
        return result == null || result.isEmpty() ? null : result;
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
        return ThreadLocalRandom.current().nextDouble() < total - whole ? whole + 1 : whole;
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
