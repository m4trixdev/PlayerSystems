package br.com.m4trixdev.rank;

import br.com.m4trixdev.api.rank.Rank;
import br.com.m4trixdev.api.rank.RankException;
import br.com.m4trixdev.api.rank.RankException.Reason;
import br.com.m4trixdev.profile.ProfileRegistry;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;
import br.com.m4trixdev.storage.RankRepository;
import br.com.m4trixdev.support.MutableClock;
import br.com.m4trixdev.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RankRegistryTest {

    @TempDir
    Path directory;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final UUID player = UUID.randomUUID();
    private Database database;
    private ProfileRegistry profiles;
    private RankRegistry ranks;

    @BeforeEach
    void setUp() {
        database = TestDatabase.open(directory, clock);
        ranks = newRegistry();
        ranks.load();
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void defaultRankIsCreatedOnFirstLoad() {
        assertEquals(new Rank("default", 0, Map.of(), Set.of()), ranks.defaultRank());
    }

    @Test
    void ownPermissionsOverrideInheritedOnes() {
        ranks.setPermission("default", "chat.color", false).join();
        ranks.setPermission("default", "spawn.use", true).join();
        ranks.createRank("vip", 10).join();
        ranks.addParent("vip", "default").join();
        ranks.setPermission("vip", "chat.color", true).join();

        assertEquals(Map.of("chat.color", true, "spawn.use", true), resolved("vip"));
    }

    @Test
    void heavierParentWinsConflictsBetweenParents() {
        ranks.createRank("builder", 5).join();
        ranks.createRank("moderator", 20).join();
        ranks.createRank("staff", 30).join();
        ranks.setPermission("builder", "world.edit", true).join();
        ranks.setPermission("moderator", "world.edit", false).join();
        ranks.addParent("staff", "builder").join();
        ranks.addParent("staff", "moderator").join();

        assertEquals(Map.of("world.edit", false), resolved("staff"));
    }

    @Test
    void heavierPlayerRankWinsAndDefaultRankAlwaysApplies() {
        joinPlayer();
        ranks.setPermission("default", "kit.starter", true).join();
        ranks.createRank("muted", 50).join();
        ranks.createRank("vip", 10).join();
        ranks.setPermission("muted", "chat.send", false).join();
        ranks.setPermission("vip", "chat.send", true).join();
        ranks.addPlayerRank(player, "vip").join();
        ranks.addPlayerRank(player, "muted").join();

        assertEquals(Optional.of(false), ranks.permissionValue(player, "chat.send").join());
        assertEquals(Optional.of(true), ranks.permissionValue(player, "kit.starter").join());
        assertEquals(Optional.empty(), ranks.permissionValue(player, "unset.node").join());
        assertEquals(List.of("muted", "vip", "default"),
                ranks.ranksOf(player).join().stream().map(Rank::name).toList());
    }

    @Test
    void inheritanceCyclesAreRejected() {
        ranks.createRank("a", 1).join();
        ranks.createRank("b", 2).join();
        ranks.createRank("c", 3).join();
        ranks.addParent("a", "b").join();
        ranks.addParent("b", "c").join();

        assertRankFailure(Reason.INHERITANCE_CYCLE, ranks.addParent("c", "a"));
        assertRankFailure(Reason.INHERITANCE_CYCLE, ranks.addParent("a", "a"));
        assertEquals(Set.of(), ranks.rank("c").orElseThrow().parents());
    }

    @Test
    void concurrentOppositeParentLinksCannotBothSucceed() {
        for (int round = 0; round < 25; round++) {
            String first = "x" + round;
            String second = "y" + round;
            ranks.createRank(first, 1).join();
            ranks.createRank(second, 1).join();

            CompletableFuture<Rank> forward = ranks.addParent(first, second);
            CompletableFuture<Rank> backward = ranks.addParent(second, first);
            int succeeded = 0;
            for (CompletableFuture<Rank> attempt : List.of(forward, backward)) {
                try {
                    attempt.join();
                    succeeded++;
                } catch (CompletionException e) {
                    assertEquals(Reason.INHERITANCE_CYCLE, ((RankException) e.getCause()).reason());
                }
            }
            assertEquals(1, succeeded);
        }
    }

    @Test
    void deletingARankRemovesItFromParentsMembershipsAndLoadedProfiles() {
        joinPlayer();
        ranks.createRank("vip", 10).join();
        ranks.createRank("mvp", 20).join();
        ranks.addParent("mvp", "vip").join();
        ranks.addPlayerRank(player, "vip").join();
        assertEquals(Set.of("vip"), profiles.loaded(player).orElseThrow().ranks());

        ranks.deleteRank("vip").join();

        assertEquals(Optional.empty(), ranks.rank("vip"));
        assertEquals(Set.of(), ranks.rank("mvp").orElseThrow().parents());
        assertEquals(Set.of(), profiles.loaded(player).orElseThrow().ranks());
        RankRegistry reloaded = newRegistry();
        reloaded.load();
        assertEquals(Set.of(), reloaded.rank("mvp").orElseThrow().parents());
    }

    @Test
    void defaultRankCannotBeDeletedOrAssigned() {
        joinPlayer();

        assertRankFailure(Reason.DEFAULT_RANK, ranks.deleteRank("default"));
        assertRankFailure(Reason.DEFAULT_RANK, ranks.addPlayerRank(player, "default"));
    }

    @Test
    void stateRejectionsUseTheirReason() {
        ranks.createRank("vip", 1).join();

        assertRankFailure(Reason.RANK_ALREADY_EXISTS, ranks.createRank("VIP", 1));
        assertRankFailure(Reason.RANK_NOT_FOUND, ranks.setPermission("ghost", "a.b", true));
        assertRankFailure(Reason.PLAYER_NOT_FOUND, ranks.addPlayerRank(UUID.randomUUID(), "vip"));
    }

    @Test
    void malformedNamesAreRejectedImmediately() {
        assertThrows(IllegalArgumentException.class, () -> ranks.createRank("has space", 0));
        assertThrows(IllegalArgumentException.class, () -> ranks.setPermission("default", "bad node!", true));
        assertThrows(IllegalArgumentException.class, () -> ranks.createRank("x".repeat(33), 0));
    }

    @Test
    void changesSurviveAReload() {
        ranks.createRank("vip", 7).join();
        ranks.setPermission("vip", "fly", true).join();
        ranks.addParent("vip", "default").join();

        RankRegistry reloaded = newRegistry();
        reloaded.load();

        assertEquals(new Rank("vip", 7, Map.of("fly", true), Set.of("default")), reloaded.rank("vip").orElseThrow());
    }

    @Test
    void listenerIsNotifiedOnlyAfterCommitAndSeesTheNewState() {
        joinPlayer();
        List<String> events = new CopyOnWriteArrayList<>();
        ranks.setListener(new RankChangeListener() {
            @Override
            public void ranksChanged() {
                events.add("ranks:" + ranks.rank("vip").map(Rank::weight).orElse(-1));
            }

            @Override
            public void playerRanksChanged(UUID playerId) {
                events.add("player:" + profiles.loaded(playerId).orElseThrow().ranks());
            }
        });

        ranks.createRank("vip", 1).join();
        ranks.setWeight("vip", 9).join();
        ranks.addPlayerRank(player, "vip").join();
        assertRankFailure(Reason.RANK_NOT_FOUND, ranks.setWeight("ghost", 1));

        assertEquals(List.of("ranks:9", "player:[vip]"), List.copyOf(events));
    }

    @Test
    void offlinePlayersResolveFromStoredMembership() {
        joinPlayer();
        ranks.createRank("vip", 1).join();
        ranks.setPermission("vip", "fly", true).join();
        ranks.addPlayerRank(player, "vip").join();
        profiles.release(player);

        assertTrue(ranks.permissionValue(player, "fly").join().orElseThrow());
    }

    private RankRegistry newRegistry() {
        ProfileRepository profileRepository = new ProfileRepository(database);
        profiles = new ProfileRegistry(database, profileRepository, clock);
        return new RankRegistry(database, new RankRepository(database), profileRepository, profiles, "default");
    }

    private void joinPlayer() {
        profiles.acquire(player, "Alex").join();
    }

    private Map<String, Boolean> resolved(String rank) {
        return database.submit(() -> {
            RankSnapshot snapshot = RankSnapshot.of(new RankRepository(database).loadAll());
            return snapshot.permissions(Set.of(rank));
        }).join();
    }

    private static void assertRankFailure(Reason reason, CompletableFuture<?> operation) {
        CompletionException failure = assertThrows(CompletionException.class, operation::join);
        RankException cause = assertInstanceOf(RankException.class, failure.getCause());
        assertEquals(reason, cause.reason());
    }
}
