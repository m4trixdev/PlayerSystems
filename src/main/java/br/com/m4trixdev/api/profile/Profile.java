package br.com.m4trixdev.api.profile;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable snapshot of a player's stored data.
 *
 * @param id        the player's UUID
 * @param name      the last name the player joined with
 * @param firstJoin when the profile was created
 * @param lastSeen  the last login or logout that was recorded
 * @param playtime  time played in completed sessions; the current session is not included
 *                  (see {@link br.com.m4trixdev.api.session.SessionService#totalPlaytime(UUID)})
 * @param ranks     ranks explicitly assigned to the player; the default rank is implicit and never listed
 */
public record Profile(UUID id, String name, Instant firstJoin, Instant lastSeen, Duration playtime, Set<String> ranks) {

    public Profile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(firstJoin, "firstJoin");
        Objects.requireNonNull(lastSeen, "lastSeen");
        Objects.requireNonNull(playtime, "playtime");
        ranks = Set.copyOf(ranks);
    }

    public Profile withName(String newName) {
        return new Profile(id, newName, firstJoin, lastSeen, playtime, ranks);
    }

    public Profile withLastSeen(Instant instant) {
        return new Profile(id, name, firstJoin, instant, playtime, ranks);
    }

    public Profile withPlaytime(Duration newPlaytime) {
        return new Profile(id, name, firstJoin, lastSeen, newPlaytime, ranks);
    }

    public Profile withRanks(Set<String> newRanks) {
        return new Profile(id, name, firstJoin, lastSeen, playtime, newRanks);
    }
}
