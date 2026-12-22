package dev.areasurvival.cosmetics;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class AreaCosmetics extends JavaPlugin implements Listener {

    private Catalog catalog;
    private Sync sync;
    private Wardrobe wardrobe;
    private Pack pack;
    private Hats hats;
    private Trails trails;
    private Pets pets;
    private JoinEffects joinEffects;
    private Menus menus;
    private Commands commands;
    private Shop shop;
    private Set<CosmeticType> allowed = EnumSet.noneOf(CosmeticType.class);

    @Override public void onEnable() {
        saveDefaultConfig();
        catalog = new Catalog(this);
        sync = new LocalSync(this);
        if (getServer().getPluginManager().isPluginEnabled("LuckPerms")) try {
            sync = new LuckPermsSync(this);
        } catch (RuntimeException | LinkageError e) {
            getLogger().warning("LuckPerms can't be used, choices only count on this server: " + e);
        }
        wardrobe = new Wardrobe(this);
        pack = new Pack(this);
        hats = new Hats(this);
        trails = new Trails(this);
        try {
            pets = new Pets(this);
        } catch (IOException e) {
            throw new IllegalStateException("pets.json is missing from the jar", e);
        }
        joinEffects = new JoinEffects(this);
        shop = new Shop(this);
        menus = new Menus(this);
        commands = new Commands(this);
        for (String c : List.of("cosmetics", "hat", "trail", "pet")) getCommand(c).setExecutor(commands);
        for (Listener l : List.of(this, pack, hats, pets, new Menu.Clicks())) getServer().getPluginManager().registerEvents(l, this);

        reload();
        Bukkit.getScheduler().runTaskTimer(this, () -> { pets.tick(); trails.tick(); }, 20, 2);
        Bukkit.getScheduler().runTaskTimer(this, hats::tick, 40, 40);
        getLogger().info("This server is \"" + serverName() + "\" and allows: " + String.join(", ", allowedKeys()) + ". Choices are stored in " + sync.describe() + ".");
    }

    @Override public void onDisable() {
        if (pets != null) pets.removeAll();
        if (joinEffects != null) joinEffects.removeAll();
        if (hats != null) hats.removeAll();
        if (sync != null) sync.close();
    }

    void reload() {
        reloadConfig();
        Set<CosmeticType> now = EnumSet.noneOf(CosmeticType.class);
        String server = getConfig().getString("server", "");
        if (!getConfig().isConfigurationSection("servers." + server))
            getLogger().warning("config.yml: server \"" + server + "\" isn't listed under servers, so nothing is shown here.");
        for (String k : getConfig().getStringList("servers." + server + ".allow")) {
            CosmeticType t = CosmeticType.of(k);
            if (t != null) now.add(t); else getLogger().warning("config.yml: unknown entry \"" + k + "\" under servers." + server);
        }
        allowed = now;
        catalog.reload();
        hats.reload();
        catalog.setOverrides(sync.loadOverrides());
        pack.reload();
        refreshAll();
    }

    // ------------------------------------------------------------------ this server

    boolean allowed(CosmeticType t) { return allowed.contains(t); }

    List<String> allowedKeys() {
        if (allowed.isEmpty()) return List.of("nothing");
        return allowed.stream().map(t -> t.key).toList();
    }

    void allow(CosmeticType t, boolean on) {
        if (on) allowed.add(t); else allowed.remove(t);
        getConfig().set("servers." + getConfig().getString("server", "") + ".allow", allowed.stream().map(x -> x.key).toList());
        saveConfig();
        refreshAll();
    }

    String serverName() {
        String s = getConfig().getString("server", "");
        return getConfig().getString("servers." + s + ".name", s);
    }

    /** "Lobby, Freebuild and Festivals" */
    String worksIn(CosmeticType t) {
        List<String> names = new ArrayList<>();
        ConfigurationSection all = getConfig().getConfigurationSection("servers");
        if (all != null) for (String s : all.getKeys(false))
            if (all.getStringList(s + ".allow").stream().anyMatch(k -> CosmeticType.of(k) == t)) names.add(all.getString(s + ".name", s));
        if (names.isEmpty()) return "no server";
        return names.size() == 1 ? names.getFirst() : String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
    }

    // ------------------------------------------------------------------ keeping it up to date

    void refresh(Player p) {
        if (!p.isOnline() || !isEnabled()) return;
        hats.refresh(p);
        pets.refresh(p);
        refreshViewer(p);
    }

    /** What this player sees of the others may have changed. */
    void refreshViewer(Player p) {
        if (!p.isOnline()) return;
        hats.refreshFor(p);
        pets.refreshFor(p);
    }

    void refreshAll() { for (Player p : Bukkit.getOnlinePlayers()) refresh(p); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        wardrobe.reload(p);
        pack.send(p);
        joinEffects.joined(p);
        Bukkit.getScheduler().runTaskLater(this, () -> refresh(p), 10);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        pets.remove(p);
        hats.forget(p);
        trails.forget(p);
        pack.forget(p);
        wardrobe.forget(p);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent e) { Bukkit.getScheduler().runTask(this, () -> refresh(e.getPlayer())); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) { pets.remove(e.getEntity()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) { Bukkit.getScheduler().runTaskLater(this, () -> refresh(e.getPlayer()), 2); }

    /** From Floodgate, which gives Bedrock players ids that start with zeros. */
    static boolean bedrock(Player p) { return p.getUniqueId().getMostSignificantBits() == 0; }

    Catalog catalog() { return catalog; }
    Sync sync() { return sync; }
    Wardrobe wardrobe() { return wardrobe; }
    Pack pack() { return pack; }
    Hats hats() { return hats; }
    Pets pets() { return pets; }
    JoinEffects joinEffects() { return joinEffects; }
    Menus menus() { return menus; }
    Commands commands() { return commands; }
    Shop shop() { return shop; }
}
