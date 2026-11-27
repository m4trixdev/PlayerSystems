package br.com.m4trixdev.session;

import br.com.m4trixdev.api.profile.Profile;
import br.com.m4trixdev.api.session.Session;
import br.com.m4trixdev.api.session.SessionService;
import br.com.m4trixdev.profile.ProfileRegistry;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;
import br.com.m4trixdev.storage.SessionRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Records sessions as players join and leave.
 *
 * <p>A session stays in memory, marked as ending, until the write that adds it to the stored playtime commits. That
 * hand-over happens on the database thread, and {@link #totalPlaytime} reads there too, so it always counts a
 * finished session exactly once: either from memory or from the stored total.
 */
public final class SessionTracker implements SessionService {

    private static final int MAX_HISTORY = 100;

    private record Tracked(Session session, Instant endingAt) {
        boolean isEnding() {
            return endingAt != null;
        }
    }

    private final Map<UUID, Tracked> tracked = new ConcurrentHashMap<>();
    private final Database database;
    private final SessionRepository sessions;
    private final ProfileRepository profileRepository;
    private final ProfileRegistry profiles;
    private final Clock clock;
    private final Logger logger;

    public SessionTracker(Database database, SessionRepository sessions, ProfileRepository profileRepository,
                          ProfileRegistry profiles, Clock clock, Logger logger) {
        this.database = database;
        this.sessions = sessions;
        this.profileRepository = profileRepository;
        this.profiles = profiles;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Closes sessions a crash left open. Blocks; meant for plugin startup, before any player can join.
     */
    public void recoverInterrupted() {
        int closed = database.submit(sessions::closeInterrupted).join();
        if (closed > 0) {
            logger.warning("Closed " + closed + " session(s) left open by an unclean shutdown; "
                    + "their playtime could not be recovered");
        }
    }

    /**
     * Opens a session for a player who just joined. The player's profile must already exist.
     */
    public CompletableFuture<Void> start(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        Instant now = clock.instant();
        Tracked previous = tracked.put(playerId, new Tracked(Session.open(playerId, now), null));
        if (previous != null && !previous.isEnding()) {
            logger.warning("Player " + playerId + " joined while a session was still open; the old session is lost");
        }
        return database.submit(() -> {
            sessions.open(playerId, now);
            return null;
        });
    }

    /**
     * Ends the player's open session and adds it to their stored playtime. Does nothing if no session is open.
     */
    public CompletableFuture<Void> end(UUID playerId) {
        Instant now = clock.instant();
        Tracked[] endedHere = new Tracked[1];
        tracked.computeIfPresent(playerId, (key, current) -> {
            if (current.isEnding()) {
                return current;
            }
            endedHere[0] = new Tracked(current.session(), now);
            return endedHere[0];
        });
        Tracked ending = endedHere[0];
        if (ending == null) {
            return CompletableFuture.completedFuture(null);
        }
        Session session = ending.session();
        Duration played = session.durationAt(now);
        return database.transaction(() -> {
            sessions.recordEnd(playerId, session.startedAt(), now);
            profileRepository.addPlaytime(playerId, played, now);
            database.afterCommit(() -> {
                profiles.applyCommitted(playerId, profile -> profile
                        .withPlaytime(profile.playtime().plus(played))
                        .withLastSeen(now.isAfter(profile.lastSeen()) ? now : profile.lastSeen()));
                tracked.remove(playerId, ending);
            });
            return null;
        });
    }

    /**
     * Ends every open session, for plugin shutdown. The writes are queued; closing the database waits for them.
     */
    public void endAll() {
        for (UUID playerId : List.copyOf(tracked.keySet())) {
            end(playerId);
        }
    }

    @Override
    public Optional<Session> current(UUID playerId) {
        Tracked current = tracked.get(playerId);
        return current == null || current.isEnding() ? Optional.empty() : Optional.of(current.session());
    }

    @Override
    public Collection<Session> openSessions() {
        return tracked.values().stream().filter(current -> !current.isEnding()).map(Tracked::session).toList();
    }

    @Override
    public boolean isOnline(UUID playerId) {
        return current(playerId).isPresent();
    }

    @Override
    public CompletableFuture<Duration> totalPlaytime(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return database.submit(() -> {
            Optional<Profile> profile = profiles.loaded(playerId);
            if (profile.isEmpty()) {
                profile = profileRepository.find(playerId);
            }
            Duration stored = profile.map(Profile::playtime).orElse(Duration.ZERO);
            Tracked current = tracked.get(playerId);
            if (current == null) {
                return stored;
            }
            Instant until = current.isEnding() ? current.endingAt() : clock.instant();
            return stored.plus(current.session().durationAt(until));
        });
    }

    @Override
    public CompletableFuture<List<Session>> recentSessions(UUID playerId, int limit) {
        Objects.requireNonNull(playerId, "playerId");
        if (limit < 1 || limit > MAX_HISTORY) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_HISTORY);
        }
        return database.submit(() -> sessions.recent(playerId, limit));
    }
}
