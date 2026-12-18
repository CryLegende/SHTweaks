package org.Cry_Legende.sHTweaks;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ce que chaque module classique reprend de l'ancien plugin qui faisait son travail : réglages, données et textes
 * de messages.yml qui diffèrent de ceux du jar. Les textes qui citent l'ancienne commande ou l'ancien fichier ne sont
 * pas repris : le module a les siens.
 */
final class RepriseSpecs {

    static final Reprise.Spec RACCOURCIS = new Reprise.Spec("raccourcis", "SHFKey",
            List.of(new Reprise.Part("touche-f", "SHFKey/config.yml", Set.of("list-max"), Map.of("actions.*.asOP", "as-op")),
                    new Reprise.Part("interaction", "SHTweaks/modules/playerinteract.yml", Set.of(), Map.of(), true)),
            Map.of("data.yml", "raccourcis/data.yml"),
            same("player-not-found", "mode-actuel", "mode-change", "mode-nom-menu", "mode-nom-teleportation",
                    "mode-nom-rien", "astuce", "astuce-menu"),
            Reprise::variables);

    static final Reprise.Spec JUMPPADS = new Reprise.Spec("jumppads", "SHJumpPads",
            List.of(new Reprise.Part(null, "SHJumpPads/config.yml", Set.of("prefix", "messages"), Map.of())),
            Map.of("jumppads.yml", "jumppads/pads.yml"),
            same("player-only", "not-a-pad", "invalid-target", "already-exists", "invalid-number", "max-power", "created",
                    "deleted", "broken", "set", "list-header", "list-line", "info", "info-direction-auto",
                    "info-particle-default", "usage-separator"),
            Reprise::variables);

    static final Reprise.Spec AUTOTOOL = new Reprise.Spec("autotool", "SHAutoTool",
            List.of(new Reprise.Part(null, "SHAutoTool/config.yml", Set.of("prefix", "messages"), Map.of())),
            Map.of("disabled_players.txt", "autotool/disabled_players.txt"),
            same("toggle-enabled", "toggle-disabled", "player-only"),
            Reprise::variables);

    static final Reprise.Spec CUSTOMCRAFTING = new Reprise.Spec("customcrafting", "SHCustomCrafting",
            List.of(new Reprise.Part(null, "SHCustomCrafting/config.yml", Set.of("prefix", "messages"), Map.of())),
            Map.of(),
            same("craft-blocked", "list-header", "list-recipe", "list-book", "list-blocked", "list-none", "list-vanilla",
                    "list-unknown", "problem-blocked-invalid", "problem-recipe-invalid", "problem-unknown-result",
                    "problem-missing-shape", "problem-invalid-ingredient", "problem-unknown-ingredient", "problem-refused"),
            Reprise::variables);

    static final Reprise.Spec ISLANDQUEUE = new Reprise.Spec("islandqueue", "SHIslandQueue",
            List.of(new Reprise.Part(null, "SHIslandQueue/config.yml", Set.of("prefix", "messages"), Map.of())),
            Map.of(),
            same("added-to-queue", "creation-in-progress", "creation-successful", "creation-failed", "already-in-queue",
                    "already-has-island", "player-offline", "no-default-schematic", "list-empty", "list-header", "list-line"),
            Reprise::variables);

    static final Reprise.Spec SNOW = new Reprise.Spec("snow", "SHSnow",
            List.of(new Reprise.Part(null, "SHSnow/config.yml", Set.of(), Map.of())),
            Map.of(),
            same("enabled", "disabled", "players-only"),
            Reprise::variables);

    static final Reprise.Spec APPLETREE = new Reprise.Spec("appletree", "SHAppleTree",
            List.of(new Reprise.Part(null, "SHAppleTree/config.yml", Set.of(), Map.of())),
            Map.of(),
            same("players-only", "save-success", "no-item-in-hand", "invalid-chance", "invalid-name", "tab-name",
                    "tab-chance", "list-header", "list-origin-on", "list-origin-off", "list-empty", "list-item",
                    "list-item-custom", "remove-success"),
            Reprise::variables);

    static final List<Reprise.Spec> ALL = List.of(RACCOURCIS, JUMPPADS, AUTOTOOL, CUSTOMCRAFTING, ISLANDQUEUE, SNOW, APPLETREE);

    private RepriseSpecs() {
    }

    private static Map<String, String> same(String... keys) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String key : keys) {
            map.put(key, key);
        }
        return map;
    }
}
