package br.com.m4trixdev.storage;

import br.com.m4trixdev.api.StorageException;
import org.sqlite.SQLiteConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Owns the SQLite connection and the single thread allowed to use it.
 *
 * <p>SQLite serializes writers anyway, so one connection on one thread avoids lock contention and makes the
 * submission order the execution order. Services rely on that: work submitted earlier is guaranteed to have
 * committed before work submitted later starts, which is what keeps caches and the database in step without
 * extra locking.
 */
public final class Database implements AutoCloseable {

    private static final long SHUTDOWN_TIMEOUT_SECONDS = 30;
    private static final int BUSY_TIMEOUT_MILLIS = 5_000;

    private final Connection connection;
    private final ExecutorService executor;
    private final Logger logger;
    private volatile Thread databaseThread;
    // Both only touched on the database thread.
    private boolean inTransaction;
    private final List<Runnable> afterCommit = new ArrayList<>();

    private Database(Connection connection, Logger logger) {
        this.connection = connection;
        this.logger = logger;
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "PlayerSystems-Database");
            thread.setDaemon(true);
            databaseThread = thread;
            return thread;
        });
    }

    public static Database openSqlite(Path file, Logger logger) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            SQLiteConfig config = new SQLiteConfig();
            config.enforceForeignKeys(true);
            config.setJournalMode(SQLiteConfig.JournalMode.WAL);
            config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
            config.setBusyTimeout(BUSY_TIMEOUT_MILLIS);
            Connection connection = config.createConnection("jdbc:sqlite:" + file.toAbsolutePath());
            return new Database(connection, logger);
        } catch (IOException | SQLException e) {
            throw new StorageException("Could not open SQLite database at " + file.toAbsolutePath(), e);
        }
    }

    /**
     * Runs work on the database thread in auto-commit mode.
     */
    public <T> CompletableFuture<T> submit(SqlWork<T> work) {
        return schedule(() -> execute(work));
    }

    /**
     * Runs work on the database thread inside a transaction that is committed when the work returns and rolled
     * back if it throws. Work that is already running inside a transaction joins it.
     */
    public <T> CompletableFuture<T> transaction(SqlWork<T> work) {
        return schedule(() -> inTransaction ? execute(work) : executeInTransaction(work));
    }

    /**
     * Registers an action to run on the database thread right after the current transaction commits, before any
     * other queued work starts. It is discarded if the transaction rolls back. Outside a transaction the action runs
     * immediately, since every statement has already committed.
     *
     * <p>In-memory state derived from the database is updated this way: it never shows uncommitted changes, and the
     * next piece of work always validates against the state it produced.
     */
    public void afterCommit(Runnable action) {
        requireDatabaseThread();
        if (inTransaction) {
            afterCommit.add(action);
        } else {
            runSafely(action);
        }
    }

    /**
     * The shared connection. Only repositories call this, and only from work passed to {@link #submit} or
     * {@link #transaction}.
     */
    public Connection connection() {
        requireDatabaseThread();
        return connection;
    }

    private void requireDatabaseThread() {
        if (Thread.currentThread() != databaseThread) {
            throw new IllegalStateException("The database connection was used outside the database thread");
        }
    }

    /**
     * Waits for queued work to finish, then closes the connection. Blocks for at most 30 seconds.
     */
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                logger.severe("Database work did not finish within " + SHUTDOWN_TIMEOUT_SECONDS
                        + " seconds; pending changes may be lost");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        try {
            connection.close();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Could not close the database connection", e);
        }
    }

    private <T> CompletableFuture<T> schedule(Task<T> task) {
        // Work started from a dependent stage that is already on the database thread runs inline; queueing it would
        // deadlock a caller that joins the result.
        if (Thread.currentThread() == databaseThread) {
            return complete(task);
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            executor.execute(() -> complete(task, future));
        } catch (RejectedExecutionException e) {
            future.completeExceptionally(new StorageException("The database is closed", e));
        }
        return future;
    }

    private static <T> CompletableFuture<T> complete(Task<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        complete(task, future);
        return future;
    }

    private static <T> void complete(Task<T> task, CompletableFuture<T> future) {
        T result;
        try {
            result = task.run();
        } catch (Throwable e) {
            future.completeExceptionally(e);
            return;
        }
        future.complete(result);
    }

    private <T> T execute(SqlWork<T> work) {
        try {
            return work.run();
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    private <T> T executeInTransaction(SqlWork<T> work) {
        try {
            connection.setAutoCommit(false);
        } catch (SQLException e) {
            throw failure(e);
        }
        inTransaction = true;
        T result;
        try {
            result = work.run();
            connection.commit();
        } catch (SQLException e) {
            rollback();
            throw failure(e);
        } catch (RuntimeException | Error e) {
            rollback();
            throw e;
        } finally {
            inTransaction = false;
            restoreAutoCommit();
        }
        List<Runnable> actions = new ArrayList<>(afterCommit);
        afterCommit.clear();
        actions.forEach(this::runSafely);
        return result;
    }

    private void runSafely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            // The transaction already committed; failing the caller now would misreport the stored state.
            logger.log(Level.SEVERE, "A post-commit action failed", e);
        }
    }

    private void rollback() {
        afterCommit.clear();
        try {
            connection.rollback();
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Could not roll back a failed transaction", e);
        }
    }

    private void restoreAutoCommit() {
        try {
            connection.setAutoCommit(true);
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Could not restore auto-commit mode", e);
        }
    }

    private StorageException failure(SQLException e) {
        logger.log(Level.SEVERE, "Database operation failed", e);
        return new StorageException("Database operation failed: " + e.getMessage(), e);
    }

    @FunctionalInterface
    private interface Task<T> {
        T run();
    }
}
