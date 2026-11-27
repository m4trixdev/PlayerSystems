# Contributing

Issues and pull requests are welcome. For larger changes, open an issue first so the approach can be discussed
before you spend time on it.

## Setup

You need Git and nothing else: the Gradle wrapper downloads Gradle, and Gradle downloads a Java 25 toolchain if one
is not installed.

```
./gradlew build
```

`build` compiles with all lint warnings treated as errors and runs the tests. A pull request should pass it.

## Rules the code relies on

These are not style preferences; breaking them causes bugs that tests may not catch.

- **Bukkit stays at the edge.** Only `Main`, `bukkit/`, `listener/` and `command/` may import `org.bukkit`,
  `io.papermc` or `net.kyori`. Everything else must remain testable without a server.
- **SQL stays in `storage/`.** Services call repositories inside `Database.submit` or `Database.transaction`, never
  JDBC directly.
- **Repositories run on the database thread.** `Database.connection()` throws anywhere else.
- **In-memory state changes after commit.** Update caches and snapshots from `Database.afterCommit`, not from a
  `thenApply` on the returned future: a dependent stage may run after the next queued task has already read the old
  state.
- **Never block the server thread** on a future after startup.
- **Migrations are append-only.** Add a new `V<n>__description.sql` under `src/main/resources/db/sqlite/` and list it
  in `SchemaMigrator`; never edit one that has been released.
- **Public API changes** need Javadoc stating threading and failure behaviour, and a `CHANGELOG.md` entry.

## Tests

Tests use real SQLite databases in a JUnit `@TempDir` and `MutableClock` for time. Prefer asserting on stored state
over asserting on calls. A bug fix should come with a test that fails without it.

## Commits

Keep commits focused and write the subject in the imperative ("Reject transfers to the same account").
