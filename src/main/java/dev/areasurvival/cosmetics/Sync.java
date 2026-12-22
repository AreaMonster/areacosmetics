package dev.areasurvival.cosmetics;

import org.bukkit.entity.Player;

import java.util.Map;

/** Where choices are stored. Values are short ids; a null value removes the entry. */
interface Sync {
    Map<String, String> load(Player p);

    void save(Player p, String key, String value);

    Map<String, String> loadOverrides();

    void saveOverride(String key, String value);

    String describe();

    default void close() {}
}
