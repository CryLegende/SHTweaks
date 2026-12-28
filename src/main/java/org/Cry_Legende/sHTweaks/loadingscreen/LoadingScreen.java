package org.Cry_Legende.sHTweaks.loadingscreen;

import com.github.retrooper.packetevents.PacketEvents;
import org.Cry_Legende.sHTweaks.SHTweaks;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.HandlerList;

import java.util.logging.Level;

/**
 * Supprime l'écran « Chargement du terrain » quand un joueur change de monde : le paquet de changement de monde n'est
 * pas envoyé au client, qui reste dans la même scène et arrive directement à destination. Pour que ça ne casse rien,
 * la fonction fait le travail que cet écran faisait : gravité du client coupée à l'arrivée puis rendue quand ses
 * chunks sont arrivés (ping/pong), serveur prévenu tout de suite que le client est prêt, entités de l'ancien monde
 * oubliées du client. Un changement de monde qui ne remplit pas toutes les conditions garde l'écran habituel.
 * <p>
 * Cette classe n'est chargée que si packetevents est là. Une instance par démarrage de la fonction.
 */
public final class LoadingScreen {

    private final SHTweaks plugin;
    private final Handoffs handoffs;
    private final PacketHook hook;
    private final EntityHook entityHook;
    private final ClientEntities entities;
    private final WorldChangeListener listener;
    private final boolean available;

    /**
     * Branche la fonction.
     *
     * @param config section loadingscreen de modules/essentials.yml
     * @param where  fichier et section, pour les avertissements
     */
    public LoadingScreen(SHTweaks plugin, ConfigurationSection config, String where) {
        this.plugin = plugin;
        Settings settings = Settings.load(config, plugin.getLogger(), where);
        ClientLoaded loaded = null;
        try {
            loaded = ClientLoaded.create();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Sans elle, un client qui n'envoie jamais son « chargé » serait ignoré du serveur pendant 3 secondes
            plugin.getLogger().log(Level.SEVERE, "loadingscreen : impossible de prévenir le serveur qu'un client est prêt, l'écran de chargement reste", e);
        }
        available = loaded != null;
        entities = new ClientEntities();
        handoffs = new Handoffs(plugin, loaded, entities, settings);
        hook = new PacketHook(handoffs);
        entityHook = new EntityHook(entities);
        listener = new WorldChangeListener(handoffs);
        PacketEvents.getAPI().getEventManager().registerListener(entityHook);
        PacketEvents.getAPI().getEventManager().registerListener(hook);
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
    }

    /** Débranche la fonction : chaque client qui attend encore retrouve sa gravité tout de suite. */
    public void stop() {
        PacketEvents.getAPI().getEventManager().unregisterListener(hook);
        PacketEvents.getAPI().getEventManager().unregisterListener(entityHook);
        HandlerList.unregisterAll(listener);
        handoffs.shutdown();
    }

    /** Faux quand le serveur ne laisse pas prévenir du chargement du client : l'écran de chargement reste. */
    public boolean available() {
        return available;
    }

    public long handled() {
        return handoffs.handled();
    }

    public long confirmed() {
        return handoffs.confirmed();
    }

    public long timeouts() {
        return handoffs.timeouts();
    }

    public long aborted() {
        return handoffs.aborted();
    }

    /** Trajets qui gardent l'écran à cause des mondes eux-mêmes, avec la raison et le nombre de fois. */
    public java.util.Map<String, Integer> kept() {
        return handoffs.kept();
    }

    public int active() {
        return handoffs.activeCount();
    }

    public long entitiesRemoved() {
        return entities.removed();
    }
}
