package org.Cry_Legende.sHTweaks.loadingscreen;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

record Settings(
    boolean enabled,
    ClientVersion minimumClient,
    Set<String> excludedWorlds,
    List<String> excludedNamePrefixes,
    int chunkRadius,
    int maxWaitTicks,
    boolean debug) {

    static Settings load(ConfigurationSection config, Logger logger, String where) {
        ClientVersion minimum = ClientVersion.V_1_21_5;
        String wanted = config.getString("minimum-client-version", "1.21.5");
        boolean found = false;
        for (ClientVersion version : ClientVersion.values()) {
            if (version != ClientVersion.UNKNOWN && version.getReleaseName().equals(wanted)) {
                minimum = version;
                found = true;
                break;
            }
        }
        if (!found) {
            logger.warning(where + " › minimum-client-version : version « " + wanted + " » inconnue, 1.21.5 utilisée.");
        }
        // Below 1.21.5 the client has no loaded-confirmation packet, the screen stays for those clients
        if (!minimum.isNewerThanOrEquals(ClientVersion.V_1_21_5)) {
            logger.warning(where + " › minimum-client-version : " + wanted + " est plus ancienne que 1.21.5, 1.21.5 utilisée.");
            minimum = ClientVersion.V_1_21_5;
        }
        return new Settings(
            config.getBoolean("enabled", true),
            minimum,
            Set.copyOf(config.getStringList("excluded-worlds")),
            List.copyOf(config.getStringList("excluded-name-prefixes")),
            Math.max(0, Math.min(4, config.getInt("chunk-radius", 1))),
            Math.max(5, config.getInt("max-wait-ticks", 40)),
            config.getBoolean("debug", false));
    }
}
