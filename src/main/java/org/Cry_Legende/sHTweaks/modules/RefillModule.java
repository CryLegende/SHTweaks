package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHTweaks.Module;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;

/**
 * Recharge de la main (modules/refill.yml) : quand un joueur pose, lance, mange ou utilise le dernier objet du stack qu'il
 * tient, le même objet pris dans son inventaire prend sa place, comme si son stack était plus grand. Chaque joueur la
 * coupe ou la remet dans /settings (/shtweaks refill) ; son choix est gardé sur lui.
 *
 * <p>Seul le jeu qui consomme l'objet déclenche la recharge : un clic droit dont l'usage de l'objet n'est pas refusé
 * (pose, lancer, poudre d'os, fusée...), un clic droit sur une entité (étiquette, nourriture d'élevage...) ou un aliment
 * mangé. Un objet lâché ou rangé dans le même tick annule la recharge. Les outils, armes et armures ne sont pas
 * suivis : ils s'usent sans se consommer, et un objet qui s'équipe d'un clic droit quitte la main sans être utilisé.</p>
 *
 * <p>Le stack de remplacement est cherché d'abord dans l'inventaire hors barre d'action (cases 9 à 35), puis, avec
 * hotbar, dans les autres cases de la barre d'action (jamais la case tenue en main). Il doit être identique à l'objet
 * utilisé ({@link ItemStack#isSimilar}). Avec SHInventoryPages, quand la page portée n'en a plus, une pile est prise
 * dans les autres pages du joueur ({@link RefillPages}) et une ligne de la barre d'action dit laquelle.</p>
 *
 * <p>À chaque recharge, la barre d'action dit aussi combien il reste de cet objet dans tout l'inventaire du joueur, autres
 * pages comprises. Le compte n'est fait qu'à ce moment-là, jamais à chaque bloc posé. Si un autre plugin vient d'y écrire
 * un message, la ligne attend qu'il ait été lu ({@link ActionBarSharing}), puis recompte.</p>
 *
 * <p>Les écouteurs ne font que noter la case à surveiller, sans lire les données du joueur : un aliment mangé arrive sur
 * le thread de son monde. Une seule tâche, sur le thread principal, contrôle à chaque tick les cases notées, une fois
 * l'objet consommé ; elle ne fait rien quand aucune case n'est notée. Le planificateur Bukkit passe avant la phase où
 * DivineMC fait tourner les mondes en parallèle.</p>
 */
public final class RefillModule extends Module {

    /** Cases de l'inventaire hors barre d'action, où le stack de remplacement est cherché en premier. */
    private static final int FIRST_STORAGE_SLOT = 9;
    private static final int LAST_STORAGE_SLOT = 35;
    /** Cases de la barre d'action, cherchées ensuite avec hotbar. */
    private static final int FIRST_HOTBAR_SLOT = 0;
    private static final int LAST_HOTBAR_SLOT = 8;
    /** Case de la seconde main dans l'inventaire du joueur. */
    private static final int OFF_HAND_SLOT = 40;

    /** Stack pris quand l'inventaire en a plusieurs. */
    private enum StackChoice {
        LARGEST, SMALLEST, FIRST
    }

    /** Cases en attente de contrôle, par joueur : case → objet utilisé (quantité 1). */
    private final Map<UUID, Map<Integer, ItemStack>> pending = new ConcurrentHashMap<>();
    private NamespacedKey choiceKey;
    private NamespacedKey tipKey;
    private boolean defaultOn;
    /** Noms des mondes en minuscules ; vide : tous les mondes. */
    private Set<String> worlds;
    /** Réponse de worlds pour chaque nom de monde déjà vu : pas de mise en minuscules à chaque clic. */
    private final Map<String, Boolean> worldAllowed = new ConcurrentHashMap<>();
    private Set<Material> excluded;
    private StackChoice stackChoice;
    /** Chercher aussi dans les autres cases de la barre d'action quand le reste de l'inventaire n'a plus l'objet. */
    private boolean hotbar;
    private Sound sound;
    private float volume;
    private float pitch;
    /** Prise dans les autres pages de SHInventoryPages ; null sans lui, s'il est trop ancien, ou avec pages: false. */
    private RefillPages pages;
    /** Dire à chaque recharge combien il reste de l'objet (remaining). */
    private boolean remaining;
    /** Piles restantes à partir desquelles le texte change de ton ; 0 : jamais. */
    private int lowStacks;
    /** refill.remaining et refill.remaining-low, découpés une fois. */
    private TextTemplate remainingText;
    private TextTemplate remainingLowText;

    /** Une ligne de la barre d'action qui attend la fin du message d'un autre plugin : elle part au tick « at ». */
    private record Waiting(ItemStack item, int slot, int page, int at) {
    }

    /** La ligne en attente de chaque joueur, une au plus. */
    private final Map<UUID, Waiting> waiting = new ConcurrentHashMap<>();
    /** Barre d'action refill.from-page déjà mise en forme, par numéro de page (vide : rien à envoyer). */
    private final Map<Integer, Component> fromPageBars = new ConcurrentHashMap<>();

    // Coût mesuré, donné par /shtweaks refill stats et écrit dans la console à l'arrêt du module
    private long startedAt;
    private final LongAdder watches = new LongAdder();
    private final LongAdder watchNanos = new LongAdder();
    private final LongAdder checks = new LongAdder();
    private final LongAdder checkNanos = new LongAdder();
    private final LongAdder refills = new LongAdder();
    private final LongAdder pageCalls = new LongAdder();
    private final LongAdder pageNanos = new LongAdder();
    private final LongAdder pageRefills = new LongAdder();
    private final LongAdder counts = new LongAdder();
    private final LongAdder countNanos = new LongAdder();

    @Override
    protected void load(ConfigurationSection config) {
        choiceKey = new NamespacedKey(plugin, "refill");
        tipKey = new NamespacedKey(plugin, "refill-tip");
        defaultOn = config.getBoolean("default-on", true);
        worlds = config.getStringList("worlds").stream()
                .map(world -> world.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        excluded = Materials.parse(config.getStringList("excluded"), plugin.getLogger(), path("excluded"));
        stackChoice = stackChoice(config.getString("stack-choice", "LARGEST"));
        hotbar = config.getBoolean("hotbar", true);
        String soundName = config.getString("sound.name", "");
        sound = Sounds.sound(soundName);
        if (sound == null && !Sounds.silent(soundName)) {
            warn("sound.name", "son « " + soundName + " » inconnu, aucun son.");
        }
        volume = (float) Math.max(0.0, config.getDouble("sound.volume", 0.7));
        pitch = (float) Math.clamp(config.getDouble("sound.pitch", 1.0), 0.5, 2.0);
        remaining = config.getBoolean("remaining.enabled", true);
        lowStacks = Math.max(0, config.getInt("remaining.low-stacks", 1));
        remainingText = new TextTemplate(message("remaining"));
        remainingLowText = new TextTemplate(message("remaining-low"));
        pages = null;
        if (config.getBoolean("pages", true)) {
            Plugin inventoryPages = plugin.getServer().getPluginManager().getPlugin("SHInventoryPages");
            if (inventoryPages != null && inventoryPages.isEnabled()) {
                pages = RefillPages.create(inventoryPages, plugin.getLogger());
            }
        }
        startedAt = System.nanoTime();
        repeat(this::settleAll, 1L, 1L);
    }

    private StackChoice stackChoice(String raw) {
        try {
            return StackChoice.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            warn("stack-choice", "« " + raw + " » inconnu, LARGEST utilisé.");
            return StackChoice.LARGEST;
        }
    }

    @Override
    protected void unload() {
        pending.clear();
        waiting.clear();
        if (watches.sum() > 0) {
            plugin.getLogger().info("refill : " + stats());
        }
    }

    /** Résumé des compteurs depuis le démarrage du module. */
    private String stats() {
        return String.format(Locale.ROOT,
                "%d min, %d clics suivis (%.1f µs chacun), %d cases contrôlées (%.1f µs chacune), %d recharges dont %d "
                        + "depuis une autre page (%d recherches dans les pages, %.1f µs chacune), %d comptes de ce qui "
                        + "reste (%.1f µs chacun)",
                (System.nanoTime() - startedAt) / 60_000_000_000L,
                watches.sum(), average(watchNanos, watches),
                checks.sum(), average(checkNanos, checks),
                refills.sum() + pageRefills.sum(), pageRefills.sum(),
                pageCalls.sum(), average(pageNanos, pageCalls), counts.sum(), average(countNanos, counts));
    }

    private static double average(LongAdder nanos, LongAdder count) {
        long n = count.sum();
        return n == 0 ? 0.0 : nanos.sum() / 1000.0 / n;
    }

    // --- Ce qui peut finir un stack ---

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        // Un clic dans le vide arrive « annulé » (aucun bloc visé) : seul l'usage de l'objet compte
        Action action = event.getAction();
        if ((action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK)
                && event.useItemInHand() != Event.Result.DENY) {
            watch(event.getPlayer(), event.getHand(), event.getItem());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        watch(player, event.getHand(), player.getInventory().getItem(event.getHand()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        watch(event.getPlayer(), event.getHand(), event.getItem());
    }

    // --- Ce qui annule la recharge : l'objet a quitté la main autrement ---

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        pending.remove(event.getWhoClicked().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        pending.remove(event.getWhoClicked().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
        waiting.remove(event.getPlayer().getUniqueId());
    }

    /** Note la case si l'objet tenu est le dernier de son stack et peut être consommé. */
    private void watch(Player player, EquipmentSlot hand, ItemStack item) {
        // Le plus courant d'abord, sans rien allouer : stack de plus d'un objet, outil, objet exclu
        if (item == null || item.getAmount() != 1 || hand == null || excluded.contains(item.getType())
                || item.hasData(DataComponentTypes.MAX_DAMAGE)) {
            return;
        }
        if (item.hasData(DataComponentTypes.EQUIPPABLE)) {
            Equippable equippable = item.getData(DataComponentTypes.EQUIPPABLE);
            if (equippable != null && equippable.swappable()) {
                return;
            }
        }
        GameMode mode = player.getGameMode();
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR || !inWorld(player)) {
            return;
        }
        int slot = switch (hand) {
            case HAND -> player.getInventory().getHeldItemSlot();
            case OFF_HAND -> OFF_HAND_SLOT;
            default -> -1;
        };
        if (slot < 0) {
            return;
        }
        long started = System.nanoTime();
        // Copie : l'objet de l'événement suit le stack de la main, vide une fois consommé
        pending.computeIfAbsent(player.getUniqueId(), id -> new ConcurrentHashMap<>(2)).put(slot, item.asOne());
        watches.increment();
        watchNanos.add(System.nanoTime() - started);
    }

    private boolean inWorld(Player player) {
        return worlds.isEmpty() || worldAllowed.computeIfAbsent(player.getWorld().getName(),
                name -> worlds.contains(name.toLowerCase(Locale.ROOT)));
    }

    /** Tâche de chaque tick : les cases notées depuis le passage précédent, puis les lignes qui ont assez attendu. */
    private void settleAll() {
        if (!waiting.isEmpty()) {
            tellWaiting();
        }
        if (pending.isEmpty()) {
            return;
        }
        for (UUID id : pending.keySet()) {
            Map<Integer, ItemStack> slots = pending.remove(id);
            Player player = slots == null ? null : Bukkit.getPlayer(id);
            if (player != null) {
                settle(player, slots);
            }
        }
    }

    /** Thread principal : remplit chaque case notée restée vide avec le même objet pris dans l'inventaire. */
    private void settle(Player player, Map<Integer, ItemStack> slots) {
        long started = System.nanoTime();
        PlayerInventory inventory = player.getInventory();
        // Lu seulement pour une case vidée : le plus souvent l'objet n'a pas été consommé et rien d'autre n'est lu
        Boolean allowed = null;
        for (Map.Entry<Integer, ItemStack> entry : slots.entrySet()) {
            checks.increment();
            int slot = entry.getKey();
            ItemStack now = inventory.getItem(slot);
            if (now != null && !now.isEmpty()) {
                // L'objet n'a pas été consommé, ou la case est déjà reprise
                continue;
            }
            if (allowed == null) {
                allowed = canRefill(player);
            }
            if (!allowed) {
                break;
            }
            int from = source(inventory, entry.getValue(), slot);
            if (from >= 0) {
                ItemStack stack = inventory.getItem(from);
                inventory.setItem(slot, stack);
                inventory.setItem(from, null);
                refills.increment();
                refilled(player, entry.getValue(), slot, 0);
            } else if (pages != null) {
                fromOtherPage(player, inventory, slot, entry.getValue());
            }
        }
        checkNanos.add(System.nanoTime() - started);
    }

    /** La page portée n'a plus l'objet : une pile prise dans les autres pages, posée aussitôt dans la case vide. */
    private void fromOtherPage(Player player, PlayerInventory inventory, int slot, ItemStack wanted) {
        long started = System.nanoTime();
        RefillPages.Taken taken = pages.take(player, wanted);
        pageCalls.increment();
        pageNanos.add(System.nanoTime() - started);
        if (taken == null) {
            return;
        }
        // Retirée de sa page : posée tout de suite, la case est vide et rien d'autre ne tourne sur ce thread
        inventory.setItem(slot, taken.item());
        pageRefills.increment();
        refilled(player, wanted, slot, taken.page());
    }

    /** Joueur vivant, en survie ou aventure, dans un monde de la liste, recharge active pour lui. */
    private boolean canRefill(Player player) {
        GameMode mode = player.getGameMode();
        return !player.isDead() && mode != GameMode.CREATIVE && mode != GameMode.SPECTATOR && inWorld(player) && isOn(player);
    }

    /**
     * Case qui tient le même objet, selon stack-choice : l'inventaire hors barre d'action d'abord, puis, avec hotbar, les
     * autres cases de la barre (ni la case à remplir, ni celle tenue en main, que la seconde main ne vide pas) ; -1 s'il
     * n'y en a pas.
     */
    private int source(PlayerInventory inventory, ItemStack wanted, int target) {
        int from = best(inventory, wanted, FIRST_STORAGE_SLOT, LAST_STORAGE_SLOT, -1, -1);
        if (from < 0 && hotbar) {
            from = best(inventory, wanted, FIRST_HOTBAR_SLOT, LAST_HOTBAR_SLOT, target, inventory.getHeldItemSlot());
        }
        return from;
    }

    /** Case de first à last (sauf skipA et skipB) qui tient le même objet, selon stack-choice ; -1 s'il n'y en a pas. */
    private int best(PlayerInventory inventory, ItemStack wanted, int first, int last, int skipA, int skipB) {
        int best = -1;
        int bestAmount = 0;
        for (int slot = first; slot <= last; slot++) {
            if (slot == skipA || slot == skipB) {
                continue;
            }
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.isEmpty() || !item.isSimilar(wanted)) {
                continue;
            }
            int amount = item.getAmount();
            switch (stackChoice) {
                case FIRST -> {
                    return slot;
                }
                case LARGEST -> {
                    if (amount > bestAmount) {
                        best = slot;
                        bestAmount = amount;
                    }
                }
                case SMALLEST -> {
                    if (best < 0 || amount < bestAmount) {
                        best = slot;
                        bestAmount = amount;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Une recharge faite : l'astuce la première fois, le son s'il y en a un, puis la ligne de la barre d'action.
     *
     * @param page page d'où vient la pile, 0 quand elle vient de l'inventaire porté
     */
    private void refilled(Player player, ItemStack item, int slot, int page) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (!data.has(tipKey)) {
            data.set(tipKey, PersistentDataType.BYTE, (byte) 1);
            send(player, "tip");
        }
        if (sound != null) {
            player.playSound(player, sound, SoundCategory.PLAYERS, volume, pitch);
        }
        int held = ActionBarSharing.ticksHeld(player, plugin.getName());
        if (held > 0) {
            waiting.put(player.getUniqueId(), new Waiting(item, slot, page, Bukkit.getCurrentTick() + held));
        } else {
            tell(player, item, page);
        }
    }

    /** Envoie les lignes dont l'attente est finie, si le joueur a toujours cet objet dans cette case. */
    private void tellWaiting() {
        int now = Bukkit.getCurrentTick();
        for (Map.Entry<UUID, Waiting> entry : waiting.entrySet()) {
            Waiting line = entry.getValue();
            if (now < line.at() || !waiting.remove(entry.getKey(), line)) {
                continue;
            }
            Player player = Bukkit.getPlayer(entry.getKey());
            ItemStack held = player == null ? null : player.getInventory().getItem(line.slot());
            // Encore un autre message entre-temps : la ligne est abandonnée, la recharge suivante donnera le compte
            if (held != null && held.isSimilar(line.item()) && ActionBarSharing.ticksHeld(player, plugin.getName()) == 0) {
                tell(player, line.item(), line.page());
            }
        }
    }

    /** Barre d'action : la page d'où vient la pile, puis combien il reste de l'objet ; rien si les deux textes sont vides. */
    private void tell(Player player, ItemStack item, int page) {
        Component from = page <= 0 ? Component.empty()
                : fromPageBars.computeIfAbsent(page, number -> message("from-page", "page", String.valueOf(number)));
        Component left = remaining ? remainingLine(player, item) : Component.empty();
        boolean both = !from.equals(Component.empty()) && !left.equals(Component.empty());
        Component bar = both ? from.append(message("separator")).append(left) : left.equals(Component.empty()) ? from : left;
        if (!bar.equals(Component.empty())) {
            player.sendActionBar(bar);
        }
    }

    /** « Pierre taillée : il en reste 1 240 », pile en main comprise, d'un autre ton quand il n'en reste presque plus. */
    private Component remainingLine(Player player, ItemStack item) {
        if (remainingText.isEmpty() && remainingLowText.isEmpty()) {
            return Component.empty();
        }
        long started = System.nanoTime();
        int count = count(player, item);
        counts.increment();
        countNanos.add(System.nanoTime() - started);
        TextTemplate text = count <= (long) lowStacks * item.getMaxStackSize() ? remainingLowText : remainingText;
        if (text.isEmpty()) {
            return Component.empty();
        }
        // Le nom que le joueur lit sur l'objet : celui d'une enclume, ou celui du jeu dans sa langue
        Component custom = item.getData(DataComponentTypes.CUSTOM_NAME);
        return text.fill("item", custom != null ? custom : Component.translatable(item),
                "count", Component.text(TextTemplate.grouped(count)));
    }

    /** Exemplaires de cet objet que le joueur a encore : toutes ses pages, ou l'inventaire porté et la seconde main. */
    private int count(Player player, ItemStack item) {
        int count = pages == null ? -1 : pages.count(player, item);
        if (count >= 0) {
            return count;
        }
        count = 0;
        PlayerInventory inventory = player.getInventory();
        for (int slot = FIRST_HOTBAR_SLOT; slot <= LAST_STORAGE_SLOT; slot++) {
            count += amount(inventory.getItem(slot), item);
        }
        return count + amount(inventory.getItem(OFF_HAND_SLOT), item);
    }

    private static int amount(ItemStack stack, ItemStack wanted) {
        return stack != null && stack.isSimilar(wanted) ? stack.getAmount() : 0;
    }

    private boolean isOn(Player player) {
        Byte choice = player.getPersistentDataContainer().get(choiceKey, PersistentDataType.BYTE);
        return choice == null ? defaultOn : choice != 0;
    }

    /** Active ou coupe la recharge pour un joueur : son choix est gardé sur lui, même si default-on change ensuite. */
    private void setOn(Player player, boolean on) {
        player.getPersistentDataContainer().set(choiceKey, PersistentDataType.BYTE, on ? (byte) 1 : (byte) 0);
        if (!on) {
            pending.remove(player.getUniqueId());
        }
        send(player, on ? "enabled" : "disabled");
    }

    @Override
    protected String placeholder(Player player, String key) {
        return key.equals("status") ? isOn(player) ? "enabled" : "disabled" : null;
    }

    @Override
    protected boolean hasCommand() {
        return true;
    }

    @Override
    protected void command(CommandSender sender, String[] args) {
        String action = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        if (action.equals("stats") && args.length == 1) {
            send(sender, "stats", "stats", stats());
            return;
        }
        if (args.length != 2 || !List.of("on", "off", "toggle").contains(action)) {
            send(sender, "usage");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            send(sender, "player-not-found", "player", args[1]);
            return;
        }
        boolean on = action.equals("toggle") ? !isOn(target) : action.equals("on");
        setOn(target, on);
        if (sender != target) {
            send(sender, on ? "player-enabled" : "player-disabled", "player", target.getName());
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return List.of("on", "off", "toggle", "stats");
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("stats")) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
