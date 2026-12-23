package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHTweaks.NomsJeu;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/** Réglages du module snow, lus une fois par chargement. */
record SnowSettings(
        List<String> worlds,
        List<Particle> particles,
        int particlesPerPlayer,
        double radius,
        double fallSpeed,
        int intervalTicks,
        boolean stopInRain,
        Set<Material> ignoredRoofBlocks,
        int roofCacheTicks,
        double maxDistance,
        double lodDistance,
        double lodFarFraction) {

    static SnowSettings load(ConfigurationSection config, Logger logger, String file) {
        List<Particle> particles = new ArrayList<>();
        for (String id : config.getStringList("particles")) {
            Particle particle = NomsJeu.particule(id, logger, file + " › particles");
            if (particle == null) {
                continue;
            }
            if (particle.getDataType() != Void.class) {
                logger.warning(file + " › particles : la particule " + id + " demande un réglage (couleur, bloc ou objet), ignorée.");
            } else {
                particles.add(particle);
            }
        }
        if (particles.isEmpty()) {
            logger.warning(file + " › particles : aucune particule utilisable, pas de neige.");
        }

        Set<Material> ignored = EnumSet.noneOf(Material.class);
        for (String id : config.getStringList("roof.ignored-blocks")) {
            Material material = Material.matchMaterial(id);
            if (material == null || !material.isBlock()) {
                logger.warning(file + " › roof.ignored-blocks : bloc inconnu « " + id + " ».");
            } else {
                ignored.add(material);
            }
        }

        return new SnowSettings(
                List.copyOf(config.getStringList("worlds")),
                List.copyOf(particles),
                Math.max(0, config.getInt("particles-per-player", 150)),
                Math.max(1, config.getDouble("radius", 25)),
                config.getDouble("fall-speed", 0.09),
                Math.max(1, config.getInt("interval-ticks", 11)),
                config.getBoolean("stop-in-rain", true),
                ignored,
                Math.max(1, config.getInt("roof.cache-seconds", 600)) * 20,
                Math.max(0, config.getDouble("max-distance", 32)),
                Math.max(0, config.getDouble("lod.distance", 0)),
                Math.min(1, Math.max(0, config.getDouble("lod.far-fraction", 1))));
    }
}
