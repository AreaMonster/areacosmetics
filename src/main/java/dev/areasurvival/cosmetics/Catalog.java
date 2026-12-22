package dev.areasurvival.cosmetics;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.areasurvival.cosmetics.CosmeticType.*;

/** Everything that exists, which rank has it, and who is allowed to use it. */
public final class Catalog {

    private final AreaCosmetics plugin;
    private final Map<String, Cosmetic> all = new LinkedHashMap<>();
    private List<String> ranks = List.of();
    /** Admin changes: "hat.crown" to a rank, or "off". Shared by all servers through LuckPerms. */
    private volatile Map<String, String> overrides = Map.of();

    Catalog(AreaCosmetics plugin) { this.plugin = plugin; }

    void reload() {
        all.clear();
        ConfigurationSection r = plugin.getConfig().getConfigurationSection("ranks");
        ranks = r == null ? List.of() : List.copyOf(r.getKeys(false));

        hat("party", "Party hat", "premium", Material.LEATHER_HELMET, 0xF25FA0);
        hat("miner", "Miner's helmet", "premium", Material.LEATHER_HELMET, 0xF2B632);
        hat("blossom", "Blossom crown", "elite", Material.CHERRY_LEAVES, -1);
        hat("headphones", "Headphones", "elite", Material.LEATHER_HELMET, 0x2B2833);
        hat("wizard", "Wizard hat", "elite", Material.LEATHER_HELMET, 0x5B3FA8);
        hat("foxears", "Fox ears", "elite", Material.LEATHER_HELMET, 0xE58A35);
        hat("crown", "Crown", "ultra", Material.GOLDEN_HELMET, -1);
        hat("halo", "Halo", "ultra", Material.GOLDEN_HELMET, -1);
        hat("visor", "Laser visor", "ultra", Material.DIAMOND_HELMET, -1);
        hat("beacon", "Mini beacon", "ultra", Material.BEACON, -1);

        add(TRAIL, "sparkle", "Gold sparkles", "premium", Material.GLOWSTONE_DUST, "");
        add(TRAIL, "petals", "Cherry petals", "elite", Material.PINK_PETALS, "");
        add(TRAIL, "flame", "Flames", "elite", Material.BLAZE_POWDER, "");
        add(TRAIL, "stars", "Stars", "ultra", Material.NETHER_STAR, "");
        add(TRAIL, "galaxy", "Galaxy", "ultra", Material.ENDER_EYE, "");
        add(TRAIL, "rainbow", "Rainbow", "ultra", Material.PRISMARINE_CRYSTALS, "");
        add(TRAIL, "notes", "Music notes", "ultra", Material.NOTE_BLOCK, "");
        add(TRAIL, "snow", "Snowfall", "ultra", Material.SNOWBALL, "");
        add(TRAIL, "hearts", "Hearts", "ultra", Material.POPPY, "");
        add(TRAIL, "soul", "Soul fire", "ultra", Material.SOUL_LANTERN, "");

        add(PET, "fox", "Fox", "elite", Material.SWEET_BERRIES, "FOX");
        add(PET, "penguin", "Penguin", "elite", Material.COD, "CHICKEN");
        add(PET, "corgi", "Corgi", "elite", Material.BONE, "WOLF");
        add(PET, "dragon", "Baby dragon", "ultra", Material.DRAGON_BREATH, "PARROT");
        add(PET, "robot", "Little robot", "ultra", Material.REDSTONE, "ALLAY");
        add(PET, "wisp", "Blossom wisp", "ultra", Material.CHERRY_SAPLING, "ALLAY");

        add(BEAM, "cyan", "Cyan beam", "ultra", Material.CYAN_STAINED_GLASS, "LIGHT_BLUE");
        add(BEAM, "lime", "Lime beam", "ultra", Material.LIME_STAINED_GLASS, "LIME");
        add(BEAM, "yellow", "Yellow beam", "ultra", Material.YELLOW_STAINED_GLASS, "YELLOW");
        add(BEAM, "gold", "Gold beam", "ultra", Material.ORANGE_STAINED_GLASS, "ORANGE");
        add(BEAM, "red", "Red beam", "ultra", Material.RED_STAINED_GLASS, "RED");
        add(BEAM, "purple", "Purple beam", "ultra", Material.PURPLE_STAINED_GLASS, "PURPLE");

        ConfigurationSection m = plugin.getConfig().getConfigurationSection("join-messages");
        if (m != null) for (String id : m.getKeys(false)) {
            String key = id.toLowerCase(java.util.Locale.ROOT);
            add(MESSAGE, key, key.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + key.substring(1),
                    m.getString(id + ".rank", ranks.isEmpty() ? "" : ranks.getFirst()), Material.PAPER, m.getString(id + ".text", ""));
        }
    }

    private void hat(String id, String name, String rank, Material icon, int color) {
        all.put("hat." + id, new Cosmetic(HAT, id, name, rank, icon, color < 0 ? null : Color.fromRGB(color), ""));
    }

    private void add(CosmeticType t, String id, String name, String rank, Material icon, String data) {
        all.put(t.id() + "." + id, new Cosmetic(t, id, name, rank, icon, null, data));
    }

    // ------------------------------------------------------------------ admin changes

    void setOverrides(Map<String, String> o) { overrides = Map.copyOf(o); }

    public boolean enabled(Cosmetic c) { return !"off".equals(overrides.get(c.key())); }

    public String rank(Cosmetic c) {
        String o = overrides.get(c.key());
        return o == null || o.equals("off") || !ranks.contains(o) ? c.rank() : o;
    }

    void toggle(Cosmetic c) { change(c, enabled(c) ? "off" : null); }

    void nextRank(Cosmetic c) {
        if (ranks.isEmpty()) return;
        String next = ranks.get((ranks.indexOf(rank(c)) + 1) % ranks.size());
        change(c, next.equals(c.rank()) ? null : next);
    }

    private void change(Cosmetic c, String value) {
        Map<String, String> o = new HashMap<>(overrides);
        if (value == null) o.remove(c.key()); else o.put(c.key(), value);
        overrides = Map.copyOf(o);
        plugin.sync().saveOverride(c.key(), value);
    }

    // ------------------------------------------------------------------ lookups

    public Cosmetic get(CosmeticType t, String id) { return id == null ? null : all.get(t.id() + "." + id); }

    public Collection<Cosmetic> all() { return all.values(); }

    public List<Cosmetic> of(CosmeticType t) {
        List<Cosmetic> out = new ArrayList<>();
        for (Cosmetic c : all.values()) if (c.type() == t) out.add(c);
        return out;
    }

    public List<String> ranks() { return ranks; }

    public String rankName(String rank) { return plugin.getConfig().getString("ranks." + rank, rank); }

    /** Bought on its own, or included in the player's rank. LuckPerms gives everyone in a group "group.name". */
    public boolean owns(Player p, Cosmetic c) {
        if (!enabled(c)) return false;
        return p.hasPermission(c.permission()) || hasRank(p, rank(c));
    }

    public boolean hasRank(Player p, String rank) {
        int need = ranks.indexOf(rank);
        if (need < 0) return p.hasPermission("areacosmetics.rank." + rank);
        for (int i = need; i < ranks.size(); i++)
            if (p.hasPermission("group." + ranks.get(i)) || p.hasPermission("areacosmetics.rank." + ranks.get(i))) return true;
        return false;
    }

    /** /hat with any block belongs to the lowest rank. */
    public boolean ownsBlockHat(Player p) {
        return p.hasPermission("areacosmetics.hat.block") || !ranks.isEmpty() && hasRank(p, ranks.getFirst());
    }
}
