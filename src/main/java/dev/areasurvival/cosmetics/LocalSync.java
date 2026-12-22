package dev.areasurvival.cosmetics;

import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Fallback without LuckPerms: choices only count on this server. */
final class LocalSync implements Sync {
    private final AreaCosmetics plugin;
    private final File file;

    LocalSync(AreaCosmetics plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "overrides.yml");
    }

    @Override public Map<String, String> load(Player p) {
        Map<String, String> out = new HashMap<>();
        var data = p.getPersistentDataContainer();
        for (NamespacedKey k : data.getKeys())
            if (k.getNamespace().equals(plugin.getName().toLowerCase(java.util.Locale.ROOT)) && data.has(k, PersistentDataType.STRING))
                out.put(k.getKey(), data.get(k, PersistentDataType.STRING));
        return out;
    }

    @Override public void save(Player p, String key, String value) {
        NamespacedKey k = new NamespacedKey(plugin, key);
        if (value == null) p.getPersistentDataContainer().remove(k);
        else p.getPersistentDataContainer().set(k, PersistentDataType.STRING, value);
    }

    @Override public Map<String, String> loadOverrides() {
        Map<String, String> out = new HashMap<>();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String k : y.getKeys(true)) if (y.isString(k)) out.put(k, y.getString(k));
        return out;
    }

    @Override public void saveOverride(String key, String value) {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        y.set(key, value);
        try { y.save(file); } catch (IOException e) { plugin.getLogger().warning("Could not save overrides.yml: " + e); }
    }

    @Override public String describe() { return "this server only (LuckPerms not found)"; }
}
