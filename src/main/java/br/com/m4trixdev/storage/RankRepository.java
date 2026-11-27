package br.com.m4trixdev.storage;

import br.com.m4trixdev.api.rank.Rank;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Ranks, their permissions and parents, and player membership. Every method must run on the database thread.
 */
public final class RankRepository {

    private final Database database;

    public RankRepository(Database database) {
        this.database = database;
    }

    public List<Rank> loadAll() throws SQLException {
        Map<String, Integer> weights = new LinkedHashMap<>();
        Map<String, Map<String, Boolean>> permissions = new HashMap<>();
        Map<String, Set<String>> parents = new HashMap<>();
        try (Statement statement = database.connection().createStatement()) {
            try (ResultSet result = statement.executeQuery("SELECT name, weight FROM ranks ORDER BY name")) {
                while (result.next()) {
                    weights.put(result.getString(1), result.getInt(2));
                }
            }
            try (ResultSet result = statement.executeQuery("SELECT rank, permission, value FROM rank_permissions")) {
                while (result.next()) {
                    permissions.computeIfAbsent(result.getString(1), key -> new HashMap<>())
                            .put(result.getString(2), result.getInt(3) == 1);
                }
            }
            try (ResultSet result = statement.executeQuery("SELECT rank, parent FROM rank_parents")) {
                while (result.next()) {
                    parents.computeIfAbsent(result.getString(1), key -> new HashSet<>()).add(result.getString(2));
                }
            }
        }
        List<Rank> ranks = new ArrayList<>(weights.size());
        weights.forEach((name, weight) -> ranks.add(new Rank(
                name, weight, permissions.getOrDefault(name, Map.of()), parents.getOrDefault(name, Set.of()))));
        return ranks;
    }

    public void insert(String name, int weight) throws SQLException {
        update("INSERT INTO ranks (name, weight) VALUES (?, ?)", name, weight);
    }

    public void delete(String name) throws SQLException {
        update("DELETE FROM ranks WHERE name = ?", name);
    }

    public void setWeight(String name, int weight) throws SQLException {
        update("UPDATE ranks SET weight = ? WHERE name = ?", weight, name);
    }

    public void setPermission(String rank, String permission, boolean value) throws SQLException {
        update("INSERT INTO rank_permissions (rank, permission, value) VALUES (?, ?, ?) "
                + "ON CONFLICT (rank, permission) DO UPDATE SET value = excluded.value", rank, permission, value ? 1 : 0);
    }

    public void unsetPermission(String rank, String permission) throws SQLException {
        update("DELETE FROM rank_permissions WHERE rank = ? AND permission = ?", rank, permission);
    }

    public void addParent(String rank, String parent) throws SQLException {
        update("INSERT OR IGNORE INTO rank_parents (rank, parent) VALUES (?, ?)", rank, parent);
    }

    public void removeParent(String rank, String parent) throws SQLException {
        update("DELETE FROM rank_parents WHERE rank = ? AND parent = ?", rank, parent);
    }

    public void addMember(UUID player, String rank) throws SQLException {
        update("INSERT OR IGNORE INTO player_ranks (uuid, rank) VALUES (?, ?)", player.toString(), rank);
    }

    public void removeMember(UUID player, String rank) throws SQLException {
        update("DELETE FROM player_ranks WHERE uuid = ? AND rank = ?", player.toString(), rank);
    }

    private void update(String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }
}
