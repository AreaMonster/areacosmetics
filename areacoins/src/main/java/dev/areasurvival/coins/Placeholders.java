package dev.areasurvival.coins;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** %areacoins_balance% (1250) and %areacoins_text% (1'250 coins) for TAB, holograms and scoreboards. */
final class Placeholders extends PlaceholderExpansion {
    private final AreaCoins plugin;

    Placeholders(AreaCoins plugin) { this.plugin = plugin; }

    @Override public String getIdentifier() { return "areacoins"; }

    @Override public String getAuthor() { return "AreaMonster"; }

    @Override public String getVersion() { return plugin.getPluginMeta().getVersion(); }

    @Override public boolean persist() { return true; }

    @Override public String onRequest(OfflinePlayer who, String key) {
        Player p = who == null ? null : who.getPlayer();
        if (p == null) return "";
        return switch (key) {
            case "balance" -> String.valueOf(plugin.cached(p));
            case "text" -> AreaCoins.amount(plugin.cached(p));
            default -> null;
        };
    }
}
