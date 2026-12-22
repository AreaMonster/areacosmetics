package dev.areasurvival.cosmetics;

import org.bukkit.entity.Player;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Where choices are stored. Values are short ids; a null value removes the entry. */
interface Sync {
    Map<String, String> load(Player p);

    void save(Player p, String key, String value);

    Map<String, String> loadOverrides();

    void saveOverride(String key, String value);

    String describe();

    /** Can {@link #grant} be used? */
    default boolean grants() { return false; }

    /** Gives a permission for good. Fails if it couldn't be saved. */
    default CompletableFuture<Void> grant(Player p, String permission) { return CompletableFuture.failedFuture(new UnsupportedOperationException("needs LuckPerms")); }

    default void close() {}
}
