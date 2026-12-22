package dev.areasurvival.coins;

import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;

import java.util.List;
import java.util.UUID;

/** Lets plugins that only know Vault use coins. Vault wants its answer at once, so this waits for the database for a moment. */
@SuppressWarnings("deprecation")
final class Vault extends AbstractEconomy {
    private final AreaCoins plugin;

    private Vault(AreaCoins plugin) { this.plugin = plugin; }

    static void register(AreaCoins plugin) { Bukkit.getServicesManager().register(Economy.class, new Vault(plugin), plugin, ServicePriority.High); }

    @Override public boolean isEnabled() { return plugin.isEnabled(); }

    @Override public String getName() { return "AreaCoins"; }

    @Override public int fractionalDigits() { return 0; }

    @Override public String format(double n) { return AreaCoins.amount((long) Math.ceil(n)); }

    @Override public String currencyNamePlural() { return "coins"; }

    @Override public String currencyNameSingular() { return "coin"; }

    @Override public double getBalance(String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) return plugin.cached(p);
        try { UUID id = plugin.find(name); return id == null ? 0 : plugin.balanceNow(id); } catch (Exception e) { return 0; }
    }

    @Override public boolean has(String name, double n) { return getBalance(name) >= Math.ceil(n); }

    @Override public EconomyResponse withdrawPlayer(String name, double n) {
        long c = (long) Math.ceil(n); // half a coin costs a whole one
        if (n < 0 || c > AreaCoins.MOST) return new EconomyResponse(n, 0, ResponseType.FAILURE, "Invalid amount");
        if (c == 0) return new EconomyResponse(0, getBalance(name), ResponseType.SUCCESS, null);
        try {
            UUID id = plugin.find(name);
            if (id == null) return new EconomyResponse(n, 0, ResponseType.FAILURE, "Unknown player");
            Storage.Result r = plugin.takeNow(id, c, "a shop");
            return r.status() == Storage.Status.DONE ? new EconomyResponse(c, r.balance(), ResponseType.SUCCESS, null) : new EconomyResponse(n, r.balance(), ResponseType.FAILURE, "Not enough coins");
        } catch (Exception e) { return new EconomyResponse(n, 0, ResponseType.FAILURE, "The coin database can't be reached"); }
    }

    @Override public EconomyResponse depositPlayer(String name, double n) {
        long c = (long) Math.floor(n);
        if (n < 0 || c > AreaCoins.MOST) return new EconomyResponse(n, 0, ResponseType.FAILURE, "Invalid amount");
        if (c == 0) return new EconomyResponse(0, getBalance(name), ResponseType.SUCCESS, null);
        try { return new EconomyResponse(c, plugin.giveNow(name, c, "", null).balance(), ResponseType.SUCCESS, null); }
        catch (Exception e) { return new EconomyResponse(n, 0, ResponseType.FAILURE, "The coin database can't be reached"); }
    }

    @Override public boolean hasAccount(String name) { return true; }
    @Override public boolean hasAccount(String name, String world) { return true; }
    @Override public boolean createPlayerAccount(String name) { return true; }
    @Override public boolean createPlayerAccount(String name, String world) { return true; }
    @Override public double getBalance(String name, String world) { return getBalance(name); }
    @Override public boolean has(String name, String world, double n) { return has(name, n); }
    @Override public EconomyResponse withdrawPlayer(String name, String world, double n) { return withdrawPlayer(name, n); }
    @Override public EconomyResponse depositPlayer(String name, String world, double n) { return depositPlayer(name, n); }

    @Override public boolean hasBankSupport() { return false; }
    private static EconomyResponse noBank() { return new EconomyResponse(0, 0, ResponseType.NOT_IMPLEMENTED, "There are no banks"); }
    @Override public EconomyResponse createBank(String name, String player) { return noBank(); }
    @Override public EconomyResponse deleteBank(String name) { return noBank(); }
    @Override public EconomyResponse bankBalance(String name) { return noBank(); }
    @Override public EconomyResponse bankHas(String name, double n) { return noBank(); }
    @Override public EconomyResponse bankWithdraw(String name, double n) { return noBank(); }
    @Override public EconomyResponse bankDeposit(String name, double n) { return noBank(); }
    @Override public EconomyResponse isBankOwner(String name, String player) { return noBank(); }
    @Override public EconomyResponse isBankMember(String name, String player) { return noBank(); }
    @Override public List<String> getBanks() { return List.of(); }
}
