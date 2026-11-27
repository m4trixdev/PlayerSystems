package br.com.m4trixdev.command;

import br.com.m4trixdev.api.PlayerSystemsApi;
import br.com.m4trixdev.api.rank.Rank;
import br.com.m4trixdev.api.rank.RankService;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * {@code /rank}: manage ranks, their permissions and parents, and player membership.
 */
final class RankCommand {

    private static final String PERMISSION = "playersystems.command.rank";

    private final PlayerSystemsApi api;
    private final RankService ranks;
    private final Server server;
    private final AsyncReply reply;

    RankCommand(PlayerSystemsApi api, Server server, AsyncReply reply) {
        this.api = api;
        this.ranks = api.ranks();
        this.server = server;
        this.reply = reply;
    }

    LiteralCommandNode<CommandSourceStack> node() {
        return Commands.literal("rank")
                .requires(source -> source.getSender().hasPermission(PERMISSION))
                .then(Commands.literal("list").executes(this::list))
                .then(Commands.literal("info").then(rankArgument().executes(this::info)))
                .then(Commands.literal("create").then(rankName()
                        .executes(context -> create(context, 0))
                        .then(Commands.argument("weight", IntegerArgumentType.integer())
                                .executes(context -> create(context, IntegerArgumentType.getInteger(context, "weight"))))))
                .then(Commands.literal("delete").then(rankArgument().executes(context -> mutate(context,
                        () -> ranks.deleteRank(rank(context)), ignored -> "Deleted rank " + rank(context) + "."))))
                .then(Commands.literal("weight").then(rankArgument()
                        .then(Commands.argument("weight", IntegerArgumentType.integer()).executes(context -> mutate(context,
                                () -> ranks.setWeight(rank(context), IntegerArgumentType.getInteger(context, "weight")),
                                rank -> "Weight of " + rank.name() + " set to " + rank.weight() + ".")))))
                .then(Commands.literal("permission").then(rankArgument()
                        .then(Commands.literal("set").then(Commands.argument("node", StringArgumentType.word())
                                .executes(context -> setPermission(context, true))
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(context -> setPermission(context,
                                                BoolArgumentType.getBool(context, "value"))))))
                        .then(Commands.literal("unset").then(Commands.argument("node", StringArgumentType.word())
                                .suggests(this::suggestRankPermissions)
                                .executes(context -> mutate(context,
                                        () -> ranks.unsetPermission(rank(context), node(context)),
                                        rank -> "Removed " + node(context) + " from " + rank.name() + "."))))))
                .then(Commands.literal("parent").then(rankArgument()
                        .then(Commands.literal("add").then(rankArgument("parent").executes(context -> mutate(context,
                                () -> ranks.addParent(rank(context), parent(context)),
                                rank -> rank.name() + " now inherits from " + parent(context) + "."))))
                        .then(Commands.literal("remove").then(rankArgument("parent").executes(context -> mutate(context,
                                () -> ranks.removeParent(rank(context), parent(context)),
                                rank -> rank.name() + " no longer inherits from " + parent(context) + "."))))))
                .then(Commands.literal("player").then(Commands.argument("player", StringArgumentType.word())
                        .suggests((context, builder) -> PlayerTarget.suggestOnline(server, builder))
                        .executes(this::playerInfo)
                        .then(Commands.literal("add").then(rankArgument().executes(context -> membership(context, true))))
                        .then(Commands.literal("remove").then(rankArgument().executes(context -> membership(context, false))))))
                .build();
    }

    private int list(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String listing = ranks.ranks().stream()
                .sorted(Comparator.comparingInt(Rank::weight).reversed().thenComparing(Rank::name))
                .map(rank -> rank.name() + " (" + rank.weight() + ")")
                .collect(Collectors.joining(", "));
        Messages.info(sender, "Ranks: " + listing);
        return Command.SINGLE_SUCCESS;
    }

    private int info(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        String name = rank(context);
        findRank(name).ifPresentOrElse(rank -> {
            Messages.info(sender, "Rank " + rank.name() + ", weight " + rank.weight());
            Messages.info(sender, "Parents: " + (rank.parents().isEmpty() ? "none" : String.join(", ", sorted(rank.parents()))));
            if (rank.permissions().isEmpty()) {
                Messages.info(sender, "Permissions: none");
            }
            rank.permissions().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> Messages.info(sender, " - " + entry.getKey() + ": " + entry.getValue()));
        }, () -> Messages.error(sender, "Rank " + name + " does not exist."));
        return Command.SINGLE_SUCCESS;
    }

    private int create(CommandContext<CommandSourceStack> context, int weight) {
        return mutate(context, () -> ranks.createRank(rank(context), weight),
                rank -> "Created rank " + rank.name() + " with weight " + rank.weight() + ".");
    }

    private int setPermission(CommandContext<CommandSourceStack> context, boolean value) {
        return mutate(context, () -> ranks.setPermission(rank(context), node(context), value),
                rank -> "Set " + node(context) + " to " + value + " on " + rank.name() + ".");
    }

    private int playerInfo(CommandContext<CommandSourceStack> context) {
        CommandSender sender = context.getSource().getSender();
        PlayerTarget.resolveThen(server, api.profiles(), reply, sender, StringArgumentType.getString(context, "player"),
                target -> reply.to(sender, ranks.ranksOf(target.id()), held -> Messages.info(sender,
                        target.name() + "'s ranks: " + held.stream().map(Rank::name).collect(Collectors.joining(", ")))));
        return Command.SINGLE_SUCCESS;
    }

    private int membership(CommandContext<CommandSourceStack> context, boolean add) {
        CommandSender sender = context.getSource().getSender();
        String rank = rank(context);
        PlayerTarget.resolveThen(server, api.profiles(), reply, sender, StringArgumentType.getString(context, "player"),
                target -> reply.call(sender,
                        () -> add ? ranks.addPlayerRank(target.id(), rank) : ranks.removePlayerRank(target.id(), rank),
                        ignored -> Messages.success(sender, add
                                ? "Added " + target.name() + " to " + rank + "."
                                : "Removed " + target.name() + " from " + rank + ".")));
        return Command.SINGLE_SUCCESS;
    }

    private <T> int mutate(CommandContext<CommandSourceStack> context,
                           Supplier<CompletableFuture<T>> operation, Function<T, String> success) {
        CommandSender sender = context.getSource().getSender();
        reply.call(sender, operation, result -> Messages.success(sender, success.apply(result)));
        return Command.SINGLE_SUCCESS;
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> rankArgument() {
        return rankArgument("rank");
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> rankArgument(String name) {
        return Commands.argument(name, StringArgumentType.word()).suggests(this::suggestRanks);
    }

    /** A rank name that does not have to exist yet, so nothing is suggested. */
    private static RequiredArgumentBuilder<CommandSourceStack, String> rankName() {
        return Commands.argument("rank", StringArgumentType.word());
    }

    private CompletableFuture<Suggestions> suggestRanks(CommandContext<CommandSourceStack> context,
                                                        SuggestionsBuilder builder) {
        String typed = builder.getRemainingLowerCase();
        ranks.ranks().stream().map(Rank::name).filter(name -> name.startsWith(typed)).sorted().forEach(builder::suggest);
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestRankPermissions(CommandContext<CommandSourceStack> context,
                                                                  SuggestionsBuilder builder) {
        String typed = builder.getRemainingLowerCase();
        findRank(rank(context)).ifPresent(rank -> rank.permissions().keySet().stream()
                .filter(node -> node.startsWith(typed)).sorted().forEach(builder::suggest));
        return builder.buildFuture();
    }

    /**
     * Looks a rank up by what the sender typed. Unlike {@link RankService#rank}, an invalid name simply matches
     * nothing, which is what display and suggestion code wants.
     */
    private Optional<Rank> findRank(String typed) {
        String name = typed.toLowerCase(Locale.ROOT);
        return ranks.ranks().stream().filter(rank -> rank.name().equals(name)).findFirst();
    }

    private static String rank(CommandContext<CommandSourceStack> context) {
        return StringArgumentType.getString(context, "rank");
    }

    private static String parent(CommandContext<CommandSourceStack> context) {
        return StringArgumentType.getString(context, "parent");
    }

    private static String node(CommandContext<CommandSourceStack> context) {
        return StringArgumentType.getString(context, "node");
    }

    private static List<String> sorted(Collection<String> values) {
        return values.stream().sorted().toList();
    }
}
