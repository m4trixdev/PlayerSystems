package br.com.m4trixdev.support;

import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.SchemaMigrator;

import java.nio.file.Path;
import java.time.Clock;
import java.util.logging.Logger;

public final class TestDatabase {

    public static final Logger LOGGER = Logger.getLogger("PlayerSystemsTest");

    private TestDatabase() {
    }

    /**
     * Opens a real SQLite database in {@code directory} with the production schema applied.
     */
    public static Database open(Path directory, Clock clock) {
        Database database = Database.openSqlite(directory.resolve("test.db"), LOGGER);
        new SchemaMigrator(database, clock, LOGGER).migrate();
        return database;
    }
}
