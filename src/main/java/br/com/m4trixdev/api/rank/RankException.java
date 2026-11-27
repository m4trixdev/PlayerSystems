package br.com.m4trixdev.api.rank;

import java.util.Objects;

/**
 * A rank operation was rejected because of the current rank state. Nothing was changed.
 */
public final class RankException extends RuntimeException {

    public enum Reason {
        RANK_NOT_FOUND,
        RANK_ALREADY_EXISTS,
        /** The default rank cannot be deleted or assigned explicitly. */
        DEFAULT_RANK,
        /** The parent relation would make a rank inherit from itself. */
        INHERITANCE_CYCLE,
        PLAYER_NOT_FOUND
    }

    private final Reason reason;

    public RankException(Reason reason, String message) {
        super(message);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
