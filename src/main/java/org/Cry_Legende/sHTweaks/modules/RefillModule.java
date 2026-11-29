package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;

/**
 * Recharge de la main (modules.refill) : quand un joueur pose, lance, mange ou utilise le dernier objet du stack qu'il
 * tient, le même objet pris dans son inventaire prend sa place, comme si son stack était plus grand. Chaque joueur la
 * coupe ou la remet dans /settings (/shtweaks refill) ; son choix est gardé sur lui.
 *
 * <p>Seul le jeu qui consomme l'objet déclenche la recharge : un clic droit dont l'usage de l'objet n'est pas refusé
 * (pose, lancer, poudre d'os, fusée...), un clic droit sur une entité (étiquette, nourriture d'élevage...) ou un aliment
 * mangé. Un objet lâché ou rangé dans le même tick annule la recharge. Les outils, armes et armures ne sont pas
 * suivis : ils s'usent sans se consommer, et un objet qui s'équipe d'un clic droit quitte la main sans être utilisé.</p>
 *
 * <p>Le stack de remplacement est pris dans l'inventaire hors barre d'action (cases 9 à 35) : les autres cases de la
 * barre ne sont jamais vidées. Il doit être identique à l'objet utilisé ({@link ItemStack#isSimilar}).</p>
 *
 * <p>Les écouteurs ne font que noter la case à surveiller, sans lire les données du joueur : un aliment mangé arrive sur
 * le thread de son monde. Le contrôle se fait sur le thread principal, au passage suivant du planificateur Bukkit, une
 * fois l'objet consommé ; DivineMC ne fait pas tourner les mondes pendant ce passage.</p>
 */
public final class RefillModule extends Module {

    /** Cases de l'inventaire hors barre d'action, où le stack de remplacement est cherché. */
    private static final int FIRST_STORAGE_SLOT = 9;
    private static final int LAST_STORAGE_SLOT = 35;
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
    private Sound sound;
    private float volume;
    private float pitch;
    /** Faux une fois le module coupé : un contrôle déjà prévu ne fait plus rien. */
    private volatile boolean active;

    // écrits dans la console à l'arrêt du module
    private final LongAdder checks = new LongAdder();
    private final LongAdder refills = new LongAdder();
    private final LongAdder nanos = new LongAdder();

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
        String soundName = config.getString("sound.name", "");
        sound = Sounds.sound(soundName);
        if (sound == null && soundName != null && !soundName.isBlank()) {
            plugin.getLogger().warning(path("sound.name") + " : son « " + soundName + " » inconnu, aucun son.");
        }
        volume = (float) Math.max(0.0, config.getDouble("sound.volume", 0.4));
        pitch = (float) Math.clamp(config.getDouble("sound.pitch", 1.0), 0.5, 2.0);
        active = true;
    }

    private StackChoice stackChoice(String raw) {
        try {
            return StackChoice.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            plugin.getLogger().warning(path("stack-choice") + " : « " + raw + " » inconnu, LARGEST utilisé.");
            return StackChoice.LARGEST;
        }
    }

    @Override
    protected void unload() {
        active = false;
        pending.clear();
        long checked = checks.sum();
        if (checked > 0) {
            plugin.getLogger().info(String.format(Locale.ROOT,
                    "refill : %d recharge(s) pour %d case(s) contrôlée(s), %.1f µs par contrôle en moyenne.",
                    refills.sum(), checked, nanos.sum() / 1000.0 / checked));
        }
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
    }

    /** Note la case si l'objet tenu est le dernier de son stack et peut être consommé. */
    private void watch(Player player, EquipmentSlot hand, ItemStack item) {
        if (item == null || item.getAmount() != 1 || hand == null || excluded.contains(item.getType())
                || item.hasData(DataComponentTypes.MAX_DAMAGE)) {
            return;
        }
        Equippable equippable = item.getData(DataComponentTypes.EQUIPPABLE);
        if (equippable != null && equippable.swappable()) {
            return;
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
        // Copie : l'objet de l'événement suit le stack de la main, vide une fois consommé
        ItemStack used = item.asOne();
        UUID id = player.getUniqueId();
        Map<Integer, ItemStack> fresh = new ConcurrentHashMap<>(2);
        Map<Integer, ItemStack> slots = pending.putIfAbsent(id, fresh);
        if (slots == null) {
            slots = fresh;
            plugin.getServer().getScheduler().runTask(plugin, () -> settle(player));
        }
        slots.put(slot, used);
    }

    private boolean inWorld(Player player) {
        return worlds.isEmpty() || worldAllowed.computeIfAbsent(player.getWorld().getName(),
                name -> worlds.contains(name.toLowerCase(Locale.ROOT)));
    }

    /** Thread principal : remplit chaque case notée restée vide avec le même objet pris dans l'inventaire. */
    private void settle(Player player) {
        Map<Integer, ItemStack> slots = pending.remove(player.getUniqueId());
        if (slots == null || !active || !player.isOnline()) {
            return;
        }
        long started = System.nanoTime();
        PlayerInventory inventory = player.getInventory();
        // Lu seulement pour une case vidée : le plus souvent l'objet n'a pas été consommé et rien d'autre n'est lu
        Boolean allowed = null;
        for (Map.Entry<Integer, ItemStack> entry : slots.entrySet()) {
            checks.increment();
            ItemStack now = inventory.getItem(entry.getKey());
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
            int from = source(inventory, entry.getValue());
            if (from < 0) {
                continue;
            }
            ItemStack stack = inventory.getItem(from);
            inventory.setItem(entry.getKey(), stack);
            inventory.setItem(from, null);
            refills.increment();
            refilled(player);
        }
        nanos.add(System.nanoTime() - started);
    }

    /** Joueur vivant, en survie ou aventure, dans un monde de la liste, recharge active pour lui. */
    private boolean canRefill(Player player) {
        GameMode mode = player.getGameMode();
        return !player.isDead() && mode != GameMode.CREATIVE && mode != GameMode.SPECTATOR && inWorld(player) && isOn(player);
    }

    /** Case de l'inventaire (hors barre d'action) qui tient le même objet, selon stack-choice ; -1 s'il n'y en a pas. */
    private int source(PlayerInventory inventory, ItemStack wanted) {
        int best = -1;
        int bestAmount = 0;
        for (int slot = FIRST_STORAGE_SLOT; slot <= LAST_STORAGE_SLOT; slot++) {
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

    /** Une recharge faite : l'astuce la première fois, puis le son s'il y en a un. */
    private void refilled(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (!data.has(tipKey)) {
            data.set(tipKey, PersistentDataType.BYTE, (byte) 1);
            send(player, "tip");
        }
        if (sound != null) {
            player.playSound(player, sound, SoundCategory.PLAYERS, volume, pitch);
        }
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
            return List.of("on", "off", "toggle");
        }
        if (args.length == 2) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
