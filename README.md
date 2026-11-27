# PlayerSystems

Player infrastructure for Paper servers: persistent profiles, an internal economy, ranks with inheritance and
permissions, and session tracking, exposed to other plugins through one asynchronous API.

## Goal

Most servers rebuild the same foundation in every project: load player data on join, keep a balance, assign ranks,
measure playtime. PlayerSystems does that once, with the parts that are usually done carelessly treated as the core
of the work:

- no database access on the server thread after startup;
- money stored as integers, never `double`, and every operation atomic;
- caches that are ordered after the writes they reflect, instead of guessing when to expire;
- a public API that says in its types which calls are asynchronous.

## Technologies

- Java 25
- Paper API 26.3 (`io.papermc.paper:paper-api:26.3.build.+`)
- SQLite through [sqlite-jdbc](https://github.com/xerial/sqlite-jdbc) 3.54.1.0
- Gradle 9.8.0 (wrapper included)
- JUnit 6.1.3

## Requirements

- A Paper server for Minecraft 26.3. Other versions have not been tested.
- Java 25, as required by Paper 26.3.

## Installation

1. Build the jar (see [Building](#building)) or download it from the latest CI run.
2. Copy `PlayerSystems-<version>.jar` into the server's `plugins/` folder.
3. Start the server. On first start Paper downloads the SQLite driver declared under `libraries` in `plugin.yml`, and
   PlayerSystems creates `plugins/PlayerSystems/config.yml` and the database file.

The SQLite driver loads a native library, which Java 24 and later report with a warning unless the server is
started with `--enable-native-access=ALL-UNNAMED`.

## Modules

```
br.com.m4trixdev
├── Main                  wiring and lifecycle
├── api/                  public interfaces and immutable value types
├── profile/              ProfileRegistry: loaded profiles, offline lookups
├── economy/              Bank: balances, transfers, transaction log; CurrencyUnit
├── rank/                 RankRegistry: ranks, inheritance, permission resolution
├── session/              SessionTracker: joins, quits, playtime
├── storage/              Database (connection + thread), migrations, repositories — all SQL lives here
├── cache/                ExpiringCache
├── config/               config.yml parsing and validation
├── bukkit/               permission attachments, server-thread executor
├── listener/             connection lifecycle
└── command/              Brigadier commands
```

Only `Main`, `bukkit`, `listener` and `command` import Bukkit or Paper classes. The other packages are plain Java,
which is why they can be tested against a real database without a server.

Dependencies point one way: `listener`/`command` → services (`profile`, `economy`, `rank`, `session`) → `storage`.
`rank` and `session` update loaded profiles through `profile`; nothing depends on `listener` or `command`.

### How the pieces stay consistent

All database work runs on a single thread that owns the one SQLite connection. SQLite serializes writers anyway, and
a single queue turns submission order into execution order: anything submitted after a write sees that write. The
rest of the design leans on that guarantee.

- **Profiles** are loaded during `AsyncPlayerPreLoginEvent`, which Paper fires off the server thread so plugins can
  block on I/O. Loads are reference-counted: a duplicate login shares the existing profile instead of loading it
  twice, and the profile is dropped when the last connection closes. Changes are written through immediately, so
  dropping a profile never loses data.
- **Economy** operations read and write inside one transaction. Since no other transaction can interleave, the
  balance checked is the balance written; conditional `UPDATE`s and `CHECK` constraints back that up. Balances are
  not cached; a primary-key lookup in SQLite is cheaper than reasoning about stale money.
- **Ranks** are held in an immutable snapshot. A mutation validates against the snapshot, writes, and publishes the
  new snapshot right after commit, before the next queued task runs. Two concurrent changes therefore cannot both
  pass validation against the same old state, which keeps inheritance free of cycles without locks.
- **Sessions** store a start timestamp; durations are computed when asked. A session stays in memory until the write
  that adds it to the stored playtime commits, so playtime totals count it exactly once.
- **Caches**: offline profile lookups are cached for five minutes and invalidated by every committed change to that
  profile. The expiry only bounds the damage of a missed invalidation.

## Using the API

Add the jar to your plugin's compile classpath and declare the dependency in `plugin.yml`. No artifact is published
to a Maven repository yet.

```kotlin
dependencies {
    compileOnly(files("libs/PlayerSystems-1.0.0.jar"))
}
```

```yaml
depend: [PlayerSystems]
```

The API is registered in Bukkit's services manager:

```java
PlayerSystemsApi api = getServer().getServicesManager().load(PlayerSystemsApi.class);
```

| Service | Purpose |
| --- | --- |
| `profiles()` | profile snapshots: `loaded(uuid)` for online players, `find`/`findByName` for anyone |
| `economy()` | `balance`, `deposit`, `withdraw`, `transfer`, `history`, `format` |
| `ranks()` | rank CRUD, permissions, parents, player ranks, `permissionValue` |
| `sessions()` | `current`, `openSessions`, `isOnline`, `totalPlaytime`, `recentSessions` |

Rules that hold across the API:

- Methods returning `CompletableFuture` never block. Their futures complete on PlayerSystems' database thread, so
  switch to the server thread before touching Bukkit, and do not block inside a dependent stage.
- Methods with plain return types read memory and are safe from any thread.
- Malformed arguments throw immediately. State-dependent rejections arrive as a `TransactionResult` status or as a
  `RankException` with a `Reason`. `StorageException` means the database failed and nothing changed.
- Amounts are `BigDecimal` with at most two decimal places. They are never rounded: `0.001` is rejected.

## Integration example

A shop that charges for an item, promotes a player and shows their stats:

```java
public final class ShopPlugin extends JavaPlugin {

    private PlayerSystemsApi playerSystems;
    private Executor mainThread;

    @Override
    public void onEnable() {
        playerSystems = getServer().getServicesManager().load(PlayerSystemsApi.class);
        if (playerSystems == null) {
            getLogger().severe("PlayerSystems is not enabled");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        mainThread = task -> getServer().getScheduler().runTask(this, task);
    }

    public void buySword(Player player) {
        BigDecimal price = new BigDecimal("250.00");
        playerSystems.economy()
                .withdraw(player.getUniqueId(), price, "Shop: diamond sword")
                .thenAcceptAsync(result -> deliver(player, result), mainThread);
    }

    private void deliver(Player player, TransactionResult result) {
        if (!player.isOnline()) {
            return;
        }
        if (result.isSuccess()) {
            player.getInventory().addItem(new ItemStack(Material.DIAMOND_SWORD));
            player.sendMessage(Component.text("Bought! Balance: "
                    + playerSystems.economy().format(result.balance().orElseThrow())));
        } else {
            player.sendMessage(Component.text("Purchase failed: " + result.status()));
        }
    }

    public void promote(Player player) {
        playerSystems.ranks().addPlayerRank(player.getUniqueId(), "vip")
                .exceptionallyAsync(error -> {
                    getLogger().warning("Could not promote " + player.getName() + ": " + error.getMessage());
                    return null;
                }, mainThread);
    }

    public void showStats(Player player) {
        playerSystems.profiles().loaded(player.getUniqueId()).ifPresent(profile ->
                player.sendMessage(Component.text("First joined: " + profile.firstJoin())));
        playerSystems.sessions().totalPlaytime(player.getUniqueId())
                .thenAcceptAsync(total -> player.sendMessage(Component.text("Played " + total.toHours() + "h")),
                        mainThread);
    }
}
```

Note that `promote` relies on the `vip` rank existing; create it first with `/rank create vip 10`.

## Commands and permissions

| Command | Permission | Default |
| --- | --- | --- |
| `/balance` (`/bal`) | `playersystems.command.balance` | everyone |
| `/balance <player>` | `playersystems.command.balance.others` | op |
| `/pay <player> <amount>` | `playersystems.command.pay` | everyone |
| `/economy give\|take <player> <amount>` (`/eco`) | `playersystems.command.economy` | op |
| `/playtime [player]` | `playersystems.command.playtime`, `.others` for other players | everyone / op |
| `/rank ...` | `playersystems.command.rank` | op |

`/rank` subcommands:

```
/rank list
/rank info <rank>
/rank create <rank> [weight]
/rank delete <rank>
/rank weight <rank> <weight>
/rank permission <rank> set <node> [true|false]
/rank permission <rank> unset <node>
/rank parent <rank> add|remove <parent>
/rank player <player> [add|remove <rank>]
```

Permission resolution: a rank's own permissions override inherited ones; among parents and among a player's ranks,
the higher weight wins, with ties broken by name. Every player holds the default rank. Rank permissions are applied
through a Bukkit permission attachment, so `Player#hasPermission` reflects them alongside operator status and other
plugins.

## Configuration

`plugins/PlayerSystems/config.yml`:

```yaml
storage:
  file: playersystems.db

economy:
  currency-symbol: "$"
  starting-balance: "0.00"
  max-balance: "1000000000.00"

ranks:
  default-rank: default
```

- `storage.file` — SQLite database, relative to the plugin folder.
- `economy.starting-balance` — given to an account the first time it is used.
- `economy.max-balance` — deposits and transfers that would exceed it are rejected. At most `1000000000000.00`.
- `ranks.default-rank` — created on startup if missing.

A missing key falls back to its default with a warning. An invalid value, or a file that is not valid YAML, stops
the plugin from enabling, and the log names the key. Unknown keys are reported so typos do not go unnoticed. Changes
take effect on restart.

## Building

```
./gradlew build
```

The jar is written to `build/libs/`. Gradle downloads a Java 25 toolchain if none is installed.

## Tests

```
./gradlew test
```

The tests cover everything outside the Bukkit packages and run against real SQLite databases in temporary
directories, with a controllable clock instead of sleeps. They check, among other things, that concurrent transfers
neither create nor destroy money, that concurrent opposite parent links cannot form a cycle, that rejected operations
leave balances untouched, that playtime is counted exactly once while a session is being saved, and that sessions cut
short by a crash are closed without inventing playtime.

The listener, command and permission-attachment code is not covered by automated tests; it needs a running server.

## License

[MIT](LICENSE)
