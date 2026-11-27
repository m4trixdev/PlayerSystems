package br.com.m4trixdev.bukkit;

import org.bukkit.plugin.Plugin;

import java.util.concurrent.Executor;

/**
 * Runs tasks on the server thread: immediately when already there, otherwise on the next tick.
 */
public final class MainThreadExecutor implements Executor {

    private final Plugin plugin;

    public MainThreadExecutor(Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(Runnable task) {
        if (plugin.getServer().isPrimaryThread()) {
            task.run();
            return;
        }
        // The scheduler refuses tasks from a disabled plugin. Anything still arriving then is a reply to a player
        // or a permission refresh, both meaningless once the plugin is shutting down.
        if (plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTask(plugin, task);
        }
    }
}
