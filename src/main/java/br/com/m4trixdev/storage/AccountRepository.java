package br.com.m4trixdev.storage;

import br.com.m4trixdev.api.economy.TransactionType;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Account balances and the transaction log, in minor currency units. Every method must run on the database thread.
 */
public final class AccountRepository {

    public record TransactionRow(
            long id,
            TransactionType type,
            Optional<UUID> source,
            Optional<UUID> target,
            long amount,
            String reason,
            Instant createdAt
    ) {
    }

    private final Database database;

    public AccountRepository(Database database) {
        this.database = database;
    }

    /**
     * Balance of an existing account; empty when the account was never used.
     */
    public OptionalLong balance(UUID id) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "SELECT balance FROM accounts WHERE uuid = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? OptionalLong.of(result.getLong(1)) : OptionalLong.empty();
            }
        }
    }

    public void create(UUID id, long balance) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "INSERT INTO accounts (uuid, balance) VALUES (?, ?)")) {
            statement.setString(1, id.toString());
            statement.setLong(2, balance);
            statement.executeUpdate();
        }
    }

    /**
     * Applies a balance change only if the result stays within {@code [0, maxBalance]}; the bounds are re-checked
     * by the database itself, so a stale read by the caller can never produce an invalid balance.
     *
     * @return whether the change was applied
     */
    public boolean adjust(UUID id, long delta, long maxBalance) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "UPDATE accounts SET balance = balance + ? WHERE uuid = ? AND balance + ? BETWEEN 0 AND ?")) {
            statement.setLong(1, delta);
            statement.setString(2, id.toString());
            statement.setLong(3, delta);
            statement.setLong(4, maxBalance);
            return statement.executeUpdate() == 1;
        }
    }

    public long log(TransactionType type, UUID source, UUID target, long amount, String reason, Instant at)
            throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "INSERT INTO economy_transactions (type, source_uuid, target_uuid, amount, reason, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, type.name());
            statement.setString(2, source == null ? null : source.toString());
            statement.setString(3, target == null ? null : target.toString());
            statement.setLong(4, amount);
            statement.setString(5, reason);
            statement.setLong(6, at.toEpochMilli());
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("No id was generated for the transaction log entry");
                }
                return keys.getLong(1);
            }
        }
    }

    public List<TransactionRow> history(UUID id, int limit) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "SELECT id, type, source_uuid, target_uuid, amount, reason, created_at FROM economy_transactions "
                        + "WHERE source_uuid = ? OR target_uuid = ? ORDER BY id DESC LIMIT ?")) {
            statement.setString(1, id.toString());
            statement.setString(2, id.toString());
            statement.setInt(3, limit);
            try (ResultSet result = statement.executeQuery()) {
                List<TransactionRow> rows = new ArrayList<>();
                while (result.next()) {
                    rows.add(new TransactionRow(
                            result.getLong("id"),
                            TransactionType.valueOf(result.getString("type")),
                            uuid(result.getString("source_uuid")),
                            uuid(result.getString("target_uuid")),
                            result.getLong("amount"),
                            result.getString("reason"),
                            Instant.ofEpochMilli(result.getLong("created_at"))));
                }
                return rows;
            }
        }
    }

    private static Optional<UUID> uuid(String value) {
        return value == null ? Optional.empty() : Optional.of(UUID.fromString(value));
    }
}
