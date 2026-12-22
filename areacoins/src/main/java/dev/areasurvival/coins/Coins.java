package dev.areasurvival.coins;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Coins for other plugins. Add {@code softdepend: [AreaCoins]} (or {@code depend}) to your plugin.yml, then:
 *
 * <pre>{@code
 * Coins.get().take(player.getUniqueId(), 50, "Speed boost").thenAccept(paid -> {
 *     if (paid) giveBoost(player);
 *     else player.sendMessage("You need 50 coins.");
 * });
 * }</pre>
 *
 * Every future completes on the main thread, so you can use the Bukkit API right away. Don't call join() or get() on
 * them from the main thread, that would wait forever. If the database can't be reached a future fails and nothing has
 * been paid; add exceptionally(...) if you want to tell the player.
 */
public interface Coins {

    static Coins get() {
        Coins c = Bukkit.getServicesManager().load(Coins.class);
        if (c == null) throw new IllegalStateException("AreaCoins isn't running");
        return c;
    }

    /** What an online player has, without waiting. Changes from other servers show up within a few seconds. For menus and scoreboards; use take() to charge. */
    long cached(Player player);

    CompletableFuture<Long> balance(UUID player);

    /** Takes the coins if there are enough. False: not enough, nothing was taken. The reason is what the player bought. */
    CompletableFuture<Boolean> take(UUID player, long amount, String reason);

    /** Gives coins and returns the new balance. The player is told: "+10 coins for [reason]". */
    CompletableFuture<Long> give(UUID player, long amount, String reason);
}
