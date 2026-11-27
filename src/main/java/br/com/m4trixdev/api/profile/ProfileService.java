package br.com.m4trixdev.api.profile;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Read access to player profiles.
 *
 * <p>Profiles of connected players are held in memory from login until disconnect. Other profiles are read from the
 * database on demand and kept for a short time.
 */
public interface ProfileService {

    /**
     * Returns the profile of a player whose data is currently loaded, which is the case from the moment their login
     * is accepted until they disconnect.
     */
    Optional<Profile> loaded(UUID playerId);

    boolean isLoaded(UUID playerId);

    /**
     * Finds a profile by UUID, whether or not the player is online. Completes with an empty optional for players
     * that never joined.
     */
    CompletableFuture<Optional<Profile>> find(UUID playerId);

    /**
     * Finds a profile by the last name it joined with, ignoring case. If several stored profiles share that name
     * (names can be reused after a name change), the most recently seen one is returned.
     */
    CompletableFuture<Optional<Profile>> findByName(String name);
}
