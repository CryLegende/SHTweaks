package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.Module;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * Change d'outil pour le plus adapté de la hotbar quand le joueur clique sur un bloc ou frappe une entité. Chaque joueur
 * peut le couper pour lui (/autotool) ; la liste de ceux qui l'ont coupé est dans autotool/disabled_players.txt.
 * <p>
 * Les outils et les armes viennent des étiquettes du jeu : ceux d'une prochaine version suivent tout seuls. Le meilleur est
 * choisi d'après la vitesse de minage donnée par le serveur, sans ordre de matériaux à tenir ici.
 * <p>
 * Les clics arrivent de plusieurs fils à la fois : les réglages sont lus dans un instantané, la liste des joueurs est
 * concurrente et son écriture se fait hors du fil du serveur, une à la fois.
 */
public final class AutoToolModule extends Module implements CommandExecutor {

    /** Réglages lus du fichier du module ; remplacés d'un coup au rechargement. */
    private record Settings(boolean whitelist, Set<String> worlds, Set<Material> blacklist, String enabledText,
                            String disabledText, boolean disableForWand, Material wand) {

        boolean worldAllowed(World world) {
            return worlds.contains(world.getName()) == whitelist;
        }

        boolean isWand(Material material) {
            return material == wand;
        }
    }

    // Ensemble concurrent : lu par la sauvegarde asynchrone pendant que d'autres fils le modifient
    private final Set<UUID> disabledPlayers = ConcurrentHashMap.newKeySet();
    /** Un choix a changé depuis la dernière écriture de la liste. */
    private final AtomicBoolean unsaved = new AtomicBoolean();
    /** Faux si la liste n'a pas pu être lue : la récrire effacerait le choix de tous les autres. */
    private volatile boolean listRead;
    private volatile Settings settings;
    private File disabledFile;

    private final LongAdder clicks = new LongAdder();
    private final LongAdder hits = new LongAdder();
    private final LongAdder switches = new LongAdder();
    private final LongAdder sampled = new LongAdder();
    private final LongAdder sampledNanos = new LongAdder();
    private long startedAt;

    @Override
    protected void load(ConfigurationSection config) {
        String mode = config.getString("worlds.mode", "blacklist").toLowerCase(Locale.ROOT);
        Set<Material> blacklist = EnumSet.noneOf(Material.class);
        for (String name : config.getStringList("block-blacklist")) {
            Material material = NomsJeu.materiau(name, plugin.getLogger(), path("block-blacklist"));
            if (material != null) {
                blacklist.add(material);
            }
        }
        Material wand = NomsJeu.materiau(config.getString("options.wand-item"), plugin.getLogger(), path("options.wand-item"));
        settings = new Settings(mode.equals("whitelist"), Set.copyOf(new HashSet<>(config.getStringList("worlds.list"))),
                blacklist, config.getString("placeholders.status_enabled", "&aActivé"),
                config.getString("placeholders.status_disabled", "&cDésactivé"),
                config.getBoolean("options.disable-if-holding-golden-axe", true), wand);

        disabledFile = new File(plugin.getDataFolder(), "autotool/disabled_players.txt");
        loadDisabled();
        startedAt = System.nanoTime();
        bindCommand("autotool", this);
    }

    @Override
    protected void unload() {
        saveDisabled();
    }

    // ------------------------------------------------------------------ liste des joueurs

    private void loadDisabled() {
        try {
            for (String line : disabledFile.exists() ? Files.readAllLines(disabledFile.toPath()) : List.<String>of()) {
                try {
                    if (!line.isBlank()) {
                        disabledPlayers.add(UUID.fromString(line.strip()));
                    }
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning("autotool : UUID invalide dans " + disabledFile.getName() + " : " + line);
                }
            }
            listRead = true;
        } catch (IOException e) {
            plugin.getLogger().severe("autotool : lecture de " + disabledFile.getName()
                    + " impossible, les choix faits d'ici au prochain reload ne seront pas gardés : " + e.getMessage());
        }
        plugin.getLogger().info("autotool : " + disabledPlayers.size() + " joueur(s) l'ont désactivé.");
    }

    /** Récrit la liste si un choix a changé depuis la dernière écriture. */
    private synchronized void saveDisabled() {
        if (!listRead || !unsaved.getAndSet(false)) {
            return;
        }
        StringBuilder text = new StringBuilder();
        disabledPlayers.forEach(uuid -> text.append(uuid).append('\n'));
        try {
            DataFiles.write(disabledFile.toPath(), text.toString());
        } catch (IOException e) {
            plugin.getLogger().severe("autotool : écriture de " + disabledFile.getName() + " impossible : " + e.getMessage());
        }
    }

    private boolean isDisabled(Player player) {
        return disabledPlayers.contains(player.getUniqueId());
    }

    private void toggle(Player player) {
        UUID id = player.getUniqueId();
        if (disabledPlayers.remove(id)) {
            send(player, "toggle-enabled");
        } else {
            disabledPlayers.add(id);
            send(player, "toggle-disabled");
        }
        unsaved.set(true);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, this::saveDisabled);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            send(sender, "player-only");
            return true;
        }
        toggle(player);
        return true;
    }

    @Override
    protected String placeholder(Player player, String key) {
        if (!key.equals("status")) {
            return null;
        }
        Settings current = settings;
        return Couleurs.codes(isDisabled(player) ? current.disabledText() : current.enabledText());
    }

    // ------------------------------------------------------------------ événements

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        // Cet événement passe pour chaque clic de chaque joueur : seul le clic gauche sur un bloc compte
        if (event.getAction() != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!eligible(player)) {
            return;
        }
        clicks.increment();
        if ((System.nanoTime() >> 3 & 15) == 0) {
            long started = System.nanoTime();
            switchForBlock(player, block);
            sampled.increment();
            sampledNanos.add(System.nanoTime() - started);
        } else {
            switchForBlock(player, block);
        }
    }

    private void switchForBlock(Player player, Block block) {
        Settings current = settings;
        if (current.blacklist().contains(block.getType())) {
            return;
        }
        findAndSwitchToBestToolForBlock(current, player, block);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        // Seul le coup donné par le joueur compte : son armure à Épines blesse aussi en son nom, pendant qu'il fait autre chose
        if (event.getCause() != DamageCause.ENTITY_ATTACK || !(event.getDamager() instanceof Player player)
                || !(event.getEntity() instanceof LivingEntity)) {
            return;
        }
        if (!eligible(player)) {
            return;
        }
        hits.increment();
        findAndSwitchToBestWeapon(settings, player, event.getEntityType());
    }

    /** Le joueur est concerné : pas désactivé, ni créatif ni spectateur, monde permis, pas la baguette en main. */
    private boolean eligible(Player player) {
        if (isDisabled(player)) {
            return false;
        }
        GameMode mode = player.getGameMode();
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) {
            return false;
        }
        Settings current = settings;
        if (!current.worldAllowed(player.getWorld())) {
            return false;
        }
        // Si l'option est activée et que le joueur tient la baguette WorldEdit, on ne fait rien
        return !(current.disableForWand() && current.isWand(player.getInventory().getItemInMainHand().getType()));
    }

    // ------------------------------------------------------------------ choix de l'outil

    /** Une arme : épées, haches, lances et masse (les objets que les enchantements d'arme acceptent), et le trident. */
    private static boolean isWeapon(ItemStack item) {
        return Tag.ITEMS_ENCHANTABLE_WEAPON.isTagged(item.getType()) || item.getType() == Material.TRIDENT;
    }

    private static boolean isCorrectToolTypeForBlock(ItemStack tool, Block block) {
        Material toolMaterial = tool.getType();
        Material blockMaterial = block.getType();

        if (Tag.MINEABLE_PICKAXE.isTagged(blockMaterial)) {
            return Tag.ITEMS_PICKAXES.isTagged(toolMaterial);
        }
        if (Tag.MINEABLE_AXE.isTagged(blockMaterial)) {
            return Tag.ITEMS_AXES.isTagged(toolMaterial);
        }
        if (Tag.MINEABLE_SHOVEL.isTagged(blockMaterial)) {
            return Tag.ITEMS_SHOVELS.isTagged(toolMaterial);
        }
        if (Tag.MINEABLE_HOE.isTagged(blockMaterial)) {
            return Tag.ITEMS_HOES.isTagged(toolMaterial);
        }
        return blockMaterial == Material.TRIPWIRE ? toolMaterial == Material.SHEARS : cuts(tool, block);
    }

    /** Des cisailles, sur un bloc qu'elles coupent plus vite que la main (laine, toile d'araignée, feuilles, lianes...). */
    private static boolean cuts(ItemStack tool, Block block) {
        return tool.getType() == Material.SHEARS && block.getDestroySpeed(tool) > 1;
    }

    private void findAndSwitchToBestToolForBlock(Settings current, Player player, Block block) {
        PlayerInventory inventory = player.getInventory();
        ItemStack held = inventory.getItemInMainHand();
        int heldSlot = inventory.getHeldItemSlot();

        // Des feuilles ou des lianes se ramassent avec des cisailles : en main, elles ne cèdent pas la place à une houe ou une hache
        if (isCorrectToolTypeForBlock(held, block) || cuts(held, block)) {
            return;
        }

        int bestSlot = -1;
        float bestSpeed = 0.0f;
        for (int i = 0; i < 9; i++) {
            ItemStack item = inventory.getItem(i);
            if (item == null || item.getType() == Material.AIR) {
                continue;
            }
            // On ignore la baguette WorldEdit (options.wand-item) pour éviter les conflits
            if (current.isWand(item.getType())) {
                continue;
            }
            // Le bon type d'outil d'abord : la vitesse de minage ne se demande qu'à lui
            if (!isCorrectToolTypeForBlock(item, block)) {
                continue;
            }
            float speed = block.getDestroySpeed(item, true);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }
        if (bestSlot != -1 && bestSlot != heldSlot) {
            inventory.setHeldItemSlot(bestSlot);
            switches.increment();
        }
    }

    private void findAndSwitchToBestWeapon(Settings current, Player player, EntityType targetType) {
        PlayerInventory inventory = player.getInventory();
        ItemStack held = inventory.getItemInMainHand();
        int heldSlot = inventory.getHeldItemSlot();

        // Une arme en main reste ; seule la baguette WorldEdit laisse chercher une meilleure arme
        if (isWeapon(held) && !current.isWand(held.getType())) {
            return;
        }

        int bestSlot = -1;
        float bestScore = -1.0f;
        for (int i = 0; i < 9; i++) {
            ItemStack item = inventory.getItem(i);
            if (item == null || item.getType() == Material.AIR || current.isWand(item.getType())) {
                continue;
            }
            float score;
            if (Tag.ITEMS_SWORDS.isTagged(item.getType())) {
                score = 1000f + item.getEnchantmentLevel(Enchantment.SHARPNESS) * 100;
                if (Tag.ENTITY_TYPES_SENSITIVE_TO_SMITE.isTagged(targetType)) {
                    score += item.getEnchantmentLevel(Enchantment.SMITE) * 50;
                }
                if (Tag.ENTITY_TYPES_SENSITIVE_TO_BANE_OF_ARTHROPODS.isTagged(targetType)) {
                    score += item.getEnchantmentLevel(Enchantment.BANE_OF_ARTHROPODS) * 50;
                }
            } else if (Tag.ITEMS_AXES.isTagged(item.getType())) {
                score = 500f + item.getEnchantmentLevel(Enchantment.SHARPNESS) * 100;
            } else {
                continue;
            }
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        if (bestSlot != -1 && bestSlot != heldSlot) {
            inventory.setHeldItemSlot(bestSlot);
            switches.increment();
        }
    }

    // ------------------------------------------------------------------ commande d'administration

    private String stats() {
        long n = sampled.sum();
        return String.format(Locale.ROOT,
                "%d min, %d clics sur un bloc examinés (%.2f µs chacun, un sur 16 mesuré), %d coups sur une entité, %d changements d'objet, %d joueurs l'ont coupé",
                (System.nanoTime() - startedAt) / 60_000_000_000L, clicks.sum(), n == 0 ? 0.0 : sampledNanos.sum() / 1000.0 / n,
                hits.sum(), switches.sum(), disabledPlayers.size());
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("stats")) {
            send(sender, "stats", "stats", stats());
        } else {
            send(sender, "admin-usage");
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? List.of("stats") : List.of();
    }
}
