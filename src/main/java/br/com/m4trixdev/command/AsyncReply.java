package br.com.m4trixdev.command;

import br.com.m4trixdev.api.rank.RankException;
import org.bukkit.command.CommandSender;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Delivers the result of an asynchronous operation to a command sender on the server thread, turning expected
 * rejections into readable messages and logging everything else.
 */
final class AsyncReply {

    private final Executor mainThread;
    private final Logger logger;

    AsyncReply(Executor mainThread, Logger logger) {
        this.mainThread = mainThread;
        this.logger = logger;
    }

    /**
     * Like {@link #to}, for operations that validate their arguments before returning a future and may therefore
     * throw {@link IllegalArgumentException} right away.
     */
    <T> void call(CommandSender sender, Supplier<CompletableFuture<T>> operation, Consumer<? super T> onSuccess) {
        CompletableFuture<T> future;
        try {
            future = operation.get();
        } catch (IllegalArgumentException e) {
            Messages.error(sender, e.getMessage());
            return;
        }
        to(sender, future, onSuccess);
    }

    <T> void to(CommandSender sender, CompletableFuture<T> operation, Consumer<? super T> onSuccess) {
        operation.whenCompleteAsync((result, error) -> {
            if (error == null) {
                onSuccess.accept(result);
                return;
            }
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
            if (cause instanceof RankException || cause instanceof IllegalArgumentException) {
                Messages.error(sender, cause.getMessage());
            } else {
                logger.log(Level.SEVERE, "A command issued by " + sender.getName() + " failed", cause);
                Messages.error(sender, "Something went wrong. The error was written to the server log.");
            }
        }, mainThread);
    }
}
