package br.com.m4trixdev.rank;

import br.com.m4trixdev.api.rank.Rank;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable view of every rank with each rank's effective permissions precomputed.
 *
 * <p>Resolution rules, from lowest to highest precedence:
 * <ol>
 *   <li>inherited permissions, parents applied in ascending weight so the heaviest parent wins a conflict;</li>
 *   <li>the rank's own permissions, which always override inherited ones.</li>
 * </ol>
 * A player's ranks are combined the same way: in ascending weight, so the heaviest rank decides. Equal weights are
 * ordered by name to keep the outcome deterministic.
 */
final class RankSnapshot {

    static final Comparator<Rank> ASCENDING_PRECEDENCE =
            Comparator.comparingInt(Rank::weight).thenComparing(Rank::name);

    private final Map<String, Rank> ranks;
    private final Map<String, Map<String, Boolean>> effective;

    private RankSnapshot(Map<String, Rank> ranks) {
        this.ranks = Map.copyOf(ranks);
        Map<String, Map<String, Boolean>> resolved = new HashMap<>();
        for (String name : ranks.keySet()) {
            resolve(name, resolved, new HashSet<>());
        }
        this.effective = Map.copyOf(resolved);
    }

    static RankSnapshot of(Collection<Rank> ranks) {
        Map<String, Rank> byName = new HashMap<>();
        for (Rank rank : ranks) {
            byName.put(rank.name(), rank);
        }
        return new RankSnapshot(byName);
    }

    Optional<Rank> rank(String name) {
        return Optional.ofNullable(ranks.get(name));
    }

    Collection<Rank> ranks() {
        return ranks.values();
    }

    RankSnapshot with(Rank rank) {
        Map<String, Rank> next = new HashMap<>(ranks);
        next.put(rank.name(), rank);
        return new RankSnapshot(next);
    }

    /**
     * Removes a rank and every parent link pointing to it, mirroring the database's cascading deletes.
     */
    RankSnapshot without(String name) {
        Map<String, Rank> next = new HashMap<>();
        for (Rank rank : ranks.values()) {
            if (rank.name().equals(name)) {
                continue;
            }
            Set<String> parents = new HashSet<>(rank.parents());
            parents.remove(name);
            next.put(rank.name(), new Rank(rank.name(), rank.weight(), rank.permissions(), parents));
        }
        return new RankSnapshot(next);
    }

    /**
     * Whether {@code ancestor} is {@code rank} itself or reachable from it through parent links.
     */
    boolean inheritsFrom(String rank, String ancestor) {
        List<String> pending = new ArrayList<>(List.of(rank));
        Set<String> visited = new HashSet<>();
        while (!pending.isEmpty()) {
            String current = pending.removeLast();
            if (current.equals(ancestor)) {
                return true;
            }
            Rank node = ranks.get(current);
            if (node != null && visited.add(current)) {
                pending.addAll(node.parents());
            }
        }
        return false;
    }

    /**
     * The given ranks that exist, highest precedence first.
     */
    List<Rank> ordered(Collection<String> names) {
        return names.stream()
                .map(ranks::get)
                .filter(rank -> rank != null)
                .distinct()
                .sorted(ASCENDING_PRECEDENCE.reversed())
                .toList();
    }

    Map<String, Boolean> permissions(Collection<String> rankNames) {
        Map<String, Boolean> combined = new LinkedHashMap<>();
        for (Rank rank : ordered(rankNames).reversed()) {
            combined.putAll(effective.get(rank.name()));
        }
        return combined;
    }

    private Map<String, Boolean> resolve(String name, Map<String, Map<String, Boolean>> resolved, Set<String> visiting) {
        Map<String, Boolean> done = resolved.get(name);
        if (done != null) {
            return done;
        }
        Rank rank = ranks.get(name);
        // A missing rank or a cycle contributes nothing. Writes reject cycles, so this only guards against a
        // database edited by hand.
        if (rank == null || !visiting.add(name)) {
            return Map.of();
        }
        Map<String, Boolean> permissions = new HashMap<>();
        rank.parents().stream()
                .map(ranks::get)
                .filter(parent -> parent != null)
                .sorted(ASCENDING_PRECEDENCE)
                .forEach(parent -> permissions.putAll(resolve(parent.name(), resolved, visiting)));
        permissions.putAll(rank.permissions());
        visiting.remove(name);
        Map<String, Boolean> result = Map.copyOf(permissions);
        resolved.put(name, result);
        return result;
    }
}
