package org.Cry_Legende.sHTweaks.modules;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.Cry_Legende.socle.ConversionObjets;
import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.GameRules;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Garde-fous sur les nouveautés du jeu qui cassent l'économie ou le gameplay d'Opale : crafter, golem de cuivre, ghast
 * heureux, bundle, cube de soufre, lances, potions 1.21, barre de localisation et marchand ambulant.
 * <p>
 * Les interrupteurs sont lus d'un bloc au démarrage et au rechargement ; les évènements arrivent de plusieurs fils de
 * région et lisent {@link #rules} sans verrou.
 */
final class EssentialsGardeFous extends EssentialsFeature {

    // Apparitions laissées aux admins
    private static final Set<SpawnReason> ADMIN = EnumSet.of(SpawnReason.COMMAND, SpawnReason.CUSTOM, SpawnReason.SPAWNER_EGG);

    // Remplissage d'un bundle : les menus des plugins qui ignorent ces actions laissent sortir leurs objets ; vider un
    // bundle reste possible pour récupérer son contenu
    private static final Set<InventoryAction> BUNDLE_FILL = EnumSet.of(InventoryAction.PICKUP_ALL_INTO_BUNDLE,
            InventoryAction.PICKUP_SOME_INTO_BUNDLE, InventoryAction.PLACE_ALL_INTO_BUNDLE, InventoryAction.PLACE_SOME_INTO_BUNDLE);

    /** Réglages de la section, remplacés d'un bloc. */
    private record Rules(boolean crafter, boolean copperGolem, boolean happyGhast, boolean bundle, boolean sulfurCube,
                         double spearMax, boolean spearLoot, boolean locatorBar, boolean wanderingTrader,
                         Set<PotionType> potions) {
    }

    private volatile Rules rules;
    private ConversionObjets elan;

    @Override
    protected void load(ConfigurationSection config) {
        Set<PotionType> potions = EnumSet.noneOf(PotionType.class);
        for (String name : config.getStringList("potions-bloquees")) {
            PotionType potion = NomsJeu.chercher(RegistryAccess.registryAccess().getRegistry(RegistryKey.POTION), name,
                    plugin.getLogger(), path("potions-bloquees"), "potion");
            if (potion != null) {
                potions.add(potion);
            }
        }
        rules = new Rules(config.getBoolean("bloquer-crafter"), config.getBoolean("bloquer-golem-cuivre"),
                config.getBoolean("bloquer-ghast-heureux"), config.getBoolean("bloquer-bundle"),
                config.getBoolean("bloquer-cube-soufre"), config.getDouble("lance-degats-max-joueur", 0.0),
                config.getBoolean("bloquer-lances-butin", true), config.getBoolean("barre-localisation", false),
                config.getBoolean("bloquer-marchand-ambulant", true), Set.copyOf(potions));
        plugin.getServer().getWorlds().forEach(this::applyGameRules);
        if (config.getBoolean("retirer-elan", true)) {
            List<Material> carriers = new ArrayList<>(Tag.ITEMS_SPEARS.getValues());
            carriers.add(Material.ENCHANTED_BOOK);
            elan = new ConversionObjets(plugin, carriers, (item, holder) -> withoutLunge(item));
        }
    }

    @Override
    protected void unload() {
        if (elan != null) {
            elan.arreter();
        }
    }

    private void applyGameRules(World world) {
        Rules r = rules;
        world.setGameRule(GameRules.LOCATOR_BAR, r.locatorBar());
        // Marchand ambulant : plus d'apparition naturelle (règle vanilla spawn_wandering_traders)
        world.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, !r.wanderingTrader());
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        applyGameRules(event.getWorld());
    }

    // ---- Crafter ----

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onPlace(BlockPlaceEvent event) {
        Rules r = rules;
        Material type = event.getBlockPlaced().getType();
        if (type == Material.CRAFTER && r.crafter()) {
            event.setCancelled(true);
            send(event.getPlayer(), "crafter");
        } else if (type == Material.DRIED_GHAST && r.happyGhast()) {
            event.setCancelled(true);
            send(event.getPlayer(), "ghast");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        if (rules.crafter()) {
            event.setCancelled(true);
        }
    }

    // ---- Bundle ----

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onBundleFill(InventoryClickEvent event) {
        if (BUNDLE_FILL.contains(event.getAction()) && rules.bundle() && event.getWhoClicked() instanceof Player player) {
            event.setCancelled(true);
            send(player, "bundle");
        }
    }

    // ---- Créatures ----

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        SpawnReason reason = event.getSpawnReason();
        if (ADMIN.contains(reason)) {
            return;
        }
        Rules r = rules;
        EntityType type = event.getEntityType();
        if ((type == EntityType.COPPER_GOLEM && r.copperGolem())
                || (type == EntityType.HAPPY_GHAST && r.happyGhast())
                || (type == EntityType.SULFUR_CUBE && r.sulfurCube())
                || (reason == SpawnReason.POTION_EFFECT && !r.potions().isEmpty())) {
            event.setCancelled(true);
        }
    }

    // Coup de hache sur une statue de golem de cuivre non cirée et non oxydée : le jeu la change en golem (raison
    // REANIMATE). Il retire la statue sans vérifier que le golem a pu apparaître, donc golem bloqué = statue perdue. On
    // annule le changement de bloc juste avant : la statue reste, la hache n'est pas abîmée.
    @EventHandler(ignoreCancelled = true)
    public void onStatueReanimate(EntityChangeBlockEvent event) {
        if (rules.copperGolem() && Tag.COPPER_GOLEM_STATUES.isTagged(event.getBlock().getType())
                && !Tag.COPPER_GOLEM_STATUES.isTagged(event.getTo())) {
            event.setCancelled(true);
        }
    }

    // ---- Lance ----

    // Le coup chargé d'une lance vaut floor(vitesse relative en blocs/s x multiplicateur) : un joueur très rapide (Speed
    // III permanent, monture, Lunge) pourrait tuer en un coup. Les dégâts bruts (avant armure) subis par un joueur sont
    // plafonnés ; les mobs et les boss ne sont pas concernés.
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onSpearHit(EntityDamageByEntityEvent event) {
        double max = rules.spearMax();
        if (max <= 0 || !(event.getEntity() instanceof Player)) {
            return;
        }
        if (event.getDamageSource().getDamageType() == DamageType.SPEAR && event.getDamage() > max) {
            event.setDamage(max);
        }
    }

    // Élan (Lunge) est désactivé sur le serveur : on le retire des lances et des livres qui l'ont, sans toucher au reste.
    // ConversionObjets passe sur l'inventaire, le coffre de l'End et les coffres ouverts ; la prise en main est
    // contrôlée en plus, pour les lances arrivées par une page d'inventaire. L'enclume ne peut pas le remettre.
    private static ItemStack withoutLunge(ItemStack item) {
        if (item == null) {
            return null;
        }
        if (item.getItemMeta() instanceof EnchantmentStorageMeta book && book.removeStoredEnchant(Enchantment.LUNGE)) {
            // Un livre qui ne portait qu'Élan redevient un livre ordinaire.
            if (!book.hasStoredEnchants()) {
                return new ItemStack(Material.BOOK);
            }
            item.setItemMeta(book);
            return item;
        }
        return Tag.ITEMS_SPEARS.isTagged(item.getType()) && item.removeEnchantment(Enchantment.LUNGE) > 0 ? item : null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpearHeld(PlayerItemHeldEvent event) {
        if (elan == null) {
            return;
        }
        ItemStack item = withoutLunge(event.getPlayer().getInventory().getItem(event.getNewSlot()));
        if (item != null) {
            event.getPlayer().getInventory().setItem(event.getNewSlot(), item);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSpearAnvil(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        if (elan == null || result == null || withoutLunge(result = result.clone()) == null) {
            return;
        }
        // Un livre qui n'apportait qu'Élan ne doit pas être consommé pour rien.
        ItemStack first = event.getInventory().getItem(0);
        boolean unchanged = first != null && first.getEnchantments().equals(result.getEnchantments());
        event.setResult(unchanged ? null : result);
    }

    // Des lances existent hors craft : un cavalier zombie apparu naturellement tient une lance en fer, les zombies et
    // piglins zombifiés en portent parfois, et l'équipement tombe à 8,5 % à la mort. Aucun réglage natif ne touche à
    // l'équipement codé en dur : on retire les lances du butin des mobs.
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onMobDeath(EntityDeathEvent event) {
        // Seulement les mobs : un porte-armure qui tombe rend la lance qu'on lui a posée. La lance du boss Creaking
        // (portée surchargée par attack_range) n'est jamais retirée, même ramassée puis relâchée par un mob.
        if (!(event.getEntity() instanceof Mob) || !rules.spearLoot()) {
            return;
        }
        event.getDrops().removeIf(item -> item != null && Tag.ITEMS_SPEARS.isTagged(item.getType())
                && !item.isDataOverridden(DataComponentTypes.ATTACK_RANGE));
    }

    // ---- Potions ----

    @EventHandler(ignoreCancelled = true)
    public void onBrew(BrewEvent event) {
        Set<PotionType> blocked = rules.potions();
        for (ItemStack result : event.getResults()) {
            if (result != null && result.getItemMeta() instanceof PotionMeta meta && blocked.contains(meta.getBasePotionType())) {
                event.setCancelled(true);
                event.getContents().getViewers().forEach(viewer -> {
                    if (viewer instanceof Player player) {
                        send(player, "potion");
                    }
                });
                return;
            }
        }
    }
}
