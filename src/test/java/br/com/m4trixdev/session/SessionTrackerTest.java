package br.com.m4trixdev.session;

import br.com.m4trixdev.api.session.Session;
import br.com.m4trixdev.profile.ProfileRegistry;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;
import br.com.m4trixdev.storage.SessionRepository;
import br.com.m4trixdev.support.MutableClock;
import br.com.m4trixdev.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTrackerTest {

    @TempDir
    Path directory;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final UUID player = UUID.randomUUID();
    private Database database;
    private ProfileRepository profileRepository;
    private ProfileRegistry profiles;
    private SessionTracker sessions;

    @BeforeEach
    void setUp() {
        database = TestDatabase.open(directory, clock);
        createTracker();
        profiles.acquire(player, "Alex").join();
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void openSessionIsMeasuredWithoutAnyPeriodicUpdate() {
        Instant joined = clock.instant();
        sessions.start(player).join();
        clock.advance(Duration.ofMinutes(15));

        assertEquals(Optional.of(Session.open(player, joined)), sessions.current(player));
        assertTrue(sessions.isOnline(player));
        assertEquals(Duration.ofMinutes(15), sessions.totalPlaytime(player).join());
    }

    @Test
    void endingASessionAddsItToStoredPlaytime() {
        sessions.start(player).join();
        clock.advance(Duration.ofMinutes(30));
        sessions.end(player).join();

        assertFalse(sessions.isOnline(player));
        assertEquals(Duration.ofMinutes(30), profiles.loaded(player).orElseThrow().playtime());
        assertEquals(clock.instant(), profiles.loaded(player).orElseThrow().lastSeen());

        clock.advance(Duration.ofHours(1));
        sessions.start(player).join();
        clock.advance(Duration.ofMinutes(10));

        assertEquals(Duration.ofMinutes(40), sessions.totalPlaytime(player).join());
        assertEquals(Duration.ofMinutes(30),
                database.submit(() -> profileRepository.find(player)).join().orElseThrow().playtime());
    }

    @Test
    void playtimeIsCountedOnceWhileTheEndIsBeingWritten() {
        sessions.start(player).join();
        clock.advance(Duration.ofMinutes(20));

        // Queue the end and the read back to back; the read must see either the open session or the stored total.
        sessions.end(player);
        Duration total = sessions.totalPlaytime(player).join();

        assertEquals(Duration.ofMinutes(20), total);
    }

    @Test
    void recentSessionsAreListedNewestFirst() {
        sessions.start(player).join();
        clock.advance(Duration.ofMinutes(5));
        sessions.end(player).join();
        clock.advance(Duration.ofMinutes(5));
        Instant secondStart = clock.instant();
        sessions.start(player).join();
        clock.advance(Duration.ofMinutes(7));
        sessions.end(player).join();

        List<Session> recent = sessions.recentSessions(player, 10).join();

        assertEquals(2, recent.size());
        assertEquals(secondStart, recent.getFirst().startedAt());
        assertEquals(Duration.ofMinutes(7), recent.getFirst().durationAt(clock.instant()));
    }

    @Test
    void sessionsLeftOpenByACrashAreClosedWithZeroLength() {
        sessions.start(player).join();
        clock.advance(Duration.ofHours(2));
        // Simulate a crash: the tracker is discarded without ending the session.
        createTracker();

        sessions.recoverInterrupted();

        List<Session> recent = sessions.recentSessions(player, 10).join();
        assertEquals(1, recent.size());
        assertEquals(Duration.ZERO, recent.getFirst().durationAt(clock.instant()));
        assertEquals(Duration.ZERO, sessions.totalPlaytime(player).join());
    }

    @Test
    void endAllClosesEverySessionForShutdown() {
        UUID other = UUID.randomUUID();
        profiles.acquire(other, "Sam").join();
        sessions.start(player).join();
        sessions.start(other).join();
        clock.advance(Duration.ofMinutes(3));

        sessions.endAll();
        database.close();

        Database reopened = Database.openSqlite(directory.resolve("test.db"), TestDatabase.LOGGER);
        try {
            ProfileRepository stored = new ProfileRepository(reopened);
            assertEquals(Duration.ofMinutes(3), reopened.submit(() -> stored.find(player)).join().orElseThrow().playtime());
            assertEquals(Duration.ofMinutes(3), reopened.submit(() -> stored.find(other)).join().orElseThrow().playtime());
        } finally {
            reopened.close();
        }
    }

    @Test
    void endingWithoutAnOpenSessionDoesNothing() {
        sessions.end(player).join();

        assertEquals(Duration.ZERO, sessions.totalPlaytime(player).join());
    }

    private void createTracker() {
        profileRepository = new ProfileRepository(database);
        profiles = profiles == null ? new ProfileRegistry(database, profileRepository, clock) : profiles;
        sessions = new SessionTracker(database, new SessionRepository(database), profileRepository, profiles, clock,
                TestDatabase.LOGGER);
    }
}
