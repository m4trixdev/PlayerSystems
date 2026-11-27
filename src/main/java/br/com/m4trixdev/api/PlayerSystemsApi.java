package br.com.m4trixdev.api;

import br.com.m4trixdev.api.economy.EconomyService;
import br.com.m4trixdev.api.profile.ProfileService;
import br.com.m4trixdev.api.rank.RankService;
import br.com.m4trixdev.api.session.SessionService;

/**
 * Entry point for plugins integrating with PlayerSystems.
 *
 * <p>The implementation is registered in Bukkit's {@code ServicesManager} while PlayerSystems is enabled:
 *
 * <pre>{@code
 * PlayerSystemsApi api = Bukkit.getServicesManager().load(PlayerSystemsApi.class);
 * }</pre>
 *
 * <h2>Threading</h2>
 * Methods returning {@link java.util.concurrent.CompletableFuture} never block the calling thread. Their futures
 * complete on PlayerSystems' database thread, so dependent stages must not call the Bukkit API or perform slow work
 * directly; hand the result to the server thread instead, e.g. with
 * {@code thenAcceptAsync(action, runnable -> Bukkit.getScheduler().runTask(plugin, runnable))}.
 * Methods with plain return types read in-memory state and are safe to call from any thread.
 *
 * <h2>Failures</h2>
 * Invalid arguments (null values, malformed names) throw immediately. Rejections that depend on stored state are
 * reported through result types or exceptional completion with a documented exception. A future that completes with
 * {@link StorageException} means the database could not be reached and nothing was changed.
 */
public interface PlayerSystemsApi {

    ProfileService profiles();

    EconomyService economy();

    RankService ranks();

    SessionService sessions();
}
