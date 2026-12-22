package dev.areasurvival.cosmetics;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashSet;
import java.util.Locale;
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
            Material m = Material.matchMaterial(pick.substring(BLOCK.length()));
            return m != null && wearable(m) && plugin.catalog().ownsBlockHat(owner) ? marked(ItemStack.of(m)) : null;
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

    boolean wearable(Material m) {
        return m.isBlock() && m.isItem() && !m.isAir()
                && plugin.getConfig().getStringList("hats.blocked-blocks").stream().noneMatch(b -> b.equalsIgnoreCase(m.name()));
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

    static String blockId(Material m) { return BLOCK + m.getKey().getKey().toLowerCase(Locale.ROOT); }
}
