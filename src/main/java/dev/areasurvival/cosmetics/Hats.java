package dev.areasurvival.cosmetics;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Hats only exist on other people's screens: the server tells them the player wears one, nothing is
 * ever put into an inventory. So they can't be dropped, traded, duplicated or give any protection.
 */
final class Hats implements Listener {
    static final String BLOCK = "block:";

    private final AreaCosmetics plugin;
    private final NamespacedKey mark;
    /** Players whose hat others are currently shown. */
    private final Set<UUID> wearing = new HashSet<>();
    private final Map<String, ItemStack> blocks = new HashMap<>();
    private final List<String> slots = new ArrayList<>();

    Hats(AreaCosmetics plugin) {
        this.plugin = plugin;
        this.mark = new NamespacedKey(plugin, "display_only");
    }

    /** What this viewer should see on the owner's head, null for the real helmet. */
    private ItemStack hat(Player owner, boolean withPack) {
        if (!plugin.allowed(CosmeticType.HAT) || !plugin.wardrobe().visible(owner)) return null;
        ItemStack real = owner.getInventory().getHelmet();
        if (real != null && !real.isEmpty() && !plugin.getConfig().getBoolean("hats.cover-real-helmets")) return null;
        String pick = plugin.wardrobe().pick(owner, CosmeticType.HAT);
        if (pick == null) return null;
        if (pick.startsWith(BLOCK)) {
            ItemStack block = block(pick);
            return block != null && plugin.catalog().ownsBlockHat(owner) ? marked(block) : null;
        }
        Cosmetic c = plugin.wardrobe().active(owner, CosmeticType.HAT);
        return c == null ? null : marked(item(c, withPack));
    }

    /** The hat as an item: the 3D model, or a normal helmet or block for people without the pack. */
    static ItemStack item(Cosmetic c, boolean withPack) {
        ItemStack it = ItemStack.of(c.icon());
        if (c.color() != null) it.editMeta(LeatherArmorMeta.class, m -> m.setColor(c.color()));
        if (withPack) {
            it.setData(DataComponentTypes.ITEM_MODEL, Key.key("areacosmetics", "hat/" + c.id()));
            it.unsetData(DataComponentTypes.EQUIPPABLE); // otherwise the game draws the vanilla helmet
        }
        return it;
    }

    private ItemStack marked(ItemStack it) {
        it.editPersistentDataContainer(d -> d.set(mark, PersistentDataType.BYTE, (byte) 1));
        return it;
    }

    /** The blocks from config.yml in their order, null for a gap. */
    void reload() {
        blocks.clear();
        slots.clear();
        for (String name : plugin.getConfig().getStringList("hats.blocks")) {
            if (name.equalsIgnoreCase("EMPTY")) { slots.add(null); continue; }
            boolean ominous = name.equalsIgnoreCase("OMINOUS_BANNER");
            Material m = ominous ? Material.WHITE_BANNER : Material.matchMaterial(name);
            if (m == null || !m.isItem() || m.isAir()) { plugin.getLogger().warning("config.yml: there is no item \"" + name + "\" for hats.blocks"); continue; }
            String id = BLOCK + (ominous ? "ominous_banner" : m.getKey().getKey());
            if (blocks.putIfAbsent(id, ominous ? ominousBanner() : ItemStack.of(m)) == null) slots.add(id);
        }
        if (slots.size() > Menus.BLOCKS) plugin.getLogger().warning("config.yml: only the first " + Menus.BLOCKS + " of hats.blocks fit into the menu");
    }

    List<String> blocks() { return slots; }

    int blockCount() { return blocks.size(); }

    /** The item for "block:ice", or null if it isn't on the list. */
    ItemStack block(String id) {
        ItemStack it = id == null ? null : blocks.get(id);
        return it == null ? null : it.clone();
    }

    /** Its name in the language of whoever reads it. */
    String blockName(String id) {
        ItemStack it = blocks.get(id);
        return it == null ? "nothing" : "<lang:" + (id.equals(BLOCK + "ominous_banner") ? "block.minecraft.ominous_banner" : it.getType().translationKey()) + ">";
    }

    private static ItemStack ominousBanner() {
        ItemStack it = ItemStack.of(Material.WHITE_BANNER);
        it.editMeta(BannerMeta.class, m -> {
            m.itemName(Component.translatable("block.minecraft.ominous_banner"));
            m.setPatterns(List.of(new Pattern(DyeColor.CYAN, PatternType.RHOMBUS), new Pattern(DyeColor.LIGHT_GRAY, PatternType.STRIPE_BOTTOM),
                    new Pattern(DyeColor.GRAY, PatternType.STRIPE_CENTER), new Pattern(DyeColor.LIGHT_GRAY, PatternType.BORDER),
                    new Pattern(DyeColor.BLACK, PatternType.STRIPE_MIDDLE), new Pattern(DyeColor.LIGHT_GRAY, PatternType.HALF_HORIZONTAL),
                    new Pattern(DyeColor.LIGHT_GRAY, PatternType.CIRCLE), new Pattern(DyeColor.BLACK, PatternType.BORDER)));
        });
        return it;
    }

    void refresh(Player owner) {
        if (!owner.isOnline()) return;
        ItemStack model = hat(owner, true), plain = hat(owner, false);
        if (model != null) wearing.add(owner.getUniqueId());
        else if (!wearing.remove(owner.getUniqueId())) return; // no hat now, none before
        for (Player v : owner.getTrackedBy()) show(v, owner, model, plain);
        if (plugin.getConfig().getBoolean("hats.show-to-self", true)) show(owner, owner, model, plain);
    }

    void refreshFor(Player viewer) {
        for (Player owner : viewer.getWorld().getPlayers())
            if (wearing.contains(owner.getUniqueId()) && (owner.equals(viewer) || owner.getTrackedBy().contains(viewer)))
                show(viewer, owner, hat(owner, true), hat(owner, false));
    }

    private void show(Player viewer, Player owner, ItemStack model, ItemStack plain) {
        ItemStack it = !plugin.wardrobe().shows(viewer, owner) ? null : plugin.pack().has(viewer) ? model : plain;
        if (it == null) it = owner.getInventory().getHelmet();
        viewer.sendEquipmentChange(owner, EquipmentSlot.HEAD, it == null ? ItemStack.empty() : it);
    }

    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) if (wearing.contains(p.getUniqueId()) || plugin.wardrobe().pick(p, CosmeticType.HAT) != null) refresh(p);
    }

    void forget(Player p) { wearing.remove(p.getUniqueId()); }

    void removeAll() {
        for (UUID id : wearing) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            for (Player v : p.getTrackedBy()) show(v, p, null, null);
            show(p, p, null, null);
        }
        wearing.clear();
    }

    private void soon(Player p) { Bukkit.getScheduler().runTask(plugin, () -> refresh(p)); }

    /** Someone comes into view: the game sends the real helmet first, so follow up right after. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrack(PlayerTrackEntityEvent e) {
        if (!(e.getEntity() instanceof Player owner) || !wearing.contains(owner.getUniqueId())) return;
        Player viewer = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (viewer.isOnline() && owner.isOnline()) show(viewer, owner, hat(owner, true), hat(owner, false));
        });
    }

    @EventHandler
    public void onArmor(PlayerArmorChangeEvent e) {
        if (e.getSlot() == EquipmentSlot.HEAD && plugin.wardrobe().pick(e.getPlayer(), CosmeticType.HAT) != null) soon(e.getPlayer());
    }

    /** In creative the client decides what is in a slot, so it could turn the picture of a hat into a real item. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onCreative(InventoryCreativeEvent e) {
        if (!isMarked(e.getCursor())) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        Bukkit.getScheduler().runTask(plugin, () -> { p.updateInventory(); refresh(p); });
    }

    boolean isMarked(ItemStack it) {
        return it != null && !it.isEmpty() && it.getPersistentDataContainer().has(mark, PersistentDataType.BYTE);
    }
}
