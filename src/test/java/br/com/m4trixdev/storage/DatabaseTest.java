package br.com.m4trixdev.storage;

import br.com.m4trixdev.api.StorageException;
import br.com.m4trixdev.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DatabaseTest {

    @TempDir
    Path directory;

    private Database database;

    @BeforeEach
    void setUp() {
        database = TestDatabase.open(directory, Clock.systemUTC());
        database.submit(() -> {
            try (Statement statement = database.connection().createStatement()) {
                statement.execute("CREATE TABLE items (name TEXT PRIMARY KEY)");
            }
            return null;
        }).join();
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void transactionIsRolledBackWhenWorkThrows() {
        CompletionException failure = assertThrows(CompletionException.class, () -> database.transaction(() -> {
            insert("first");
            throw new IllegalStateException("abort");
        }).join());

        assertInstanceOf(IllegalStateException.class, failure.getCause());
        assertEquals(0, storedCount());
    }

    @Test
    void sqlFailureRollsBackEarlierStatementsAndSurfacesAsStorageException() {
        CompletionException failure = assertThrows(CompletionException.class, () -> database.transaction(() -> {
            insert("duplicate");
            insert("duplicate");
            return null;
        }).join());

        assertInstanceOf(StorageException.class, failure.getCause());
        assertEquals(0, storedCount());
    }

    @Test
    void afterCommitActionsRunOnlyOnceTheTransactionCommitted() {
        List<String> events = new ArrayList<>();

        database.transaction(() -> {
            insert("committed");
            // Inside the transaction the row is visible to this connection, but autocommit is off until the commit.
            database.afterCommit(() -> events.add("committed, autocommit=" + autoCommit()));
            return null;
        }).join();
        assertThrows(CompletionException.class, () -> database.transaction(() -> {
            database.afterCommit(() -> events.add("rolled back"));
            throw new IllegalStateException("abort");
        }).join());

        assertEquals(List.of("committed, autocommit=true"), events);
    }

    @Test
    void workQueuedLaterSeesEverythingCommittedEarlier() {
        database.transaction(() -> {
            insert("a");
            return null;
        });
        int seen = database.submit(this::count).join();

        assertEquals(1, seen);
    }

    @Test
    void workStartedFromTheDatabaseThreadRunsInlineInsteadOfDeadlocking() throws Exception {
        int result = database.submit(() -> database.submit(() -> 42).join())
                .get(5, TimeUnit.SECONDS);

        assertEquals(42, result);
    }

    @Test
    void connectionCannotBeUsedFromAnotherThread() {
        assertThrows(IllegalStateException.class, () -> database.connection());
    }

    @Test
    void closedDatabaseRejectsNewWork() {
        database.close();

        CompletionException failure = assertThrows(CompletionException.class, () -> database.submit(() -> 1).join());
        assertInstanceOf(StorageException.class, failure.getCause());
    }

    @Test
    void closeWaitsForQueuedWork() {
        for (int i = 0; i < 50; i++) {
            String name = "item" + i;
            database.submit(() -> {
                insert(name);
                return null;
            });
        }
        database.close();

        Database reopened = Database.openSqlite(directory.resolve("test.db"), TestDatabase.LOGGER);
        try {
            assertEquals(50, reopened.submit(() -> {
                try (Statement statement = reopened.connection().createStatement();
                     ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM items")) {
                    result.next();
                    return result.getInt(1);
                }
            }).join());
        } finally {
            reopened.close();
        }
    }

    private void insert(String name) throws SQLException {
        try (PreparedStatement statement = database.connection().prepareStatement("INSERT INTO items VALUES (?)")) {
            statement.setString(1, name);
            statement.executeUpdate();
        }
    }

    private int storedCount() {
        return database.submit(this::count).join();
    }

    private boolean autoCommit() {
        try {
            return database.connection().getAutoCommit();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private int count() throws SQLException {
        try (Statement statement = database.connection().createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM items")) {
            result.next();
            return result.getInt(1);
        }
    }
}
