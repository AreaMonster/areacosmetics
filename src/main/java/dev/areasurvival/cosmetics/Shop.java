package dev.areasurvival.cosmetics;

import dev.areasurvival.coins.Coins;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Buying single items with coins. Without the AreaCoins plugin nothing has a price and none of this shows up. */
final class Shop {
    private final AreaCosmetics plugin;
    private final Set<UUID> busy = new HashSet<>();

    Shop(AreaCosmetics plugin) { this.plugin = plugin; }

    boolean open() { return plugin.sync().grants() && Bukkit.getPluginManager().isPluginEnabled("AreaCoins"); }

    /** 0 if it can't be bought with coins. */
    long price(Cosmetic c) { return price(c.type(), c.key(), plugin.catalog().rank(c)); }

    long blockHatPrice() { return plugin.catalog().ranks().isEmpty() ? 0 : price(CosmeticType.HAT, "hat.block", plugin.catalog().ranks().getFirst()); }

    private long price(CosmeticType t, String key, String rank) {
        if (!open()) return 0;
        String item = "coin-prices.items." + key;
        return Math.max(0, plugin.getConfig().isSet(item) ? plugin.getConfig().getLong(item) : plugin.getConfig().getLong("coin-prices." + t.key + "." + rank));
    }

    long coins(Player p) { return open() ? Bank.coins(p) : 0; }

    static String amount(long n) { return String.format(java.util.Locale.ROOT, "%,d", n).replace(",", "'") + (n == 1 ? " coin" : " coins"); }

    void buy(Player p, Cosmetic c) {
        long price = price(c);
        if (price < 1 || !plugin.catalog().enabled(c)) return;
        buy(p, c.name(), c.permission(), price, () -> plugin.catalog().owns(p, c), () -> {
            plugin.wardrobe().pick(p, c.type(), c.id());
            plugin.menus().category(p, c.type());
        });
    }

    void buyBlockHat(Player p) {
        long price = blockHatPrice();
        if (price > 0) buy(p, "/hat with any block", "areacosmetics.hat.block", price, () -> plugin.catalog().ownsBlockHat(p), () -> plugin.menus().category(p, CosmeticType.HAT));
    }

    private void buy(Player p, String name, String permission, long price, java.util.function.BooleanSupplier owned, Runnable after) {
        UUID id = p.getUniqueId();
        if (owned.getAsBoolean() || !busy.add(id)) return; // a double click must not pay twice
        Bank.take(p, price, name).whenComplete((paid, error) -> {
            if (error != null || !paid) {
                busy.remove(id);
                p.closeInventory();
                Text.send(p, error != null ? "<#ff9a90>That didn't work just now. You haven't paid anything." : "You need " + amount(price) + " for that and have " + amount(coins(p)) + ".");
                return;
            }
            plugin.sync().grant(p, permission).whenComplete((x, failed) -> Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (failed != null) {
                    plugin.getLogger().warning("Could not give " + p.getName() + " " + permission + ", giving the coins back: " + failed);
                    Bank.back(id, price);
                    if (p.isOnline()) { p.closeInventory(); Text.send(p, "<#ff9a90>That didn't work. You get your coins back."); }
                    return;
                }
                if (!p.isOnline()) return;
                p.playSound(p, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.MASTER, .6f, 1.3f);
                Text.send(p, "<white>" + name + "</white> is yours for good. You have <#ffc23d>" + amount(coins(p)) + "</#ffc23d> left.");
                after.run();
            }));
        });
    }

    /** Kept apart, so the plugin also loads without AreaCoins. */
    private static final class Bank {
        static long coins(Player p) { return Coins.get().cached(p); }

        static java.util.concurrent.CompletableFuture<Boolean> take(Player p, long n, String what) { return Coins.get().take(p.getUniqueId(), n, what); }

        static void back(UUID p, long n) { Coins.get().give(p, n, "a purchase that didn't work"); }
    }
}
