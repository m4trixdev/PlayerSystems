package br.com.m4trixdev.storage;

import br.com.m4trixdev.api.profile.Profile;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Profiles and the ranks assigned to them. Every method must run on the database thread.
 */
public final class ProfileRepository {

    private static final String COLUMNS = "uuid, name, first_join, last_seen, playtime_ms";

    private final Database database;

    public ProfileRepository(Database database) {
        this.database = database;
    }

    public Optional<Profile> find(UUID id) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "SELECT " + COLUMNS + " FROM profiles WHERE uuid = ?")) {
            statement.setString(1, id.toString());
            return readSingle(statement);
        }
    }

    public Optional<Profile> findByName(String name) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "SELECT " + COLUMNS + " FROM profiles WHERE name = ? COLLATE NOCASE ORDER BY last_seen DESC LIMIT 1")) {
            statement.setString(1, name);
            return readSingle(statement);
        }
    }

    public boolean exists(UUID id) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "SELECT 1 FROM profiles WHERE uuid = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    /**
     * Creates the profile on first login, or records the login and the current name on later ones.
     */
    public Profile recordLogin(UUID id, String name, Instant now) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "INSERT INTO profiles (" + COLUMNS + ") VALUES (?, ?, ?, ?, 0) "
                        + "ON CONFLICT (uuid) DO UPDATE SET name = excluded.name, last_seen = excluded.last_seen")) {
            statement.setString(1, id.toString());
            statement.setString(2, name);
            statement.setLong(3, now.toEpochMilli());
            statement.setLong(4, now.toEpochMilli());
            statement.executeUpdate();
        }
        return find(id).orElseThrow(() -> new SQLException("Profile " + id + " vanished after being written"));
    }

    public void addPlaytime(UUID id, Duration played, Instant lastSeen) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "UPDATE profiles SET playtime_ms = playtime_ms + ?, last_seen = MAX(last_seen, ?) WHERE uuid = ?")) {
            statement.setLong(1, played.toMillis());
            statement.setLong(2, lastSeen.toEpochMilli());
            statement.setString(3, id.toString());
            statement.executeUpdate();
        }
    }

    private Optional<Profile> readSingle(PreparedStatement statement) throws SQLException {
        Profile profile;
        try (ResultSet result = statement.executeQuery()) {
            if (!result.next()) {
                return Optional.empty();
            }
            UUID id = UUID.fromString(result.getString("uuid"));
            profile = new Profile(
                    id,
                    result.getString("name"),
                    Instant.ofEpochMilli(result.getLong("first_join")),
                    Instant.ofEpochMilli(result.getLong("last_seen")),
                    Duration.ofMillis(result.getLong("playtime_ms")),
                    Set.of());
        }
        return Optional.of(profile.withRanks(ranksOf(profile.id())));
    }

    private Set<String> ranksOf(UUID id) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "SELECT rank FROM player_ranks WHERE uuid = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                Set<String> ranks = new HashSet<>();
                while (result.next()) {
                    ranks.add(result.getString(1));
                }
                return ranks;
            }
        }
    }
}
