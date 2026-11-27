package br.com.m4trixdev.rank;

import br.com.m4trixdev.api.profile.Profile;
import br.com.m4trixdev.api.rank.Rank;
import br.com.m4trixdev.api.rank.RankException;
import br.com.m4trixdev.api.rank.RankException.Reason;
import br.com.m4trixdev.api.rank.RankService;
import br.com.m4trixdev.profile.ProfileRegistry;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;
import br.com.m4trixdev.storage.RankRepository;

import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Holds every rank in memory and applies changes through the database.
 *
 * <p>Each mutation validates against the current snapshot and writes inside one transaction on the database
 * thread; the new snapshot is published after commit. Since that thread runs one transaction at a time, two
 * concurrent mutations can never both pass validation against the same stale state, which is what keeps
 * inheritance free of cycles without locks.
 */
public final class RankRegistry implements RankService {

    private static final Pattern RANK_NAME = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern PERMISSION = Pattern.compile("[a-z0-9_.-]{1,128}");

    private final Database database;
    private final RankRepository repository;
    private final ProfileRepository profileRepository;
    private final ProfileRegistry profiles;
    private final String defaultRankName;
    private volatile RankSnapshot snapshot = RankSnapshot.of(List.of());
    private volatile RankChangeListener listener;

    public RankRegistry(Database database, RankRepository repository, ProfileRepository profileRepository,
                        ProfileRegistry profiles, String defaultRankName) {
        this.database = database;
        this.repository = repository;
        this.profileRepository = profileRepository;
        this.profiles = profiles;
        this.defaultRankName = normalizeRank(defaultRankName);
    }

    /**
     * Loads all ranks, creating the default rank if it is missing. Blocks; meant for plugin startup.
     */
    public void load() {
        database.transaction(() -> {
            List<Rank> stored = repository.loadAll();
            if (stored.stream().noneMatch(rank -> rank.name().equals(defaultRankName))) {
                repository.insert(defaultRankName, 0);
                stored = repository.loadAll();
            }
            RankSnapshot loaded = RankSnapshot.of(stored);
            database.afterCommit(() -> snapshot = loaded);
            return null;
        }).join();
    }

    public void setListener(RankChangeListener listener) {
        this.listener = listener;
    }

    /**
     * Effective permissions of a profile: the default rank plus its assigned ranks, resolved with inheritance.
     */
    public Map<String, Boolean> permissionsOf(Profile profile) {
        return snapshot.permissions(withDefault(profile.ranks()));
    }

    @Override
    public Optional<Rank> rank(String name) {
        return snapshot.rank(normalizeRank(name));
    }

    @Override
    public Collection<Rank> ranks() {
        return List.copyOf(snapshot.ranks());
    }

    @Override
    public Rank defaultRank() {
        return snapshot.rank(defaultRankName)
                .orElseThrow(() -> new IllegalStateException("Ranks have not been loaded"));
    }

    @Override
    public CompletableFuture<Rank> createRank(String name, int weight) {
        String rankName = normalizeRank(name);
        return database.transaction(() -> {
            RankSnapshot current = snapshot;
            if (current.rank(rankName).isPresent()) {
                throw new RankException(Reason.RANK_ALREADY_EXISTS, "Rank " + rankName + " already exists");
            }
            repository.insert(rankName, weight);
            Rank created = new Rank(rankName, weight, Map.of(), Set.of());
            publishAfterCommit(current.with(created), false);
            return created;
        });
    }

    @Override
    public CompletableFuture<Void> deleteRank(String name) {
        String rankName = normalizeRank(name);
        return database.transaction(() -> {
            RankSnapshot current = snapshot;
            require(current, rankName);
            if (rankName.equals(defaultRankName)) {
                throw new RankException(Reason.DEFAULT_RANK, "The default rank cannot be deleted");
            }
            // Parent links and memberships are removed by ON DELETE CASCADE.
            repository.delete(rankName);
            database.afterCommit(() -> profiles.applyCommittedToAll(profile -> without(profile, rankName)));
            publishAfterCommit(current.without(rankName), true);
            return null;
        });
    }

    @Override
    public CompletableFuture<Rank> setWeight(String rank, int weight) {
        String rankName = normalizeRank(rank);
        return update(rankName, existing -> new Rank(rankName, weight, existing.permissions(), existing.parents()),
                () -> repository.setWeight(rankName, weight));
    }

    @Override
    public CompletableFuture<Rank> setPermission(String rank, String permission, boolean value) {
        String rankName = normalizeRank(rank);
        String node = normalizePermission(permission);
        return update(rankName, existing -> {
            Map<String, Boolean> permissions = new HashMap<>(existing.permissions());
            permissions.put(node, value);
            return new Rank(rankName, existing.weight(), permissions, existing.parents());
        }, () -> repository.setPermission(rankName, node, value));
    }

    @Override
    public CompletableFuture<Rank> unsetPermission(String rank, String permission) {
        String rankName = normalizeRank(rank);
        String node = normalizePermission(permission);
        return update(rankName, existing -> {
            Map<String, Boolean> permissions = new HashMap<>(existing.permissions());
            permissions.remove(node);
            return new Rank(rankName, existing.weight(), permissions, existing.parents());
        }, () -> repository.unsetPermission(rankName, node));
    }

    @Override
    public CompletableFuture<Rank> addParent(String rank, String parent) {
        String rankName = normalizeRank(rank);
        String parentName = normalizeRank(parent);
        return database.transaction(() -> {
            RankSnapshot current = snapshot;
            Rank existing = require(current, rankName);
            require(current, parentName);
            if (current.inheritsFrom(parentName, rankName)) {
                throw new RankException(Reason.INHERITANCE_CYCLE,
                        "Rank " + parentName + " already inherits from " + rankName);
            }
            repository.addParent(rankName, parentName);
            Set<String> parents = new HashSet<>(existing.parents());
            parents.add(parentName);
            Rank updated = new Rank(rankName, existing.weight(), existing.permissions(), parents);
            publishAfterCommit(current.with(updated), true);
            return updated;
        });
    }

    @Override
    public CompletableFuture<Rank> removeParent(String rank, String parent) {
        String rankName = normalizeRank(rank);
        String parentName = normalizeRank(parent);
        return update(rankName, existing -> {
            Set<String> parents = new HashSet<>(existing.parents());
            parents.remove(parentName);
            return new Rank(rankName, existing.weight(), existing.permissions(), parents);
        }, () -> repository.removeParent(rankName, parentName));
    }

    @Override
    public CompletableFuture<List<Rank>> ranksOf(UUID playerId) {
        return assignedRanks(playerId).thenApply(names -> snapshot.ordered(withDefault(names)));
    }

    @Override
    public CompletableFuture<Void> addPlayerRank(UUID playerId, String rank) {
        return changeMembership(playerId, rank, true);
    }

    @Override
    public CompletableFuture<Void> removePlayerRank(UUID playerId, String rank) {
        return changeMembership(playerId, rank, false);
    }

    @Override
    public CompletableFuture<Optional<Boolean>> permissionValue(UUID playerId, String permission) {
        String node = normalizePermission(permission);
        return assignedRanks(playerId)
                .thenApply(names -> Optional.ofNullable(snapshot.permissions(withDefault(names)).get(node)));
    }

    private CompletableFuture<Void> changeMembership(UUID playerId, String rank, boolean add) {
        Objects.requireNonNull(playerId, "playerId");
        String rankName = normalizeRank(rank);
        return database.transaction(() -> {
            require(snapshot, rankName);
            if (rankName.equals(defaultRankName)) {
                throw new RankException(Reason.DEFAULT_RANK, "Every player holds the default rank implicitly");
            }
            if (!profileRepository.exists(playerId)) {
                throw new RankException(Reason.PLAYER_NOT_FOUND, "Player " + playerId + " never joined");
            }
            if (add) {
                repository.addMember(playerId, rankName);
            } else {
                repository.removeMember(playerId, rankName);
            }
            database.afterCommit(() -> {
                profiles.applyCommitted(playerId, profile -> add ? with(profile, rankName) : without(profile, rankName));
                RankChangeListener current = listener;
                if (current != null) {
                    current.playerRanksChanged(playerId);
                }
            });
            return null;
        });
    }

    private CompletableFuture<Set<String>> assignedRanks(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return profiles.find(playerId).thenApply(profile -> profile.map(Profile::ranks).orElse(Set.of()));
    }

    private CompletableFuture<Rank> update(String rankName, UnaryOperator<Rank> change, Write write) {
        return database.transaction(() -> {
            RankSnapshot current = snapshot;
            Rank updated = change.apply(require(current, rankName));
            write.run();
            publishAfterCommit(current.with(updated), true);
            return updated;
        });
    }

    private void publishAfterCommit(RankSnapshot next, boolean affectsPermissions) {
        database.afterCommit(() -> {
            snapshot = next;
            RankChangeListener current = listener;
            if (affectsPermissions && current != null) {
                current.ranksChanged();
            }
        });
    }

    private static Rank require(RankSnapshot snapshot, String name) {
        return snapshot.rank(name)
                .orElseThrow(() -> new RankException(Reason.RANK_NOT_FOUND, "Rank " + name + " does not exist"));
    }

    private Set<String> withDefault(Set<String> assigned) {
        Set<String> all = new HashSet<>(assigned);
        all.add(defaultRankName);
        return all;
    }

    private static Profile with(Profile profile, String rank) {
        Set<String> ranks = new HashSet<>(profile.ranks());
        ranks.add(rank);
        return profile.withRanks(ranks);
    }

    private static Profile without(Profile profile, String rank) {
        if (!profile.ranks().contains(rank)) {
            return profile;
        }
        Set<String> ranks = new HashSet<>(profile.ranks());
        ranks.remove(rank);
        return profile.withRanks(ranks);
    }

    static String normalizeRank(String name) {
        Objects.requireNonNull(name, "rank name");
        String normalized = name.strip().toLowerCase(Locale.ROOT);
        if (!RANK_NAME.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Rank names must match " + RANK_NAME.pattern() + ": " + name);
        }
        return normalized;
    }

    static String normalizePermission(String permission) {
        Objects.requireNonNull(permission, "permission");
        String normalized = permission.strip().toLowerCase(Locale.ROOT);
        if (!PERMISSION.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Permissions must match " + PERMISSION.pattern() + ": " + permission);
        }
        return normalized;
    }

    @FunctionalInterface
    private interface Write {
        void run() throws SQLException;
    }
}
