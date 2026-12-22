package dev.areasurvival.cosmetics;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.group.GroupDataRecalculateEvent;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import net.luckperms.api.model.PermissionHolder;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.MetaNode;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Stores choices as LuckPerms meta, so they follow the player across every server that shares the
 * LuckPerms database. Admin changes sit on a group of their own that nobody is in.
 */
final class LuckPermsSync implements Sync {
    private static final String PREFIX = "areacosmetics.";
    private static final String GROUP = "areacosmetics";

    private final AreaCosmetics plugin;
    private final LuckPerms lp;
    private final List<EventSubscription<?>> events;

    LuckPermsSync(AreaCosmetics plugin) {
        this.plugin = plugin;
        this.lp = Bukkit.getServicesManager().load(LuckPerms.class);
        if (lp == null) throw new IllegalStateException("LuckPerms has no API");
        events = List.of(
                lp.getEventBus().subscribe(plugin, UserDataRecalculateEvent.class, e -> main(() -> {
                    Player p = Bukkit.getPlayer(e.getUser().getUniqueId());
                    if (p != null) plugin.wardrobe().reload(p);
                })),
                lp.getEventBus().subscribe(plugin, GroupDataRecalculateEvent.class, e -> {
                    if (e.getGroup().getName().equals(GROUP)) main(() -> plugin.catalog().setOverrides(loadOverrides()));
                }));
    }

    private void main(Runnable r) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, r);
    }

    private static Map<String, String> read(PermissionHolder h) {
        Map<String, String> out = new HashMap<>();
        if (h != null) for (MetaNode n : h.getNodes(NodeType.META))
            if (n.getMetaKey().startsWith(PREFIX)) out.put(n.getMetaKey().substring(PREFIX.length()), n.getMetaValue());
        return out;
    }

    private static void write(PermissionHolder h, String key, String value) {
        h.data().clear(NodeType.META.predicate(n -> n.getMetaKey().equals(PREFIX + key)));
        if (value != null) h.data().add(MetaNode.builder(PREFIX + key, value).build());
    }

    @Override public Map<String, String> load(Player p) { return read(lp.getUserManager().getUser(p.getUniqueId())); }

    @Override public void save(Player p, String key, String value) {
        User u = lp.getUserManager().getUser(p.getUniqueId());
        if (u == null) return;
        write(u, key, value);
        lp.getUserManager().saveUser(u).thenRun(() -> lp.getMessagingService().ifPresent(m -> m.pushUserUpdate(u)))
                .exceptionally(e -> { plugin.getLogger().warning("Could not save " + p.getName() + "'s cosmetics: " + e); return null; });
    }

    @Override public boolean grants() { return true; }

    @Override public CompletableFuture<Void> grant(Player p, String permission) {
        return lp.getUserManager().modifyUser(p.getUniqueId(), u -> u.data().add(Node.builder(permission).build()))
                .thenRun(() -> { User u = lp.getUserManager().getUser(p.getUniqueId()); if (u != null) lp.getMessagingService().ifPresent(m -> m.pushUserUpdate(u)); });
    }

    @Override public Map<String, String> loadOverrides() { return read(lp.getGroupManager().getGroup(GROUP)); }

    @Override public void saveOverride(String key, String value) {
        lp.getGroupManager().modifyGroup(GROUP, (Group g) -> write(g, key, value))
                .thenRun(() -> lp.getMessagingService().ifPresent(m -> m.pushUpdate()))
                .exceptionally(e -> { plugin.getLogger().warning("Could not save the change: " + e); return null; });
    }

    @Override public String describe() { return "LuckPerms (" + lp.getMessagingService().map(m -> "live updates via " + m.getName()).orElse("no messaging service") + ")"; }

    @Override public void close() { events.forEach(EventSubscription::close); }
}
