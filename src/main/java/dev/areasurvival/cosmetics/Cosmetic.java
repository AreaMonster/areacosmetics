package dev.areasurvival.cosmetics;

import org.bukkit.Color;
import org.bukkit.Material;

/**
 * One thing a player can pick.
 *
 * @param rank  lowest rank that has it, unless changed in the admin menu
 * @param icon  menu item, and what people without the resource pack see on someone's head
 * @param color dye for leather helmets, null if not needed
 * @param data  beam: glass colour, message: the text, pet: vanilla animal for people without the pack
 */
public record Cosmetic(CosmeticType type, String id, String name, String rank, Material icon, Color color, String data) {

    public String key() { return type.id() + "." + id; }

    public String permission() { return "areacosmetics." + key(); }

    /** Has a 3D model in the resource pack. */
    public boolean modelled() { return type == CosmeticType.HAT || type == CosmeticType.PET; }
}
