package br.com.m4trixdev.profile;

import br.com.m4trixdev.api.profile.Profile;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;
import br.com.m4trixdev.support.MutableClock;
import br.com.m4trixdev.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileRegistryTest {

    @TempDir
    Path directory;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T12:00:00Z"));
    private final UUID id = UUID.randomUUID();
    private Database database;
    private ProfileRepository repository;
    private ProfileRegistry registry;

    @BeforeEach
    void setUp() {
        database = TestDatabase.open(directory, clock);
        repository = new ProfileRepository(database);
        registry = new ProfileRegistry(database, repository, clock);
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void firstLoginCreatesTheProfile() {
        Profile profile = registry.acquire(id, "Steve").join();

        assertEquals(new Profile(id, "Steve", clock.instant(), clock.instant(), Duration.ZERO, Set.of()), profile);
        assertEquals(Optional.of(profile), registry.loaded(id));
        assertEquals(Optional.of(profile), database.submit(() -> repository.find(id)).join());
    }

    @Test
    void laterLoginsKeepFirstJoinAndUpdateNameAndLastSeen() {
        Instant firstJoin = clock.instant();
        registry.acquire(id, "Steve").join();
        registry.release(id);
        clock.advance(Duration.ofDays(1));

        Profile profile = registry.acquire(id, "Steve2").join();

        assertEquals(firstJoin, profile.firstJoin());
        assertEquals(clock.instant(), profile.lastSeen());
        assertEquals("Steve2", profile.name());
    }

    @Test
    void concurrentAcquiresShareOneLoad() throws Exception {
        ExecutorService callers = Executors.newFixedThreadPool(8);
        List<CompletableFuture<Profile>> loads = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            loads.add(CompletableFuture.supplyAsync(() -> registry.acquire(id, "Steve"), callers)
                    .thenCompose(future -> future));
        }
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).join();
        callers.shutdown();

        Profile first = loads.getFirst().join();
        loads.forEach(load -> assertSame(first, load.join()));
    }

    @Test
    void profileStaysLoadedUntilEveryHolderReleased() {
        registry.acquire(id, "Steve").join();
        registry.acquire(id, "Steve").join();

        registry.release(id);
        assertTrue(registry.isLoaded(id));

        registry.release(id);
        assertFalse(registry.isLoaded(id));

        registry.release(id);
        assertFalse(registry.isLoaded(id));
    }

    @Test
    void committedChangesUpdateTheLoadedCopy() {
        registry.acquire(id, "Steve").join();

        database.submit(() -> {
            registry.applyCommitted(id, profile -> profile.withPlaytime(Duration.ofMinutes(5)));
            return null;
        }).join();

        assertEquals(Duration.ofMinutes(5), registry.loaded(id).orElseThrow().playtime());
    }

    @Test
    void offlineLookupsAreCachedUntilAChangeIsCommitted() {
        registry.acquire(id, "Steve").join();
        registry.release(id);

        Profile cached = registry.find(id).join().orElseThrow();
        database.submit(() -> {
            repository.addPlaytime(id, Duration.ofMinutes(10), clock.instant());
            return null;
        }).join();
        assertSame(cached, registry.find(id).join().orElseThrow(), "served from cache while nothing invalidated it");

        database.submit(() -> {
            registry.applyCommitted(id, profile -> profile);
            return null;
        }).join();
        assertEquals(Duration.ofMinutes(10), registry.find(id).join().orElseThrow().playtime());
    }

    @Test
    void offlineCacheEntriesExpire() {
        registry.acquire(id, "Steve").join();
        registry.release(id);
        registry.find(id).join();
        database.submit(() -> {
            repository.addPlaytime(id, Duration.ofMinutes(10), clock.instant());
            return null;
        }).join();

        clock.advance(Duration.ofMinutes(6));

        assertEquals(Duration.ofMinutes(10), registry.find(id).join().orElseThrow().playtime());
    }

    @Test
    void findByNameIgnoresCaseAndPrefersTheMostRecentlySeenProfile() {
        UUID oldOwner = UUID.randomUUID();
        registry.acquire(oldOwner, "Notch").join();
        registry.release(oldOwner);
        clock.advance(Duration.ofDays(30));
        registry.acquire(id, "notch").join();

        assertEquals(id, registry.findByName("NOTCH").join().orElseThrow().id());
        assertEquals(Optional.empty(), registry.findByName("nobody").join());
    }

    @Test
    void unknownPlayersAreNotFound() {
        assertEquals(Optional.empty(), registry.find(UUID.randomUUID()).join());
    }
}
