package br.com.m4trixdev.storage;

import br.com.m4trixdev.api.StorageException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * Applies versioned SQL scripts from {@code db/sqlite/} in order and records each applied version, so a database
 * created by an older release is upgraded in place. Each script runs in its own transaction.
 */
public final class SchemaMigrator {

    // Listed explicitly because a plugin jar cannot be scanned reliably for resources. Append, never edit or reorder.
    private static final List<String> MIGRATIONS = List.of(
            "V1__initial_schema.sql"
    );

    private final Database database;
    private final Clock clock;
    private final Logger logger;

    public SchemaMigrator(Database database, Clock clock, Logger logger) {
        this.database = database;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Brings the schema up to date, blocking until done. Intended for plugin startup, before any other work.
     */
    public void migrate() {
        database.submit(() -> {
            try (Statement statement = database.connection().createStatement()) {
                statement.execute("CREATE TABLE IF NOT EXISTS schema_version ("
                        + "version INTEGER PRIMARY KEY, script TEXT NOT NULL, applied_at INTEGER NOT NULL)");
            }
            return null;
        }).join();

        int current = database.submit(this::currentVersion).join();
        if (current > MIGRATIONS.size()) {
            throw new IllegalStateException("The database schema (version " + current + ") is newer than this "
                    + "release supports (version " + MIGRATIONS.size() + "). Update PlayerSystems.");
        }
        for (int version = current + 1; version <= MIGRATIONS.size(); version++) {
            String script = MIGRATIONS.get(version - 1);
            int target = version;
            database.transaction(() -> {
                apply(script);
                record(target, script);
                return null;
            }).join();
            logger.info("Applied database migration " + script);
        }
    }

    private int currentVersion() throws SQLException {
        try (Statement statement = database.connection().createStatement();
             ResultSet result = statement.executeQuery("SELECT COALESCE(MAX(version), 0) FROM schema_version")) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private void apply(String script) throws SQLException {
        try (Statement statement = database.connection().createStatement()) {
            for (String sql : statements(read(script))) {
                statement.execute(sql);
            }
        }
    }

    private void record(int version, String script) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "INSERT INTO schema_version (version, script, applied_at) VALUES (?, ?, ?)")) {
            statement.setInt(1, version);
            statement.setString(2, script);
            statement.setLong(3, clock.millis());
            statement.executeUpdate();
        }
    }

    private static String read(String script) {
        String path = "db/sqlite/" + script;
        try (InputStream input = SchemaMigrator.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IllegalStateException("Migration " + path + " is missing from the plugin jar");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new StorageException("Could not read migration " + path, e);
        }
    }

    /**
     * Splits a script on semicolons. Migrations are plain DDL without triggers or string literals containing
     * semicolons, which keeps this split safe; {@code --} comments are stripped first.
     */
    static List<String> statements(String script) {
        StringBuilder withoutComments = new StringBuilder();
        for (String line : script.split("\n")) {
            int comment = line.indexOf("--");
            withoutComments.append(comment >= 0 ? line.substring(0, comment) : line).append('\n');
        }
        List<String> statements = new ArrayList<>();
        for (String part : withoutComments.toString().split(";")) {
            String sql = part.strip();
            if (!sql.isEmpty()) {
                statements.add(sql);
            }
        }
        return statements;
    }
}
