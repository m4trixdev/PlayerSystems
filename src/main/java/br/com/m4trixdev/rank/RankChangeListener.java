package br.com.m4trixdev.rank;

import java.util.UUID;

/**
 * Notified after rank changes commit. Called on the database thread: implementations must hand any Bukkit work to
 * the server thread.
 */
public interface RankChangeListener {

    /** Rank permissions, weights, parents or membership changed in a way that may affect any player. */
    void ranksChanged();

    /** Only the ranks assigned to this player changed. */
    void playerRanksChanged(UUID playerId);
}
