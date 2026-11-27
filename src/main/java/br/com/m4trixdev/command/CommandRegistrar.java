package br.com.m4trixdev.command;

import br.com.m4trixdev.api.PlayerSystemsApi;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * Registers every command through Paper's lifecycle API. The commands use only the public
 * {@link PlayerSystemsApi}, the same surface available to other plugins.
 */
public final class CommandRegistrar {

    private CommandRegistrar() {
    }

    public static void register(Plugin plugin, PlayerSystemsApi api, Executor mainThread) {
        AsyncReply reply = new AsyncReply(mainThread, plugin.getLogger());
        EconomyCommands economy = new EconomyCommands(api, plugin.getServer(), reply);
        PlaytimeCommand playtime = new PlaytimeCommand(api, plugin.getServer(), reply);
        RankCommand rank = new RankCommand(api, plugin.getServer(), reply);

        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            Commands commands = event.registrar();
            commands.register(economy.balance(), "Show a balance", List.of("bal"));
            commands.register(economy.pay(), "Send money to another player", List.of());
            commands.register(economy.economy(), "Give or take money", List.of("eco"));
            commands.register(playtime.node(), "Show time played", List.of());
            commands.register(rank.node(), "Manage ranks and player ranks", List.of());
        });
    }
}
