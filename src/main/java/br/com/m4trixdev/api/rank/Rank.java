package br.com.m4trixdev.api.rank;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable snapshot of a rank.
 *
 * @param name        lower-case identifier
 * @param weight      priority when ranks disagree on a permission; the higher weight wins
 * @param permissions permissions set directly on this rank, mapped to their value
 * @param parents     ranks whose permissions this rank inherits; its own permissions take precedence over them
 */
public record Rank(String name, int weight, Map<String, Boolean> permissions, Set<String> parents) {

    public Rank {
        Objects.requireNonNull(name, "name");
        permissions = Map.copyOf(permissions);
        parents = Set.copyOf(parents);
    }
}
