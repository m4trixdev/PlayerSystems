package br.com.m4trixdev.cache;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe map whose entries expire a fixed time after being written. Expired entries are never returned and
 * are dropped lazily; the size bound keeps memory flat when many distinct keys are read once.
 *
 * <p>Expiry bounds how stale a value can get when a write path forgets to invalidate. Callers that own the writes
 * should still call {@link #invalidate} so readers see changes immediately.
 */
public final class ExpiringCache<K, V> {

    private record Entry<V>(V value, Instant expiresAt) {
    }

    private final Map<K, Entry<V>> entries = new ConcurrentHashMap<>();
    private final Duration timeToLive;
    private final int maximumSize;
    private final Clock clock;

    public ExpiringCache(Duration timeToLive, int maximumSize, Clock clock) {
        if (timeToLive.isNegative() || timeToLive.isZero()) {
            throw new IllegalArgumentException("timeToLive must be positive");
        }
        if (maximumSize < 1) {
            throw new IllegalArgumentException("maximumSize must be at least 1");
        }
        this.timeToLive = timeToLive;
        this.maximumSize = maximumSize;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Optional<V> get(K key) {
        Entry<V> entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (!clock.instant().isBefore(entry.expiresAt())) {
            entries.remove(key, entry);
            return Optional.empty();
        }
        return Optional.of(entry.value());
    }

    public void put(K key, V value) {
        Objects.requireNonNull(value, "value");
        entries.put(key, new Entry<>(value, clock.instant().plus(timeToLive)));
        if (entries.size() > maximumSize) {
            shrink();
        }
    }

    public void invalidate(K key) {
        entries.remove(key);
    }

    public void invalidateAll() {
        entries.clear();
    }

    public int size() {
        return entries.size();
    }

    private void shrink() {
        Instant now = clock.instant();
        entries.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
        // Still full of live entries: evict those closest to expiring. O(n), but only reached at the size bound.
        while (entries.size() > maximumSize) {
            entries.entrySet().stream()
                    .min(Comparator.comparing(entry -> entry.getValue().expiresAt()))
                    .ifPresent(oldest -> entries.remove(oldest.getKey(), oldest.getValue()));
        }
    }
}
