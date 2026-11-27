package br.com.m4trixdev.profile;

import br.com.m4trixdev.api.profile.Profile;
import br.com.m4trixdev.api.profile.ProfileService;
import br.com.m4trixdev.cache.ExpiringCache;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

/**
 * Keeps the profiles of connected players in memory and serves everyone else from the database.
 *
 * <p>A profile is loaded once per player no matter how many connections need it: {@link #acquire} and
 * {@link #release} count holders, and the profile is dropped when the last one releases. Every acquire must be
 * matched by exactly one release, which is what lets a duplicate login keep the data the old connection loaded.
 *
 * <p>Profile data is written through to the database when it changes, so dropping a profile never loses anything.
 * In-memory copies change only in {@link #applyCommitted}, which runs on the database thread after the write
 * commits; offline lookups are cached the same way, which keeps every cached copy ordered after the write that
 * produced it.
 */
public final class ProfileRegistry implements ProfileService {

    private static final Duration OFFLINE_CACHE_TTL = Duration.ofMinutes(5);
    private static final int OFFLINE_CACHE_SIZE = 1_000;

    private static final class Slot {
        // Guarded by the map's per-key locking: only read or written inside compute calls.
        int holders;
        CompletableFuture<Profile> loading;
        final AtomicReference<Profile> current = new AtomicReference<>();
    }

    private final Map<UUID, Slot> slots = new ConcurrentHashMap<>();
    private final ExpiringCache<UUID, Profile> offline;
    private final Database database;
    private final ProfileRepository repository;
    private final Clock clock;

    public ProfileRegistry(Database database, ProfileRepository repository, Clock clock) {
        this.database = database;
        this.repository = repository;
        this.clock = clock;
        this.offline = new ExpiringCache<>(OFFLINE_CACHE_TTL, OFFLINE_CACHE_SIZE, clock);
    }

    /**
     * Loads the player's profile, creating it on the first login, and registers one holder. Concurrent calls for the
     * same player share a single load. If the load fails, the holder is still registered and must be released.
     */
    public CompletableFuture<Profile> acquire(UUID id, String name) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Slot slot = slots.compute(id, (key, existing) -> {
            if (existing != null && !existing.loading.isCompletedExceptionally()) {
                existing.holders++;
                return existing;
            }
            Slot fresh = new Slot();
            fresh.holders = existing == null ? 1 : existing.holders + 1;
            fresh.loading = database.transaction(() -> {
                Profile profile = repository.recordLogin(id, name, clock.instant());
                database.afterCommit(() -> {
                    fresh.current.set(profile);
                    offline.invalidate(id);
                });
                return profile;
            });
            return fresh;
        });
        return slot.loading;
    }

    /**
     * Removes one holder; the profile is dropped from memory when none remain. Unknown players are ignored.
     */
    public void release(UUID id) {
        slots.computeIfPresent(id, (key, slot) -> --slot.holders <= 0 ? null : slot);
    }

    /**
     * Updates the in-memory copies of a profile after a change to it has been committed. Must be called on the
     * database thread, normally from {@link Database#afterCommit}.
     */
    public void applyCommitted(UUID id, UnaryOperator<Profile> change) {
        Slot slot = slots.get(id);
        if (slot != null) {
            slot.current.updateAndGet(profile -> profile == null ? null : change.apply(profile));
        }
        offline.invalidate(id);
    }

    /**
     * Same as {@link #applyCommitted(UUID, UnaryOperator)} for every loaded profile, for changes that can affect any
     * player, such as deleting a rank.
     */
    public void applyCommittedToAll(UnaryOperator<Profile> change) {
        for (Slot slot : slots.values()) {
            slot.current.updateAndGet(profile -> profile == null ? null : change.apply(profile));
        }
        offline.invalidateAll();
    }

    @Override
    public Optional<Profile> loaded(UUID playerId) {
        Slot slot = slots.get(playerId);
        return slot == null ? Optional.empty() : Optional.ofNullable(slot.current.get());
    }

    @Override
    public boolean isLoaded(UUID playerId) {
        return loaded(playerId).isPresent();
    }

    @Override
    public CompletableFuture<Optional<Profile>> find(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        Optional<Profile> known = loaded(playerId).or(() -> offline.get(playerId));
        if (known.isPresent()) {
            return CompletableFuture.completedFuture(known);
        }
        return database.submit(() -> {
            Optional<Profile> loadedMeanwhile = loaded(playerId);
            if (loadedMeanwhile.isPresent()) {
                return loadedMeanwhile;
            }
            Optional<Profile> stored = repository.find(playerId);
            stored.ifPresent(profile -> offline.put(playerId, profile));
            return stored;
        });
    }

    @Override
    public CompletableFuture<Optional<Profile>> findByName(String name) {
        Objects.requireNonNull(name, "name");
        return database.submit(() -> {
            Optional<Profile> stored = repository.findByName(name);
            // Prefer the in-memory copy: it may include changes from the current session.
            return stored.map(profile -> loaded(profile.id()).orElse(profile));
        });
    }
}
