package br.com.m4trixdev;

import br.com.m4trixdev.api.PlayerSystemsApi;
import br.com.m4trixdev.bukkit.MainThreadExecutor;
import br.com.m4trixdev.bukkit.PermissionBridge;
import br.com.m4trixdev.command.CommandRegistrar;
import br.com.m4trixdev.config.InvalidSettingsException;
import br.com.m4trixdev.config.Settings;
import br.com.m4trixdev.config.SettingsParser;
import br.com.m4trixdev.economy.Bank;
import br.com.m4trixdev.listener.ConnectionListener;
import br.com.m4trixdev.profile.ProfileRegistry;
import br.com.m4trixdev.rank.RankRegistry;
import br.com.m4trixdev.session.SessionTracker;
import br.com.m4trixdev.storage.AccountRepository;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;
import br.com.m4trixdev.storage.RankRepository;
import br.com.m4trixdev.storage.SchemaMigrator;
import br.com.m4trixdev.storage.SessionRepository;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

/**
 * Wires the components together and owns their lifecycle. Everything that is not Bukkit glue lives in the
 * component packages and is unaware of this class.
 */
public final class Main extends JavaPlugin {

    private Database database;
    private SessionTracker sessions;
    private PermissionBridge permissions;

    @Override
    public void onEnable() {
        Settings settings;
        try {
            settings = loadSettings();
        } catch (InvalidSettingsException e) {
            disableWith("Invalid configuration, PlayerSystems will not start: " + e.getMessage(), null);
            return;
        }

        Clock clock = Clock.systemUTC();
        ProfileRegistry profiles;
        RankRegistry ranks;
        SessionTracker sessionTracker;
        Bank bank;
        try {
            database = Database.openSqlite(getDataPath().resolve(settings.storageFile()), getLogger());
            ProfileRepository profileRepository = new ProfileRepository(database);
            profiles = new ProfileRegistry(database, profileRepository, clock);
            bank = new Bank(database, new AccountRepository(database), profileRepository, settings.currency(), clock);
            ranks = new RankRegistry(database, new RankRepository(database), profileRepository, profiles,
                    settings.defaultRank());
            sessionTracker = new SessionTracker(database, new SessionRepository(database), profileRepository, profiles,
                    clock, getLogger());

            // The only blocking database calls on the server thread: nothing can run before the schema and the
            // ranks are in place, and they finish before any player can connect.
            new SchemaMigrator(database, clock, getLogger()).migrate();
            ranks.load();
            sessionTracker.recoverInterrupted();
        } catch (RuntimeException e) {
            disableWith("Could not prepare the database, PlayerSystems will not start", unwrap(e));
            return;
        }

        MainThreadExecutor mainThread = new MainThreadExecutor(this);
        sessions = sessionTracker;
        permissions = new PermissionBridge(this, profiles, ranks, mainThread);
        ranks.setListener(permissions);

        PlayerSystemsApi api = new PlayerSystemsServices(profiles, bank, ranks, sessionTracker);
        getServer().getPluginManager().registerEvents(
                new ConnectionListener(profiles, sessionTracker, permissions, getLogger()), this);
        CommandRegistrar.register(this, api, mainThread);
        getServer().getServicesManager().register(PlayerSystemsApi.class, api, this, ServicePriority.Normal);

        adoptOnlinePlayers(profiles, mainThread);
    }

    @Override
    public void onDisable() {
        getServer().getServicesManager().unregisterAll(this);
        if (permissions != null) {
            permissions.detachAll();
        }
        // Paper disables plugins before disconnecting players, so their quit events would arrive too late.
        if (sessions != null) {
            sessions.endAll();
        }
        if (database != null) {
            database.close();
        }
    }

    private Settings loadSettings() throws InvalidSettingsException {
        saveDefaultConfig();
        // Loaded directly instead of through getConfig(), which logs YAML syntax errors and carries on with an
        // empty configuration.
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(getDataPath().resolve("config.yml").toFile());
        } catch (IOException | InvalidConfigurationException e) {
            throw new InvalidSettingsException("config.yml", "(file)", "could not be read: " + e.getMessage());
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (String key : yaml.getKeys(true)) {
            if (!yaml.isConfigurationSection(key)) {
                values.put(key, yaml.get(key));
            }
        }
        return new SettingsParser("config.yml", getLogger()::warning).parse(values);
    }

    /**
     * Picks up players who were already online when the plugin was enabled, e.g. after a reload. Their profiles are
     * released by the usual connection-close handler.
     */
    private void adoptOnlinePlayers(ProfileRegistry profiles, MainThreadExecutor mainThread) {
        for (Player player : getServer().getOnlinePlayers()) {
            profiles.acquire(player.getUniqueId(), player.getName()).whenCompleteAsync((profile, error) -> {
                if (error != null) {
                    getLogger().log(Level.SEVERE, "Could not load the profile of " + player.getName(), unwrap(error));
                    return;
                }
                if (player.isOnline()) {
                    sessions.start(player.getUniqueId());
                    permissions.apply(player);
                }
            }, mainThread);
        }
    }

    private void disableWith(String message, Throwable cause) {
        getLogger().log(Level.SEVERE, message, cause);
        getServer().getPluginManager().disablePlugin(this);
    }

    private static Throwable unwrap(Throwable error) {
        return error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
    }
}
