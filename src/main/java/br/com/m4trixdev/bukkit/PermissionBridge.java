package br.com.m4trixdev.bukkit;

import br.com.m4trixdev.api.profile.Profile;
import br.com.m4trixdev.profile.ProfileRegistry;
import br.com.m4trixdev.rank.RankChangeListener;
import br.com.m4trixdev.rank.RankRegistry;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Applies rank permissions to online players through one Bukkit permission attachment per player.
 *
 * <p>Attachments are rebuilt rather than patched: rank changes are rare and a rebuild cannot leave behind a node
 * that inheritance no longer grants. All attachment work happens on the server thread.
 */
public final class PermissionBridge implements RankChangeListener {

    private final Plugin plugin;
    private final ProfileRegistry profiles;
    private final RankRegistry ranks;
    private final Executor mainThread;
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();

    public PermissionBridge(Plugin plugin, ProfileRegistry profiles, RankRegistry ranks, Executor mainThread) {
        this.plugin = plugin;
        this.profiles = profiles;
        this.ranks = ranks;
        this.mainThread = mainThread;
    }

    public void apply(Player player) {
        detach(player.getUniqueId());
        Optional<Profile> profile = profiles.loaded(player.getUniqueId());
        if (profile.isEmpty()) {
            return;
        }
        PermissionAttachment attachment = player.addAttachment(plugin);
        // Bukkit offers no bulk setter, so each call recalculates the player's permissions. Rank permission sets
        // are small enough for this to be cheap, and it only runs on join or when ranks change.
        ranks.permissionsOf(profile.get()).forEach(attachment::setPermission);
        attachments.put(player.getUniqueId(), attachment);
    }

    public void detach(UUID playerId) {
        PermissionAttachment attachment = attachments.remove(playerId);
        if (attachment != null) {
            attachment.remove();
        }
    }

    public void detachAll() {
        attachments.values().forEach(PermissionAttachment::remove);
        attachments.clear();
    }

    @Override
    public void ranksChanged() {
        mainThread.execute(() -> plugin.getServer().getOnlinePlayers().forEach(this::apply));
    }

    @Override
    public void playerRanksChanged(UUID playerId) {
        mainThread.execute(() -> {
            Player player = plugin.getServer().getPlayer(playerId);
            if (player != null) {
                apply(player);
            }
        });
    }
}
