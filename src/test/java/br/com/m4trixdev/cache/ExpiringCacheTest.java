package br.com.m4trixdev.cache;

import br.com.m4trixdev.support.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExpiringCacheTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    @Test
    void entriesExpireAfterTheirTimeToLive() {
        ExpiringCache<String, Integer> cache = new ExpiringCache<>(Duration.ofSeconds(10), 10, clock);
        cache.put("a", 1);

        clock.advance(Duration.ofSeconds(9));
        assertEquals(Optional.of(1), cache.get("a"));

        clock.advance(Duration.ofSeconds(1));
        assertEquals(Optional.empty(), cache.get("a"));
        assertEquals(0, cache.size());
    }

    @Test
    void rewritingAnEntryRestartsItsLifetime() {
        ExpiringCache<String, Integer> cache = new ExpiringCache<>(Duration.ofSeconds(10), 10, clock);
        cache.put("a", 1);
        clock.advance(Duration.ofSeconds(8));
        cache.put("a", 2);
        clock.advance(Duration.ofSeconds(8));

        assertEquals(Optional.of(2), cache.get("a"));
    }

    @Test
    void invalidatedEntriesAreGoneImmediately() {
        ExpiringCache<String, Integer> cache = new ExpiringCache<>(Duration.ofMinutes(1), 10, clock);
        cache.put("a", 1);
        cache.put("b", 2);

        cache.invalidate("a");
        assertEquals(Optional.empty(), cache.get("a"));
        assertEquals(Optional.of(2), cache.get("b"));

        cache.invalidateAll();
        assertEquals(0, cache.size());
    }

    @Test
    void sizeBoundDropsExpiredEntriesFirstThenThoseClosestToExpiring() {
        ExpiringCache<String, Integer> cache = new ExpiringCache<>(Duration.ofSeconds(10), 2, clock);
        cache.put("old", 1);
        clock.advance(Duration.ofSeconds(1));
        cache.put("middle", 2);
        clock.advance(Duration.ofSeconds(1));
        cache.put("new", 3);

        assertEquals(2, cache.size());
        assertEquals(Optional.empty(), cache.get("old"));
        assertEquals(Optional.of(2), cache.get("middle"));
        assertEquals(Optional.of(3), cache.get("new"));
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new ExpiringCache<>(Duration.ZERO, 1, clock));
        assertThrows(IllegalArgumentException.class, () -> new ExpiringCache<>(Duration.ofSeconds(1), 0, clock));
    }
}
