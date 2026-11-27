package br.com.m4trixdev.api.rank;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Ranks, their permissions and inheritance, and the ranks assigned to players.
 *
 * <p>Rank names are lower-case and match {@code [a-z0-9_-]{1,32}}; permission nodes are lower-case and match
 * {@code [a-z0-9_.-]{1,128}}. Arguments are normalized to lower case before validation, and invalid ones throw
 * {@link IllegalArgumentException} immediately.
 *
 * <p>All ranks are held in memory, so rank lookups are synchronous. Changes are written to the database first and
 * become visible in memory only after they commit. Mutations complete exceptionally with {@link RankException} when
 * the current state does not allow them.
 *
 * <p>Every player implicitly holds the default rank configured in {@code config.yml}.
 */
public interface RankService {

    Optional<Rank> rank(String name);

    Collection<Rank> ranks();

    Rank defaultRank();

    CompletableFuture<Rank> createRank(String name, int weight);

    CompletableFuture<Void> deleteRank(String name);

    CompletableFuture<Rank> setWeight(String rank, int weight);

    CompletableFuture<Rank> setPermission(String rank, String permission, boolean value);

    CompletableFuture<Rank> unsetPermission(String rank, String permission);

    CompletableFuture<Rank> addParent(String rank, String parent);

    CompletableFuture<Rank> removeParent(String rank, String parent);

    /**
     * Ranks assigned to the player, including the default rank, ordered by descending weight.
     */
    CompletableFuture<List<Rank>> ranksOf(UUID playerId);

    CompletableFuture<Void> addPlayerRank(UUID playerId, String rank);

    CompletableFuture<Void> removePlayerRank(UUID playerId, String rank);

    /**
     * Resolves a permission from the player's ranks only. This is the value PlayerSystems grants; the final result of
     * {@code Player#hasPermission} can still differ because of operator status or other permission plugins.
     *
     * @return {@code true} or {@code false} if a rank sets the permission, empty if none does
     */
    CompletableFuture<Optional<Boolean>> permissionValue(UUID playerId, String permission);
}
