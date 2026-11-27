package br.com.m4trixdev.command;

import br.com.m4trixdev.api.PlayerSystemsApi;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /playtime [player]}.
 */
final class PlaytimeCommand {

    private static final String PLAYTIME = "playersystems.command.playtime";
    private static final String PLAYTIME_OTHERS = "playersystems.command.playtime.others";

    private final PlayerSystemsApi api;
    private final Server server;
    private final AsyncReply reply;

    PlaytimeCommand(PlayerSystemsApi api, Server server, AsyncReply reply) {
        this.api = api;
        this.server = server;
        this.reply = reply;
    }

    LiteralCommandNode<CommandSourceStack> node() {
        return Commands.literal("playtime")
                .requires(source -> source.getSender().hasPermission(PLAYTIME))
                .executes(context -> {
                    CommandSender sender = context.getSource().getSender();
                    if (!(sender instanceof Player player)) {
                        Messages.error(sender, "Usage: /playtime <player>");
                        return 0;
                    }
                    reply.to(sender, api.sessions().totalPlaytime(player.getUniqueId()),
                            total -> Messages.info(sender, "Your playtime: " + Messages.duration(total)));
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.argument("player", StringArgumentType.word())
                        .requires(source -> source.getSender().hasPermission(PLAYTIME_OTHERS))
                        .suggests((context, builder) -> PlayerTarget.suggestOnline(server, builder))
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            PlayerTarget.resolveThen(server, api.profiles(), reply, sender,
                                    StringArgumentType.getString(context, "player"),
                                    target -> reply.to(sender, api.sessions().totalPlaytime(target.id()),
                                            total -> Messages.info(sender,
                                                    target.name() + "'s playtime: " + Messages.duration(total))));
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }
}
