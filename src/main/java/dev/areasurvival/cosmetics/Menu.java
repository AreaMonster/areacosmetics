package dev.areasurvival.cosmetics;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** A chest window whose items do something when clicked. Nothing can be taken out or put in. */
final class Menu implements InventoryHolder {
    private final Inventory inv;
    private final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();

    Menu(int rows, String title) {
        inv = Bukkit.createInventory(this, rows * 9, Text.mm(title));
        ItemStack edge = item(ItemStack.of(Material.GREEN_STAINED_GLASS_PANE), " ", List.of(), false);
        for (int i = 0; i < 9; i++) { inv.setItem(i, edge); inv.setItem(rows * 9 - 9 + i, edge); }
    }

    void set(int slot, ItemStack it, Consumer<ClickType> action) {
        inv.setItem(slot, it);
        if (action != null) actions.put(slot, action); else actions.remove(slot);
    }

    void open(Player p) { p.openInventory(inv); }

    @Override public Inventory getInventory() { return inv; }

    static ItemStack item(ItemStack it, String name, List<String> lore, boolean glow) {
        it.editMeta(m -> {
            m.itemName(Text.item(name));
            m.customName(Text.item(name));
            m.lore(lore.stream().map(Text::item).toList());
            m.addItemFlags(ItemFlag.values());
            m.setEnchantmentGlintOverride(glow ? true : null);
        });
        return it;
    }

    static final class Clicks implements Listener {
        @EventHandler(priority = EventPriority.LOW)
        public void onClick(InventoryClickEvent e) {
            if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu m)) return;
            e.setCancelled(true);
            if (e.getClickedInventory() != m.inv || !(e.getWhoClicked() instanceof Player p)) return;
            Consumer<ClickType> a = m.actions.get(e.getSlot());
            if (a == null || e.getClick() == ClickType.DOUBLE_CLICK) return;
            p.playSound(p, Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, .35f, 1.2f);
            a.accept(e.getClick());
        }

        @EventHandler(priority = EventPriority.LOW)
        public void onDrag(InventoryDragEvent e) {
            if (e.getView().getTopInventory().getHolder(false) instanceof Menu) e.setCancelled(true);
        }
    }
}
