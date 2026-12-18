package org.Cry_Legende.sHTweaks;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.Cry_Legende.sHTweaks.modules.SnowModule;
import org.bukkit.command.CommandSender;

import java.util.List;

/**
 * /snow, la commande du module snow. Elle passe par l'interface de commandes de Paper (comme /snow de WorldEdit, avec
 * lequel une commande de plugin.yml ne cohabite pas : le joueur sans la permission de WorldEdit ne la verrait pas).
 * Module coupé, la commande n'existe pas.
 */
final class SnowCommand {

    private SnowCommand() {
    }

    static void register(SHTweaks plugin, Commands registrar) {
        LiteralCommandNode<CommandSourceStack> node = Commands.literal("snow")
                .requires(source -> plugin.activeModule("snow") instanceof SnowModule
                        && source.getSender().hasPermission("shtweaks.snow.toggle"))
                .executes(context -> run(plugin, context.getSource().getExecutor() instanceof org.bukkit.entity.Player p
                        ? p : context.getSource().getSender(), new String[0]))
                .then(Commands.argument("arguments", StringArgumentType.greedyString())
                        .executes(context -> run(plugin, context.getSource().getSender(),
                                context.getArgument("arguments", String.class).split(" "))))
                .build();
        String description = plugin.messages() == null ? null : plugin.messages().text("snow.description");
        registrar.register(node, description == null ? "Active ou coupe la chute de neige." : description, List.of());
    }

    private static int run(SHTweaks plugin, CommandSender sender, String[] args) {
        if (plugin.activeModule("snow") instanceof SnowModule snow) {
            snow.run(sender, args);
        }
        return Command.SINGLE_SUCCESS;
    }
}
