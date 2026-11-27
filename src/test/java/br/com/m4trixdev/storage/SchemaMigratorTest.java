package br.com.m4trixdev.storage;

import br.com.m4trixdev.support.TestDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SchemaMigratorTest {

    @TempDir
    Path directory;

    @Test
    void migratingAnUpToDateDatabaseChangesNothing() {
        Database database = TestDatabase.open(directory, Clock.systemUTC());
        try {
            new SchemaMigrator(database, Clock.systemUTC(), TestDatabase.LOGGER).migrate();

            assertEquals(1, database.submit(() -> {
                try (Statement statement = database.connection().createStatement();
                     ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM schema_version")) {
                    result.next();
                    return result.getInt(1);
                }
            }).join());
        } finally {
            database.close();
        }
    }

    @Test
    void refusesASchemaNewerThanThisRelease() {
        Database database = TestDatabase.open(directory, Clock.systemUTC());
        try {
            database.submit(() -> {
                try (Statement statement = database.connection().createStatement()) {
                    statement.execute("INSERT INTO schema_version VALUES (99, 'V99__future.sql', 0)");
                }
                return null;
            }).join();

            assertThrows(IllegalStateException.class,
                    () -> new SchemaMigrator(database, Clock.systemUTC(), TestDatabase.LOGGER).migrate());
        } finally {
            database.close();
        }
    }

    @Test
    void splitsScriptsIntoStatementsWithoutComments() {
        String script = """
                -- header comment; with a semicolon
                CREATE TABLE a (id INTEGER); -- trailing

                CREATE TABLE b (id INTEGER);
                """;

        assertEquals(List.of("CREATE TABLE a (id INTEGER)", "CREATE TABLE b (id INTEGER)"),
                SchemaMigrator.statements(script));
    }
}
