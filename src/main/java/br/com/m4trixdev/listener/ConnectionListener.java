package br.com.m4trixdev.listener;

import br.com.m4trixdev.bukkit.PermissionBridge;
import br.com.m4trixdev.profile.ProfileRegistry;
import br.com.m4trixdev.session.SessionTracker;
import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Ties profile, session and permission lifecycles to the player's connection.
 *
 * <p>Profiles are loaded during {@link AsyncPlayerPreLoginEvent}, which Paper fires off the server thread
 * specifically so plugins can block on I/O there; by the time the player joins, their data is in memory. Each load
 * is released exactly once: when another plugin denies the login (connection close is then never fired), or when
 * the connection closes.
 */
public final class ConnectionListener implements Listener {

    private static final long LOAD_TIMEOUT_SECONDS = 10;
    private static final Component LOAD_FAILED = Component.text(
            "Your player data could not be loaded. Please try again in a moment.", NamedTextColor.RED);

    private final ProfileRegistry profiles;
    private final SessionTracker sessions;
    private final PermissionBridge permissions;
    private final Logger logger;

    public ConnectionListener(ProfileRegistry profiles, SessionTracker sessions, PermissionBridge permissions,
                              Logger logger) {
        this.profiles = profiles;
        this.sessions = sessions;
        this.permissions = permissions;
        this.logger = logger;
    }

    // LOW so that plugins listening later see a login already denied if the data failed to load.
    @EventHandler(priority = EventPriority.LOW)
    public void loadProfile(AsyncPlayerPreLoginEvent event) {
        try {
            profiles.acquire(event.getUniqueId(), event.getName()).get(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, LOAD_FAILED);
        } catch (ExecutionException | TimeoutException e) {
            logger.log(Level.WARNING, "Could not load the profile of " + event.getName(), e);
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, LOAD_FAILED);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void releaseDeniedLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            profiles.release(event.getUniqueId());
        }
    }

    // LOWEST so other plugins' join handlers already see the session and permissions.
    @EventHandler(priority = EventPriority.LOWEST)
    public void startSession(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (!profiles.isLoaded(id)) {
            // Only possible if the plugin was enabled while this player was mid-login.
            logger.warning("Disconnecting " + player.getName() + ": their profile was not loaded before joining");
            player.kick(LOAD_FAILED);
            return;
        }
        sessions.start(id);
        permissions.apply(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void endSession(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        sessions.end(id);
        permissions.detach(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void releaseProfile(PlayerConnectionCloseEvent event) {
        profiles.release(event.getPlayerUniqueId());
    }
}
