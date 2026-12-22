package dev.areasurvival.coins;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** After the coins of a player on this server changed, wherever that happened. */
public final class CoinsChangeEvent extends PlayerEvent {
    private static final HandlerList HANDLERS = new HandlerList();
    private final long before, now;

    CoinsChangeEvent(Player player, long before, long now) {
        super(player);
        this.before = before;
        this.now = now;
    }

    public long getBefore() { return before; }

    public long getNow() { return now; }

    @Override public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
