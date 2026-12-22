package dev.areasurvival.coins;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

public final class AreaCoins extends JavaPlugin implements Coins, Listener {
    static final long MOST = 1_000_000_000L;
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Map<UUID, Long> cache = new ConcurrentHashMap<>();
    private ExecutorService thread;
    private Storage storage;
    private Link link;
    private String place = "";
    private boolean polling, failing;

    @Override public void onEnable() {
        saveDefaultConfig();
        thread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "AreaCoins database"); t.setDaemon(true); return t; });
        link = new Link(this);
        connect();
        Bukkit.getServicesManager().register(Coins.class, this, this, ServicePriority.Normal);
        Commands c = new Commands(this);
        getCommand("coins").setExecutor(c);
        getCommand("vote").setExecutor(c);
        getServer().getPluginManager().registerEvents(this, this);
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) hook("PlaceholderAPI", () -> new Placeholders(this).register());
        if (getConfig().getBoolean("vault") && getServer().getPluginManager().isPluginEnabled("Vault")) hook("Vault", () -> Vault.register(this));
        Bukkit.getScheduler().runTaskTimer(this, this::poll, 20, 60);
        Bukkit.getScheduler().runTaskTimer(this, () -> link.ask(), 60, 100);
        Bukkit.getOnlinePlayers().forEach(this::load);
    }

    private void hook(String name, Runnable r) {
        try { r.run(); getLogger().info("Coins are available in " + name + "."); }
        catch (RuntimeException | LinkageError e) { getLogger().warning(name + " can't be used: " + e); }
    }

    @Override public void onDisable() {
        if (thread == null) return;
        if (link != null) link.close();
        thread.shutdown();
        try { if (!thread.awaitTermination(8, TimeUnit.SECONDS)) getLogger().warning("The database didn't answer in time."); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (storage != null) storage.close();
    }

    /** Picks the database. The connection itself is opened with the first query, on the database thread. */
    private void connect() {
        String kind = getConfig().getString("storage", "auto"), prefix = getConfig().getString("table-prefix", "areacoins_").replaceAll("[^A-Za-z0-9_]", "");
        Storage next = null;
        if (kind.equalsIgnoreCase("mysql")) {
            next = Storage.mysql(getConfig().getString("mysql.address", ""), getConfig().getString("mysql.database", ""), getConfig().getString("mysql.username", ""), getConfig().getString("mysql.password", ""), prefix);
            place = "the MySQL database from config.yml";
        } else if (kind.equalsIgnoreCase("auto")) {
            File f = new File(getDataFolder().getParentFile(), "LuckPerms/config.yml");
            YamlConfiguration lp = YamlConfiguration.loadConfiguration(f);
            if (List.of("mysql", "mariadb").contains(lp.getString("storage-method", "").toLowerCase(java.util.Locale.ROOT))) {
                next = Storage.mysql(lp.getString("data.address", ""), lp.getString("data.database", ""), lp.getString("data.username", ""), lp.getString("data.password", ""), prefix);
                place = "LuckPerms' database";
            }
        }
        if (next == null) {
            next = Storage.file(new File(getDataFolder(), "coins.db"), prefix);
            place = "a file on this server";
            if (!kind.equalsIgnoreCase("file")) getLogger().warning("LuckPerms has no MySQL or MariaDB database here, so coins only count on this server. See storage in config.yml.");
        }
        Storage old = storage, now = next;
        storage = next;
        thread.execute(() -> { if (old != null) old.close(); });
        run(() -> now.poll(List.of(), new HashMap<>())).whenComplete((x, e) -> {
            if (e == null) getLogger().info("Coins are stored in " + place + ".");
        });
    }

    void reload() {
        reloadConfig();
        connect();
        Bukkit.getOnlinePlayers().forEach(this::load);
    }

    String place() { return place; }

    // ------------------------------------------------------------------ database thread

    /** Runs on the database thread, completes on the main thread. */
    <T> CompletableFuture<T> run(Callable<T> work) {
        CompletableFuture<T> f = new CompletableFuture<>();
        thread.execute(() -> {
            T out = null;
            Exception bad = null;
            try { out = work.call(); } catch (Exception e) { bad = e; }
            report(bad);
            T value = out;
            Exception error = bad;
            Runnable done = () -> { if (error == null) f.complete(value); else f.completeExceptionally(error); };
            if (isEnabled()) Bukkit.getScheduler().runTask(this, done); else done.run();
        });
        return f;
    }

    void main(Runnable r) { if (isEnabled()) Bukkit.getScheduler().runTask(this, r); }

    /** For the console, RCON and Vault, which need the answer at once. If it takes too long it's called off, unless it has already begun. */
    <T> T now(Callable<T> work) throws Exception {
        AtomicInteger state = new AtomicInteger();
        var f = thread.submit(() -> {
            if (!state.compareAndSet(0, 1)) return null;
            try { T out = work.call(); report(null); return out; } catch (Exception e) { report(e); throw e; }
        });
        try {
            try { return f.get(2, TimeUnit.SECONDS); }
            catch (TimeoutException e) {
                if (state.compareAndSet(0, 2)) throw new SQLException("the database is too slow");
                return f.get(10, TimeUnit.SECONDS);
            }
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception x ? x : e;
        }
    }

    private void report(Exception e) {
        if (e == null) {
            if (failing) getLogger().info("The coin database works again.");
            failing = false;
        } else {
            if (!failing) getLogger().warning("Coin database: " + e.getMessage());
            failing = true;
        }
    }

    private void poll() {
        if (polling) return;
        polling = true;
        List<UUID> here = Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList();
        Map<UUID, Long> balances = new HashMap<>();
        Storage s = storage;
        run(() -> s.poll(here, balances)).whenComplete((news, e) -> {
            polling = false;
            if (e != null) return;
            run(() -> s.setting("website")).thenAccept(link::set);
            if (!here.isEmpty()) run(() -> s.newRanks(here)).thenAccept(ranks -> {
                for (Storage.Rank r : ranks) { Player p = Bukkit.getPlayer(r.player()); if (p != null) thank(p, r.group()); }
            });
            balances.forEach(this::update);
            for (Storage.News n : news) { Player p = Bukkit.getPlayer(n.player()); if (p != null && n.change() > 0) tell(p, n.change(), n.reason()); }
        });
    }

    CompletableFuture<Void> rankChanged(UUID p, String group, boolean add, String ref) { Storage s = storage; return run(() -> s.rankChanged(p, group, add, ref)); }

    /** Without a second argument, getString falls back to the built-in config.yml, which older installations need here. */
    private String text(String key) { String s = getConfig().getString("rank-message." + key); return s == null ? "" : s; }

    /** What a player sees when a bought rank has arrived. */
    void thank(Player p, String group) {
        String name = text("names." + group);
        if (name.isEmpty()) name = group;
        TagResolver known = TagResolver.resolver(Placeholder.component("rank", MM.deserialize(name)), Placeholder.unparsed("player", p.getName()));
        p.showTitle(Title.title(MM.deserialize(text("title"), known), MM.deserialize(text("subtitle"), known),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(1))));
        for (String line : getConfig().getStringList("rank-message.chat"))
            if (!line.contains("/cosmetics") || Bukkit.getCommandMap().getCommand("cosmetics") != null) p.sendMessage(MM.deserialize(line, known)); // not every server has them
        String sound = text("sound");
        if (!sound.isBlank() && Key.parseable(sound)) p.playSound(Sound.sound(Key.key(sound), Sound.Source.MASTER, .8f, 1));
    }

    // ------------------------------------------------------------------ players

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) { load(e.getPlayer()); }

    @EventHandler public void onQuit(PlayerQuitEvent e) { cache.remove(e.getPlayer().getUniqueId()); }

    private void load(Player p) {
        UUID id = p.getUniqueId();
        String name = p.getName();
        Storage s = storage;
        run(() -> s.joined(id, name)).thenAccept(j -> {
            if (!p.isOnline()) return;
            update(id, j.balance());
            if (j.away() > 0) Bukkit.getScheduler().runTaskLater(this, () -> say(p, "You got <#ffc23d>" + amount(j.away()) + "</#ffc23d> while you were away. Now you have " + amount(cached(p)) + "."), 40);
        });
    }

    private void update(UUID id, long balance) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) return;
        Long before = cache.put(id, balance);
        if (before != null && before != balance) new CoinsChangeEvent(p, before, balance).callEvent();
    }

    private void tell(Player p, long got, String reason) {
        p.sendMessage(MM.deserialize("<#ffc23d>+" + amount(got) + "</#ffc23d><gray><for> You have " + amount(cached(p)) + ".",
                Placeholder.component("for", Component.text(reason.isBlank() ? "." : " for " + reason + "."))));
    }

    static void say(CommandSender to, String mm) {
        Component c = MM.deserialize("<gray>" + mm);
        to.sendMessage(c);
    }

    static String amount(long n) { return String.format(java.util.Locale.ROOT, "%,d", n).replace(",", "'") + (n == 1 ? " coin" : " coins"); }

    private static long check(long amount) {
        if (amount < 1 || amount > MOST) throw new IllegalArgumentException("Coins have to be between 1 and " + MOST);
        return amount;
    }

    private Storage.Result after(Storage.Result r, long change, String reason) {
        if (r.player() == null) return r;
        update(r.player(), r.balance());
        Player p = Bukkit.getPlayer(r.player());
        if (p != null && change > 0 && r.status() == Storage.Status.DONE) tell(p, change, reason);
        return r;
    }

    private static boolean online(UUID p) { return Bukkit.getPlayer(p) != null; }

    // ------------------------------------------------------------------ for other plugins

    @Override public long cached(Player p) { return cache.getOrDefault(p.getUniqueId(), 0L); }

    @Override public CompletableFuture<Long> balance(UUID p) { Storage s = storage; return run(() -> s.balance(p)); }

    @Override public CompletableFuture<Boolean> take(UUID p, long amount, String reason) {
        long n = check(amount);
        boolean here = online(p);
        Storage s = storage;
        return run(() -> s.change(p, -n, reason, null, here)).thenApply(r -> after(r, -n, reason).status() == Storage.Status.DONE);
    }

    @Override public CompletableFuture<Long> give(UUID p, long amount, String reason) {
        long n = check(amount);
        boolean here = online(p);
        Storage s = storage;
        return run(() -> s.change(p, n, reason, null, here)).thenApply(r -> after(r, n, reason).balance());
    }

    // ------------------------------------------------------------------ for commands and Vault, on the main thread

    Storage.Result giveNow(String name, long amount, String reason, String ref) throws Exception {
        Player p = Bukkit.getPlayerExact(name);
        UUID id = p == null ? null : p.getUniqueId();
        Storage s = storage;
        return after(now(() -> s.giveByName(name, id, check(amount), reason, ref)), amount, reason);
    }

    /** Coins from the website. Something with the same ref is only paid once. */
    CompletableFuture<Storage.Result> giveOnce(String name, long amount, String reason, String ref) {
        Player p = Bukkit.getPlayerExact(name);
        UUID id = p == null ? null : p.getUniqueId();
        Storage s = storage;
        return run(() -> s.giveByName(name, id, check(amount), reason, ref)).thenApply(r -> after(r, amount, reason));
    }

    Link link() { return link; }

    void linkNow(String both) throws Exception {
        Storage s = storage;
        now(() -> s.setting("website", both));
        link.set(both);
    }

    Storage.Result takeNow(UUID p, long amount, String reason) throws Exception {
        boolean here = online(p);
        Storage s = storage;
        return after(now(() -> s.change(p, -check(amount), reason, null, here)), -amount, reason);
    }

    Storage.Result setNow(UUID p, long amount) throws Exception {
        boolean here = online(p);
        Storage s = storage;
        return after(now(() -> s.set(p, amount, "set by an admin", here)), 0, "");
    }

    long balanceNow(UUID p) throws Exception { Storage s = storage; return now(() -> s.balance(p)); }

    /** Null if nobody with this name has ever joined. */
    UUID find(String name) throws Exception {
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) return p.getUniqueId();
        Storage s = storage;
        return now(() -> s.find(name));
    }

    List<Storage.Entry> historyNow(UUID p, int n) throws Exception { Storage s = storage; return now(() -> s.history(p, n)); }

}
