package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.socle.Dons;
import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;

/**
 * Récolte de l'île (modules/cropsloots.yml) : une culture mûre récoltée par un joueur a une chance de faire apparaître
 * une orbe d'expérience et une chance de donner un loot de cropsloots/loots.yml, tiré selon les poids de la culture.
 * Les blocs cassés passent tous par ici (générateurs compris) : la culture est trouvée d'un coup dans une table lue
 * au démarrage du module, et tout ce qui est partagé entre les fils de région est sûr.
 */
public final class CropsLootsModule extends Module {

    private static final List<String> SUBCOMMANDS = List.of("add", "remove", "list", "give", "reload", "stats");
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    // Leur âge ne dit que quand le bloc suivant pousse, jamais qu'elles sont mûres : elles ne rapportent rien
    private static final Set<Material> NEVER_RIPE = Set.of(Material.CACTUS, Material.SUGAR_CANE, Material.KELP);

    /** Nom d'un loot : une clé simple de loots.yml. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]+");

    /**
     * Réglages d'une culture.
     *
     * @param names      loots tirés au sort (poids &gt; 0), null : tous les loots, à chances égales
     * @param cumulative poids cumulés de names
     */
    private record Crop(int chanceExp, double chanceItem, int exp, String[] names, int[] cumulative) {

        /** Nom du loot tiré, ou null si la culture n'a aucun poids positif. */
        String pick(ThreadLocalRandom random) {
            int total = cumulative.length == 0 ? 0 : cumulative[cumulative.length - 1];
            if (total <= 0) {
                return null;
            }
            int roll = random.nextInt(total) + 1;
            for (int i = 0; i < cumulative.length; i++) {
                if (roll <= cumulative[i]) {
                    return names[i];
                }
            }
            return null;
        }
    }

    /** Récoltes récompensées d'un joueur depuis le dernier résumé écrit dans le journal. */
    private static final class Tally {
        final LongAdder harvests = new LongAdder();
        final LongAdder orbs = new LongAdder();
        final LongAdder exp = new LongAdder();
        final LongAdder loots = new LongAdder();
        volatile String name = "?";
    }

    private volatile Map<Material, Crop> crops = Map.of();
    private String logFolder;
    private long summaryMillis;
    private boolean lootLines;
    /** cropsloots.loot-found, découpé une fois. */
    private TextTemplate foundText;

    // Loots par nom, remplacés d'un bloc à chaque ajout ou retrait (lus sur les fils de région)
    private volatile Map<String, ItemStack> loots = Map.of();
    private volatile List<ItemStack> lootList = List.of();
    // loots.yml lu ; null s'il est illisible, pour ne jamais l'écraser avec une table vide
    private YamlConfiguration lootFile;
    private File file;
    private final List<String> unreadable = new ArrayList<>();
    private final List<String> unknownCrops = new ArrayList<>();

    private final Map<UUID, Tally> tallies = new ConcurrentHashMap<>();
    private volatile long lastSummary;

    // Mesure : cultures mûres traitées et temps passé sur elles depuis le démarrage du module
    private final LongAdder handled = new LongAdder();
    private final LongAdder handledNanos = new LongAdder();
    private final LongAdder found = new LongAdder();
    private long startedAt;

    @Override
    protected void load(ConfigurationSection config) {
        logFolder = config.getString("logs.folder", "SHCropsLoots");
        summaryMillis = Math.max(0, config.getLong("logs.summary-minutes", 10)) * 60_000L;
        lootLines = config.getBoolean("logs.loot-lines", true);
        foundText = new TextTemplate(message("loot-found"));
        crops = readCrops(config.getConfigurationSection("crops"));
        file = new File(plugin.getDataFolder(), "cropsloots/loots.yml");
        readLoots();
        crops.forEach((crop, settings) -> {
            for (String name : settings.names() == null ? new String[0] : settings.names()) {
                if (!loots.containsKey(name)) {
                    warn("crops." + crop + ".drops." + name, "aucun loot de ce nom dans cropsloots/loots.yml, sa part ne donne rien.");
                }
            }
        });
        plugin.getLogger().info("cropsloots : " + crops.size() + " culture(s) active(s), " + loots.size() + " loot(s).");
        lastSummary = System.currentTimeMillis();
        startedAt = System.nanoTime();
        // Une récolte ne s'écrit jamais ligne par ligne dans le journal : un résumé par joueur, toutes les N minutes
        repeatAsync(task -> {
            if (summaryMillis > 0 && System.currentTimeMillis() - lastSummary >= summaryMillis - 1000L) {
                writeSummary();
            }
        }, 1, 1, TimeUnit.MINUTES);
    }

    @Override
    protected void unload() {
        writeSummary();
        if (handled.sum() > 0) {
            plugin.getLogger().info("cropsloots : " + stats());
        }
    }

    private Map<Material, Crop> readCrops(ConfigurationSection section) {
        Map<Material, Crop> result = new EnumMap<>(Material.class);
        if (section == null) {
            return result;
        }
        for (String key : section.getKeys(false)) {
            ConfigurationSection crop = section.getConfigurationSection(key);
            if (crop == null || !crop.getBoolean("enabled", false)) {
                continue;
            }
            Material material = NomsJeu.materiau(key, null, null);
            if (material == null) {
                warn("crops." + key, "culture inconnue, ignorée.");
                unknownCrops.add(key);
                continue;
            }
            if (NEVER_RIPE.contains(material)) {
                warn("crops." + key, "cactus, canne à sucre et kelp ne rapportent rien (rien n'y distingue un bloc mûr) :"
                        + " culture ignorée, à retirer du fichier.");
                continue;
            }
            String[] names = null;
            int[] cumulative = null;
            ConfigurationSection drops = crop.getConfigurationSection("drops");
            if (drops != null) {
                List<String> picked = new ArrayList<>();
                List<Integer> sums = new ArrayList<>();
                int total = 0;
                for (String name : drops.getKeys(false)) {
                    int weight = drops.getInt(name, 0);
                    if (weight > 0) {
                        total += weight;
                        picked.add(name);
                        sums.add(total);
                    }
                }
                names = picked.toArray(String[]::new);
                cumulative = sums.stream().mapToInt(Integer::intValue).toArray();
            }
            result.put(material, new Crop(crop.getInt("chance-exp", 0), crop.getDouble("chance-item", 0.0),
                    crop.getInt("exp", 0), names, cumulative));
        }
        return Collections.unmodifiableMap(result);
    }

    // ------------------------------------------------------------------------------------------------ récolte

    // MONITOR : les protections d'île (SuperiorSkyblock2, WorldGuard...) annulent avant. Plus tôt, l'expérience et le
    // loot partiraient avant leur décision (récolter sur l'île d'un autre rapporterait sans fin).
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Material material = block.getType();
        Crop crop = crops.get(material);
        if (crop == null) {
            return;
        }
        long begin = System.nanoTime();
        Player player = event.getPlayer();
        if (ripe(block, material, player)) {
            reward(block, material, crop, player);
        }
        handled.increment();
        handledNanos.add(System.nanoTime() - begin);
    }

    /** Vrai si la culture compte : mûre (sans Toucher de soie) ou fruit d'une tige. */
    private boolean ripe(Block block, Material material, Player player) {
        BlockData data = block.getBlockData();
        if (data instanceof Ageable ageable) {
            if (ageable.getAge() < ageable.getMaximumAge()) {
                return false;
            }
            // Toucher de soie : la culture pourrait être reposée et recassée
            return !player.getInventory().getItemInMainHand().containsEnchantment(Enchantment.SILK_TOUCH);
        }
        if (material == Material.MELON || material == Material.PUMPKIN) {
            return grownOnStem(block, material == Material.MELON ? Material.ATTACHED_MELON_STEM : Material.ATTACHED_PUMPKIN_STEM);
        }
        return false;
    }

    /** Un fruit compte s'il tient à une tige attachée tournée vers lui (posé à la main, il n'en a pas). */
    private static boolean grownOnStem(Block fruit, Material stem) {
        for (BlockFace face : SIDES) {
            Block side = fruit.getRelative(face);
            if (side.getType() == stem && side.getBlockData() instanceof Directional directional
                    && directional.getFacing() == face.getOppositeFace()) {
                return true;
            }
        }
        return false;
    }

    private void reward(Block block, Material material, Crop crop, Player player) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Tally tally = tallies.computeIfAbsent(player.getUniqueId(), id -> new Tally());
        tally.name = player.getName();
        tally.harvests.increment();
        if (crop.chanceExp() > 0 && random.nextInt(100) < crop.chanceExp()) {
            tally.orbs.increment();
            tally.exp.add(crop.exp());
            int exp = crop.exp();
            block.getWorld().spawn(block.getLocation().add(0.5, 0.5, 0.5), ExperienceOrb.class, orb -> orb.setExperience(exp));
        }
        Map<String, ItemStack> table = loots;
        if (crop.chanceItem() <= 0 || table.isEmpty() || random.nextDouble() * 100 >= crop.chanceItem()) {
            return;
        }
        ItemStack loot;
        if (crop.names() != null) {
            String name = crop.pick(random);
            loot = name == null ? null : table.get(name);
        } else {
            List<ItemStack> list = lootList;
            loot = list.get(random.nextInt(list.size()));
        }
        if (loot == null) {
            return;
        }
        block.getWorld().dropItemNaturally(block.getLocation(), loot);
        tally.loots.increment();
        found.increment();
        if (lootLines) {
            Location at = block.getLocation();
            Journal.write(logFolder, "loots", player.getName() + " : loot sur " + material + " en " + at.getWorld().getName()
                    + " " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ());
        }
        // L'objet tombe parmi les récoltes : sans son nom, on ne le voit pas
        if (!foundText.isEmpty()) {
            player.sendMessage(foundText.fill("item", loot.effectiveName(), "count", Component.text(loot.getAmount())));
        }
        TrouvaillesModule.tell(player, block.getLocation().add(0.5, 0.5, 0.5), crop.chanceItem(), loot.effectiveName());
    }

    /** Une ligne par joueur qui a récolté depuis le dernier résumé. */
    private void writeSummary() {
        lastSummary = System.currentTimeMillis();
        for (Tally tally : tallies.values()) {
            long harvests = tally.harvests.sumThenReset();
            if (harvests == 0) {
                continue;
            }
            Journal.write(logFolder, "recoltes", tally.name + " : " + harvests + " récoltes, " + tally.orbs.sumThenReset()
                    + " orbes (" + tally.exp.sumThenReset() + " exp), " + tally.loots.sumThenReset() + " loots");
        }
        tallies.values().removeIf(tally -> tally.harvests.sum() == 0 && tally.loots.sum() == 0);
    }

    // ------------------------------------------------------------------------------------------------ loots.yml

    private synchronized void readLoots() {
        unreadable.clear();
        if (!file.exists()) {
            lootFile = new YamlConfiguration();
            publish(new TreeMap<>());
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            // Déjà vérifié par le plugin avant le démarrage du module : ne peut venir que d'un fichier changé entre-temps
            plugin.getLogger().severe("cropsloots/loots.yml illisible, aucun loot : " + e.getMessage());
            lootFile = null;
            publish(new TreeMap<>());
            return;
        }
        Map<String, ItemStack> read = new TreeMap<>();
        ConfigurationSection section = yaml.getConfigurationSection("loots");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                ItemStack item = yaml.getItemStack("loots." + key);
                if (item != null) {
                    read.put(key, item);
                } else {
                    plugin.getLogger().warning("cropsloots/loots.yml › loots." + key + " : objet illisible, ignoré.");
                    unreadable.add(key);
                }
            }
        }
        lootFile = yaml;
        publish(read);
    }

    private void publish(Map<String, ItemStack> table) {
        loots = Collections.unmodifiableMap(table);
        lootList = List.copyOf(table.values());
    }

    private enum Result {OK, NOT_FOUND, UNREADABLE, FAILED}

    private synchronized Result change(String name, ItemStack item) {
        if (lootFile == null) {
            return Result.UNREADABLE;
        }
        if (item == null && !loots.containsKey(name)) {
            return Result.NOT_FOUND;
        }
        lootFile.set("loots." + name, item);
        try {
            DataFiles.write(file.toPath(), lootFile.saveToString());
        } catch (IOException e) {
            plugin.getLogger().severe("Écriture de cropsloots/loots.yml impossible : " + e.getMessage());
            readLoots();
            return Result.FAILED;
        }
        Map<String, ItemStack> table = new TreeMap<>(loots);
        if (item == null) {
            table.remove(name);
        } else {
            table.put(name, item);
        }
        publish(table);
        return Result.OK;
    }

    // ------------------------------------------------------------------------------------------------ commande

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "add" -> add(sender, args);
            case "remove" -> remove(sender, args);
            case "list" -> list(sender);
            case "give" -> give(sender, args);
            case "reload" -> plugin.reloadModule(sender, id());
            case "stats" -> send(sender, "stats", "stats", stats());
            default -> send(sender, "usage");
        }
    }

    private void add(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            send(sender, "player-only");
            return;
        }
        if (args.length < 2) {
            send(sender, "usage-add");
            return;
        }
        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getType().isAir()) {
            send(sender, "hold-item");
            return;
        }
        // Un point dans le nom rangerait l'objet dans une sous-section de loots.yml, introuvable au chargement suivant
        if (!NAME.matcher(args[1]).matches()) {
            send(sender, "invalid-name");
            return;
        }
        // Copie : l'objet en main change (ou disparaît) dès que le joueur s'en sert
        switch (change(args[1], item.clone())) {
            case OK -> send(sender, "added", "name", args[1]);
            case UNREADABLE -> send(sender, "loots-unreadable");
            default -> send(sender, "save-failed");
        }
    }

    private void remove(CommandSender sender, String[] args) {
        if (args.length < 2) {
            send(sender, "usage-remove");
            return;
        }
        switch (change(args[1], null)) {
            case OK -> send(sender, "removed", "name", args[1]);
            case NOT_FOUND -> send(sender, "not-found", "name", args[1]);
            case UNREADABLE -> send(sender, "loots-unreadable");
            default -> send(sender, "save-failed");
        }
    }

    private void list(CommandSender sender) {
        Map<String, ItemStack> table = loots;
        if (table.isEmpty()) {
            send(sender, "list-empty");
            return;
        }
        send(sender, "list-header", "count", String.valueOf(table.size()), "crops", String.valueOf(crops.size()));
        for (Map.Entry<String, ItemStack> entry : table.entrySet()) {
            ItemStack item = entry.getValue();
            send(sender, "list-entry", "name", entry.getKey(), "item", item.getType().name().toLowerCase(Locale.ROOT),
                    "amount", String.valueOf(item.getAmount()));
        }
        if (!unreadable.isEmpty()) {
            send(sender, "list-unreadable", "names", String.join(", ", unreadable));
        }
        if (!unknownCrops.isEmpty()) {
            send(sender, "list-unknown-crops", "names", String.join(", ", unknownCrops));
        }
    }

    private void give(CommandSender sender, String[] args) {
        if (args.length < 2) {
            send(sender, "usage-give");
            return;
        }
        ItemStack loot = loots.get(args[1]);
        if (loot == null) {
            send(sender, "not-found", "name", args[1]);
            return;
        }
        Player target;
        if (args.length >= 3) {
            target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                send(sender, "player-not-found", "player", args[2]);
                return;
            }
        } else if (sender instanceof Player self) {
            target = self;
        } else {
            send(sender, "player-only");
            return;
        }
        Player receiver = target;
        // Comme /give : ce qui ne tient pas dans l'inventaire est posé sur le joueur, à son nom (sur son fil)
        receiver.getScheduler().run(plugin, task -> Dons.donner(receiver, loot), null);
        send(sender, "given", "name", args[1], "player", receiver.getName());
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return SUBCOMMANDS;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && (sub.equals("remove") || sub.equals("give"))) {
            return List.copyOf(loots.keySet());
        }
        if (args.length == 3 && sub.equals("give")) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }

    private String stats() {
        long n = handled.sum();
        double seconds = Math.max(1e-3, (System.nanoTime() - startedAt) / 1e9);
        return String.format(Locale.ROOT, "%d culture(s) traitée(s) en %.0f s, %d loot(s), %.2f µs par culture en moyenne",
                n, seconds, found.sum(), n == 0 ? 0.0 : handledNanos.sum() / 1000.0 / n);
    }

    /** Écrit dans SHLogs ; sans lui, rien n'est écrit (jamais dans la console : trop de lignes). */
    private static final class Journal {
        static void write(String folder, String file, String line) {
            if (Bukkit.getPluginManager().isPluginEnabled("SHLogs")) {
                JournalSHLogs.write(folder, file, line);
            }
        }
    }
}
