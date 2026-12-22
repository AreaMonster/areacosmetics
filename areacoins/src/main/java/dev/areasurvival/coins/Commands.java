package dev.areasurvival.coins;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static dev.areasurvival.coins.AreaCoins.amount;
import static dev.areasurvival.coins.AreaCoins.say;

final class Commands implements TabExecutor {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd.MM. HH:mm").withZone(ZoneId.systemDefault());
    private final AreaCoins plugin;

    Commands(AreaCoins plugin) { this.plugin = plugin; }

    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("vote")) { vote(s, "Vote on every list, once a day. You get coins for each vote."); return true; }
        boolean admin = s.hasPermission("areacoins.admin");
        if (a.length == 0 || !admin) {
            if (s instanceof Player p) vote(p, "You have <#ffc23d>" + amount(plugin.cached(p)) + "</#ffc23d>. Vote for us to get more.");
            else help(s);
            return true;
        }
        try {
            admin(s, a);
        } catch (Exception e) {
            // The website looks for "failed" and tries again later
            say(s, "failed: " + String.valueOf(e.getMessage()).replace("<", ""));
        }
        return true;
    }

    private void vote(CommandSender s, String text) {
        say(s, text);
        String url = plugin.getConfig().getString("vote-url", "");
        if (!url.isBlank()) s.sendMessage(Component.text(s instanceof Player ? "Open the vote page" : url, TextColor.color(0xffc23d), TextDecoration.UNDERLINED).clickEvent(ClickEvent.openUrl(url)));
    }

    private void admin(CommandSender s, String[] a) throws Exception {
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> { plugin.reload(); say(s, "Reloaded. Coins are stored in " + plugin.place() + "."); return; }
            case "status" -> {
                long t = System.nanoTime();
                plugin.balanceNow(new UUID(0, 0));
                say(s, "Coins are stored in " + plugin.place() + ". It answered in " + (System.nanoTime() - t) / 1_000_000 + " ms.");
                say(s, "Website: " + plugin.link().describe() + ".");
                return;
            }
            case "link" -> { link(s, a); return; }
            case "rankmessage" -> {
                Player p = a.length == 3 ? Bukkit.getPlayerExact(a[1]) : null;
                if (p == null) { say(s, "/coins rankmessage [player] [rank] shows them the message for a bought rank, they have to be on this server"); return; }
                plugin.thank(p, a[2].toLowerCase(Locale.ROOT));
                say(s, "ok: shown to " + p.getName() + ". They don't get a rank from this.");
                return;
            }
            case "unlink" -> { plugin.linkNow(null); say(s, "The website is disconnected on all servers."); return; }
            default -> { }
        }
        if (a.length < 2) { help(s); return; }
        String name = a[1];
        if (!name.matches("[.A-Za-z0-9_]{1,32}")) { say(s, "failed: that isn't a player name"); return; }
        long n = 0;
        if (List.of("give", "take", "set", "buy").contains(sub)) {
            try { n = Long.parseLong(a.length > 2 ? a[2] : ""); } catch (NumberFormatException e) { n = -1; }
            if (n > AreaCoins.MOST || n < (sub.equals("set") ? 0 : 1)) { say(s, "failed: give a whole number of coins, like /coins " + sub + " " + name + " 10"); return; }
        }
        if (sub.equals("give")) { give(s, name, n, a); return; }
        UUID id = plugin.find(name);
        if (id == null) { say(s, "failed: " + name + " has never been on a server with AreaCoins"); return; }
        switch (sub) {
            case "take" -> {
                Storage.Result r = plugin.takeNow(id, n, a.length > 3 ? rest(a, 3) : "taken by an admin");
                say(s, r.status() == Storage.Status.DONE ? "ok: took " + amount(n) + " from " + name + ", " + amount(r.balance()) + " left" : "failed: " + name + " only has " + amount(r.balance()));
            }
            case "set" -> { plugin.setNow(id, n); say(s, "ok: " + name + " now has " + amount(n)); }
            case "buy" -> buy(s, name, n, a);
            case "balance", "history" -> {
                say(s, name + " has <#ffc23d>" + amount(plugin.balanceNow(id)) + "</#ffc23d>.");
                if (sub.equals("history")) for (Storage.Entry e : plugin.historyNow(id, 15))
                    s.sendMessage(Component.text(TIME.format(Instant.ofEpochMilli(e.time())) + "  " + (e.change() > 0 ? "+" : "") + e.change() + "  " + e.reason(), NamedTextColor.GRAY));
            }
            default -> help(s);
        }
    }

    /** /coins link address key: kept in the database, so one server is enough. Console only, because chat commands end up in the log. */
    private void link(CommandSender s, String[] a) throws Exception {
        if (a.length == 1) { say(s, "Website: " + plugin.link().describe() + "."); return; }
        if (s instanceof Player) { say(s, "Do that in the console, otherwise the key ends up in the server log."); return; }
        String url = a[1].replaceFirst("/+$", ""), wrong = Link.check(url);
        if (wrong != null) { say(s, "failed: " + wrong); return; }
        if (a.length != 3 || !a[2].matches("[A-Za-z0-9_-]{20,200}")) { say(s, "failed: that isn't the whole key. Copy the line from the website again: coins link [address] [key]"); return; }
        plugin.linkNow(url + " " + a[2]);
        say(s, "Saved for all servers. In a few seconds, coins status shows whether it works.");
    }

    /** /coins give name 10 [reason] [#ref]: something with the same ref is only paid once, so the website can safely ask twice. */
    private void give(CommandSender s, String name, long n, String[] a) throws Exception {
        String ref = a.length > 3 && a[a.length - 1].startsWith("#") ? a[a.length - 1].substring(1) : null;
        String reason = a.length > 3 ? rest(ref == null ? a : Arrays.copyOf(a, a.length - 1), 3) : "";
        Storage.Result r = plugin.giveNow(name, n, reason, ref);
        say(s, switch (r.status()) {
            case ALREADY -> "ok: that was already paid";
            case WAITING -> "ok: " + name + " gets " + amount(n) + " when they join";
            default -> "ok: gave " + amount(n) + " to " + name + ", now " + amount(r.balance());
        });
    }

    /** /coins buy name 50 give {player} diamond 1: runs the command only if the coins were there. For menu and NPC plugins. */
    private void buy(CommandSender s, String name, long price, String[] a) throws Exception {
        Player p = Bukkit.getPlayerExact(name);
        if (a.length < 4) { say(s, "/coins buy [player] [price] [command], for example /coins buy " + name + " 50 give {player} diamond"); return; }
        if (p == null) { say(s, "failed: " + name + " isn't on this server"); return; }
        String command = rest(a, 3).replace("{player}", p.getName()).replaceFirst("^/", "");
        String what = "command: " + command;
        Storage.Result r = plugin.takeNow(p.getUniqueId(), price, what);
        if (r.status() != Storage.Status.DONE) {
            vote(p, "That costs <#ffc23d>" + amount(price) + "</#ffc23d> and you have " + amount(r.balance()) + ".");
            if (s != p) say(s, "failed: not enough coins");
            return;
        }
        boolean ok;
        try { ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command); } catch (RuntimeException e) { ok = false; plugin.getLogger().warning("/coins buy: " + command + " failed: " + e.getCause()); }
        if (!ok) {
            plugin.giveNow(p.getName(), price, "a purchase that didn't work", null);
            say(s, "failed: the command didn't work, the coins were given back");
            return;
        }
        say(p, "Paid <#ffc23d>" + amount(price) + "</#ffc23d>. You have " + amount(r.balance()) + " left.");
        if (s != p) say(s, "ok: " + name + " paid " + amount(price));
    }

    private static String rest(String[] a, int from) { return String.join(" ", Arrays.copyOfRange(a, from, a.length)); }

    private void help(CommandSender s) {
        for (String l : List.of("<white>/coins give [player] [coins] [reason]", "<white>/coins take [player] [coins] [reason]", "<white>/coins set [player] [coins]",
                "<white>/coins balance [player]</white> and <white>history [player]", "<white>/coins buy [player] [price] [command]</white>: runs the command if they can pay, {player} is the name",
                "<white>/coins link [address] [key]</white> and <white>unlink</white>: connect the website", "<white>/coins rankmessage [player] [rank]</white>: see the message for a bought rank", "<white>/coins status</white> and <white>reload")) say(s, l);
    }

    @Override public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (!cmd.getName().equals("coins") || !s.hasPermission("areacoins.admin")) return List.of();
        if (a.length == 1) return List.of("give", "take", "set", "balance", "history", "buy", "link", "unlink", "rankmessage", "status", "reload").stream().filter(x -> x.startsWith(a[0].toLowerCase(Locale.ROOT))).toList();
        return a.length == 2 ? null : List.of();
    }
}
