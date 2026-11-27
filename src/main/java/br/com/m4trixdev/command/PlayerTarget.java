package br.com.m4trixdev.command;

import br.com.m4trixdev.api.profile.ProfileService;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * A player named in a command, online or not.
 *
 * <p>Offline names are resolved against PlayerSystems' own profiles rather than {@code Server#getOfflinePlayer},
 * which may block on a request to Mojang for names the server has never seen.
 */
record PlayerTarget(UUID id, String name) {

    static CompletableFuture<Optional<PlayerTarget>> resolve(Server server, ProfileService profiles, String name) {
        Player online = server.getPlayerExact(name);
        if (online != null) {
            return CompletableFuture.completedFuture(Optional.of(new PlayerTarget(online.getUniqueId(), online.getName())));
        }
        return profiles.findByName(name).thenApply(profile -> profile.map(p -> new PlayerTarget(p.id(), p.name())));
    }

    /**
     * Resolves the name and runs the action with the result on the server thread, or tells the sender that no such
     * player exists.
     */
    static void resolveThen(Server server, ProfileService profiles, AsyncReply reply, CommandSender sender,
                            String name, Consumer<PlayerTarget> action) {
        reply.to(sender, resolve(server, profiles, name), target -> {
            if (target.isEmpty()) {
                Messages.error(sender, "No player named " + name + " has joined this server.");
            } else {
                action.accept(target.get());
            }
        });
    }

    static CompletableFuture<Suggestions> suggestOnline(Server server, SuggestionsBuilder builder) {
        String typed = builder.getRemainingLowerCase();
        for (Player player : server.getOnlinePlayers()) {
            if (player.getName().toLowerCase(Locale.ROOT).startsWith(typed)) {
                builder.suggest(player.getName());
            }
        }
        return builder.buildFuture();
    }
}
