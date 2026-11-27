package br.com.m4trixdev.api.session;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A period between a player joining and leaving.
 *
 * @param endedAt empty while the session is still open
 */
public record Session(UUID playerId, Instant startedAt, Optional<Instant> endedAt) {

    public Session {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(endedAt, "endedAt");
    }

    public static Session open(UUID playerId, Instant startedAt) {
        return new Session(playerId, startedAt, Optional.empty());
    }

    public boolean isOpen() {
        return endedAt.isEmpty();
    }

    /**
     * Length of the session, measured up to {@code now} while it is open. Never negative, even if the system clock
     * moved backwards.
     */
    public Duration durationAt(Instant now) {
        Duration duration = Duration.between(startedAt, endedAt.orElse(now));
        return duration.isNegative() ? Duration.ZERO : duration;
    }
}
