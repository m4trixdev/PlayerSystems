package br.com.m4trixdev.storage;

import br.com.m4trixdev.api.session.Session;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Join and leave records. Every method must run on the database thread.
 */
public final class SessionRepository {

    private final Database database;

    public SessionRepository(Database database) {
        this.database = database;
    }

    public void open(UUID player, Instant startedAt) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "INSERT INTO sessions (uuid, started_at) VALUES (?, ?)")) {
            statement.setString(1, player.toString());
            statement.setLong(2, startedAt.toEpochMilli());
            statement.executeUpdate();
        }
    }

    /**
     * Closes the open session that started at {@code startedAt}. If its opening row is missing, because that write
     * failed, the complete session is inserted instead so the visit is still on record.
     */
    public void recordEnd(UUID player, Instant startedAt, Instant endedAt) throws SQLException {
        long start = startedAt.toEpochMilli();
        long end = Math.max(endedAt.toEpochMilli(), start);
        try (PreparedStatement statement = database.connection().prepareStatement(
                "UPDATE sessions SET ended_at = ? WHERE uuid = ? AND started_at = ? AND ended_at IS NULL")) {
            statement.setLong(1, end);
            statement.setString(2, player.toString());
            statement.setLong(3, start);
            if (statement.executeUpdate() > 0) {
                return;
            }
        }
        try (PreparedStatement statement = database.connection().prepareStatement(
                "INSERT INTO sessions (uuid, started_at, ended_at) VALUES (?, ?, ?)")) {
            statement.setString(1, player.toString());
            statement.setLong(2, start);
            statement.setLong(3, end);
            statement.executeUpdate();
        }
    }

    /**
     * Closes sessions left open by an unclean shutdown. Their real end is unknown, so they get zero length and no
     * playtime instead of a guessed value.
     *
     * @return number of sessions closed
     */
    public int closeInterrupted() throws SQLException {
        try (Statement statement = database.connection().createStatement()) {
            return statement.executeUpdate(
                    "UPDATE sessions SET ended_at = started_at, interrupted = 1 WHERE ended_at IS NULL");
        }
    }

    public List<Session> recent(UUID player, int limit) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "SELECT started_at, ended_at FROM sessions WHERE uuid = ? AND ended_at IS NOT NULL "
                        + "ORDER BY started_at DESC LIMIT ?")) {
            statement.setString(1, player.toString());
            statement.setInt(2, limit);
            try (ResultSet result = statement.executeQuery()) {
                List<Session> sessions = new ArrayList<>();
                while (result.next()) {
                    sessions.add(new Session(
                            player,
                            Instant.ofEpochMilli(result.getLong(1)),
                            Optional.of(Instant.ofEpochMilli(result.getLong(2)))));
                }
                return sessions;
            }
        }
    }
}
