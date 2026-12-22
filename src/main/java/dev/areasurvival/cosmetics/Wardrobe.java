package dev.areasurvival.cosmetics;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What every online player has picked, and whether it may be shown right now. */
public final class Wardrobe {
    private static final String HIDE_OTHERS = "hide-others";

    private final AreaCosmetics plugin;
    private final Map<UUID, Map<String, String>> picks = new HashMap<>();

    Wardrobe(AreaCosmetics plugin) { this.plugin = plugin; }

    void reload(Player p) {
        Map<String, String> now = new HashMap<>(plugin.sync().load(p));
        if (!now.equals(picks.put(p.getUniqueId(), now))) plugin.refresh(p);
    }

    void forget(Player p) { picks.remove(p.getUniqueId()); }

    private Map<String, String> of(Player p) { return picks.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>(plugin.sync().load(p))); }

    /** The stored choice, even if it isn't usable here. For hats this can be "block:stone". */
    public String pick(Player p, CosmeticType t) { return of(p).get(t.id()); }

    public void pick(Player p, CosmeticType t, String id) { set(p, t.id(), id); }

    private void set(Player p, String key, String value) {
        if (value == null) of(p).remove(key); else of(p).put(key, value);
        plugin.sync().save(p, key, value);
        plugin.refresh(p);
    }

    public boolean hidesOthers(Player p) { return "true".equals(of(p).get(HIDE_OTHERS)); }

    public void hideOthers(Player p, boolean on) { set(p, HIDE_OTHERS, on ? "true" : null); }

    /** The choice, if the player still owns it and it works on this server and right now. */
    public Cosmetic active(Player p, CosmeticType t) {
        if (!plugin.allowed(t) || !visible(p)) return null;
        Cosmetic c = plugin.catalog().get(t, pick(p, t));
        return c != null && plugin.catalog().owns(p, c) ? c : null;
    }

    public boolean visible(Player p) {
        return p.isValid() && p.getGameMode() != GameMode.SPECTATOR && !p.isInvisible() && !vanished(p)
                && !plugin.getConfig().getStringList("disabled-worlds").contains(p.getWorld().getName());
    }

    static boolean vanished(Player p) {
        for (MetadataValue v : p.getMetadata("vanished")) if (v.asBoolean()) return true;
        return false;
    }

    /** May this viewer see the owner's cosmetics? */
    public boolean shows(Player viewer, Player owner) {
        return viewer.equals(owner) || viewer.canSee(owner) && !hidesOthers(viewer);
    }

    public List<Player> viewers(Player owner, double range) {
        List<Player> out = new ArrayList<>();
        Collection<Player> near = owner.getWorld().getPlayers();
        double r = range * range;
        for (Player v : near) if (v.getLocation().distanceSquared(owner.getLocation()) <= r && shows(v, owner)) out.add(v);
        return out;
    }
}
