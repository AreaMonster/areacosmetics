package dev.areasurvival.cosmetics;

import org.bukkit.Material;

public enum CosmeticType {
    HAT("hats", "Hats", Material.LEATHER_HELMET),
    TRAIL("trails", "Trails", Material.BLAZE_POWDER),
    PET("pets", "Pets", Material.BONE),
    BEAM("beam", "Join beam", Material.BEACON),
    MESSAGE("messages", "Join message", Material.WRITABLE_BOOK);

    /** Name in the config and in commands. */
    public final String key;
    public final String title;
    public final Material icon;

    CosmeticType(String key, String title, Material icon) {
        this.key = key;
        this.title = title;
        this.icon = icon;
    }

    /** Name under which a player's choice is stored, also used in permissions. */
    public String id() { return name().toLowerCase(java.util.Locale.ROOT); }

    public static CosmeticType of(String s) {
        for (CosmeticType t : values()) if (t.key.equalsIgnoreCase(s) || t.id().equalsIgnoreCase(s)) return t;
        return null;
    }
}
