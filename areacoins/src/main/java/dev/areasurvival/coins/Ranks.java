package dev.areasurvival.coins;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.types.InheritanceNode;
import org.bukkit.Bukkit;

import java.util.concurrent.CompletableFuture;

/** Kept apart, so the plugin also loads without LuckPerms. */
final class Ranks {
    private Ranks() {}

    /** Completes with null if it's done and saved, otherwise with what is missing. */
    static CompletableFuture<String> change(String player, String group, boolean add) {
        LuckPerms lp = Bukkit.getServicesManager().load(LuckPerms.class);
        if (lp == null) return CompletableFuture.completedFuture("LuckPerms isn't running");
        return lp.getGroupManager().loadGroup(group).thenCompose(g -> {
            if (g.isEmpty() && add) return CompletableFuture.completedFuture("there is no group " + group + " in LuckPerms");
            return lp.getUserManager().lookupUniqueId(player).thenCompose(id -> {
                if (id == null) return CompletableFuture.completedFuture(player + " has never joined");
                InheritanceNode node = InheritanceNode.builder(group).build();
                return lp.getUserManager().modifyUser(id, u -> { if (add) u.data().add(node); else u.data().remove(node); }).thenApply(x -> {
                    User u = lp.getUserManager().getUser(id);
                    if (u != null) lp.getMessagingService().ifPresent(m -> m.pushUserUpdate(u));
                    return null;
                });
            });
        });
    }
}
