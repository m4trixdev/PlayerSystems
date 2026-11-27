package br.com.m4trixdev.api.session;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tracks when players join and leave. Durations are computed from timestamps on demand; nothing is updated
 * periodically.
 */
public interface SessionService {

    Optional<Session> current(UUID playerId);

    Collection<Session> openSessions();

    boolean isOnline(UUID playerId);

    /**
     * Stored playtime plus the length of the current session, if any. Completes with {@link Duration#ZERO} for
     * players that never joined.
     */
    CompletableFuture<Duration> totalPlaytime(UUID playerId);

    /**
     * Most recent completed sessions, newest first. A session cut short by a server crash is recorded with zero
     * length, since its real end time is unknown.
     *
     * @param limit maximum number of entries, between 1 and 100
     */
    CompletableFuture<List<Session>> recentSessions(UUID playerId, int limit);
}
