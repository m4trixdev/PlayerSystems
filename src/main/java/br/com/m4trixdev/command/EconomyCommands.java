package br.com.m4trixdev.command;

import br.com.m4trixdev.api.PlayerSystemsApi;
import br.com.m4trixdev.api.economy.EconomyService;
import br.com.m4trixdev.api.economy.TransactionResult;
import br.com.m4trixdev.api.economy.TransactionStatus;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * {@code /balance}, {@code /pay} and {@code /economy}.
 */
final class EconomyCommands {

    private static final String BALANCE = "playersystems.command.balance";
    private static final String BALANCE_OTHERS = "playersystems.command.balance.others";
    private static final String PAY = "playersystems.command.pay";
    private static final String ECONOMY = "playersystems.command.economy";

    private final PlayerSystemsApi api;
    private final EconomyService economy;
    private final Server server;
    private final AsyncReply reply;

    EconomyCommands(PlayerSystemsApi api, Server server, AsyncReply reply) {
        this.api = api;
        this.economy = api.economy();
        this.server = server;
        this.reply = reply;
    }

    LiteralCommandNode<CommandSourceStack> balance() {
        return Commands.literal("balance")
                .requires(source -> source.getSender().hasPermission(BALANCE))
                .executes(context -> {
                    CommandSender sender = context.getSource().getSender();
                    if (!(sender instanceof Player player)) {
                        Messages.error(sender, "Usage: /balance <player>");
                        return 0;
                    }
                    reply.to(sender, economy.balance(player.getUniqueId()), balance -> Messages.info(sender,
                            "Balance: " + balance.map(economy::format).orElse("no account")));
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.argument("player", StringArgumentType.word())
                        .requires(source -> source.getSender().hasPermission(BALANCE_OTHERS))
                        .suggests((context, builder) -> PlayerTarget.suggestOnline(server, builder))
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            withTarget(sender, StringArgumentType.getString(context, "player"), target ->
                                    reply.to(sender, economy.balance(target.id()), balance -> Messages.info(sender,
                                            target.name() + "'s balance: " + balance.map(economy::format).orElse("no account"))));
                            return Command.SINGLE_SUCCESS;
                        }))
                .build();
    }

    LiteralCommandNode<CommandSourceStack> pay() {
        return Commands.literal("pay")
                .requires(source -> source.getSender().hasPermission(PAY))
                .then(Commands.argument("player", StringArgumentType.word())
                        .suggests((context, builder) -> PlayerTarget.suggestOnline(server, builder))
                        .then(Commands.argument("amount", StringArgumentType.word())
                                .executes(this::executePay)))
                .build();
    }

    LiteralCommandNode<CommandSourceStack> economy() {
        return Commands.literal("economy")
                .requires(source -> source.getSender().hasPermission(ECONOMY))
                .then(adminOperation("give", true))
                .then(adminOperation("take", false))
                .build();
    }

    private int executePay(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        if (!(sender instanceof Player player)) {
            Messages.error(sender, "Only players can send money.");
            return 0;
        }
        Optional<BigDecimal> amount = parseAmount(sender, StringArgumentType.getString(context, "amount"));
        if (amount.isEmpty()) {
            return 0;
        }
        withTarget(sender, StringArgumentType.getString(context, "player"), target -> reply.to(sender,
                economy.transfer(player.getUniqueId(), target.id(), amount.get(), "pay command"),
                result -> {
                    if (!report(sender, result, target.name())) {
                        return;
                    }
                    String formatted = economy.format(amount.get());
                    Messages.success(sender, "Sent " + formatted + " to " + target.name() + ". Your balance: "
                            + economy.format(result.balance().orElseThrow()));
                    Player receiver = server.getPlayer(target.id());
                    if (receiver != null) {
                        Messages.success(receiver, "You received " + formatted + " from " + player.getName() + ".");
                    }
                }));
        return Command.SINGLE_SUCCESS;
    }

    private LiteralArgumentBuilder<CommandSourceStack> adminOperation(String name, boolean give) {
        return Commands.literal(name)
                .then(Commands.argument("player", StringArgumentType.word())
                        .suggests((context, builder) -> PlayerTarget.suggestOnline(server, builder))
                        .then(Commands.argument("amount", StringArgumentType.word())
                                .executes(context -> {
                                    CommandSender sender = context.getSource().getSender();
                                    Optional<BigDecimal> amount =
                                            parseAmount(sender, StringArgumentType.getString(context, "amount"));
                                    if (amount.isEmpty()) {
                                        return 0;
                                    }
                                    String reason = "/economy " + name + " by " + sender.getName();
                                    withTarget(sender, StringArgumentType.getString(context, "player"), target ->
                                            reply.to(sender, give
                                                            ? economy.deposit(target.id(), amount.get(), reason)
                                                            : economy.withdraw(target.id(), amount.get(), reason),
                                                    result -> {
                                                        if (report(sender, result, target.name())) {
                                                            Messages.success(sender, target.name() + "'s balance is now "
                                                                    + economy.format(result.balance().orElseThrow()) + ".");
                                                        }
                                                    }));
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private void withTarget(CommandSender sender, String name, Consumer<PlayerTarget> action) {
        PlayerTarget.resolveThen(server, api.profiles(), reply, sender, name, action);
    }

    private static Optional<BigDecimal> parseAmount(CommandSender sender, String input) {
        try {
            return Optional.of(new BigDecimal(input));
        } catch (NumberFormatException e) {
            Messages.error(sender, "'" + input + "' is not a valid amount.");
            return Optional.empty();
        }
    }

    /**
     * @return whether the operation succeeded; otherwise the sender has been told why it did not
     */
    private static boolean report(CommandSender sender, TransactionResult result, String targetName) {
        if (result.isSuccess()) {
            return true;
        }
        Messages.error(sender, switch (result.status()) {
            case INVALID_AMOUNT -> "Amounts must be positive, with at most two decimal places.";
            case ACCOUNT_NOT_FOUND -> "No account found for " + targetName + ".";
            case INSUFFICIENT_FUNDS -> "Not enough money.";
            case BALANCE_LIMIT_EXCEEDED -> targetName + "'s balance would go over the limit.";
            case SAME_ACCOUNT -> "You cannot send money to yourself.";
            case SUCCESS -> throw new IllegalStateException("Unreachable: " + TransactionStatus.SUCCESS);
        });
        return false;
    }
}
