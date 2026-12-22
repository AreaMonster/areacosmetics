package dev.areasurvival.cosmetics;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

import static dev.areasurvival.cosmetics.CosmeticType.*;

final class Menus {
    private static final int[] GRID = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};

    /** What fits into the block menu next to the way back. */
    static final int BLOCKS = 53;

    private final AreaCosmetics plugin;

    Menus(AreaCosmetics plugin) { this.plugin = plugin; }

    // ------------------------------------------------------------------ players

    void main(Player p) {
        Menu m = new Menu(4, "<dark_green>Cosmetics");
        int[] slots = {11, 12, 13, 14, 15};
        CosmeticType[] types = values();
        for (int i = 0; i < types.length; i++) {
            CosmeticType t = types[i];
            Cosmetic c = plugin.catalog().get(t, plugin.wardrobe().pick(p, t));
            List<String> lore = new ArrayList<>();
            lore.add("<gray>Selected: <white>" + selected(p, t));
            if (!plugin.allowed(t)) lore.add("<#ff9a90>Not shown on this server.");
            lore.add("<dark_gray>Works in " + plugin.worksIn(t));
            lore.add("");
            lore.add("<#8fd6a6>Click to choose");
            ItemStack icon = c != null && c.modelled() ? icon(p, c) : t == HAT ? hatIcon(p) : ItemStack.of(c != null ? c.icon() : t.icon);
            m.set(slots[i], Menu.item(icon, "<white>" + t.title, lore, false), k -> category(p, t));
        }
        boolean hides = plugin.wardrobe().hidesOthers(p);
        m.set(21, Menu.item(ItemStack.of(hides ? Material.GRAY_DYE : Material.LIME_DYE), hides ? "<white>Others' cosmetics: hidden" : "<white>Others' cosmetics: shown",
                List.of("<gray>Hats, trails, pets and beams", "<gray>of other players.", "", "<#8fd6a6>Click to change"), false), k -> { plugin.wardrobe().hideOthers(p, !hides); main(p); });
        if (plugin.shop().open()) m.set(22, Menu.item(ItemStack.of(Material.SUNFLOWER), "<#ffc23d>" + Shop.amount(plugin.shop().coins(p)),
                List.of("<gray>Buy single items with coins.", "<gray>You get some for voting.", "", "<#8fd6a6>Click to vote"), false), k -> { p.closeInventory(); p.performCommand("areacoins:vote"); });
        m.set(23, Menu.item(ItemStack.of(Material.BARRIER), "<white>Take everything off", List.of("<#8fd6a6>Click to clear your choices"), false), k -> {
            for (CosmeticType t : types) if (plugin.wardrobe().pick(p, t) != null) plugin.wardrobe().pick(p, t, null);
            main(p);
        });
        if (p.hasPermission("areacosmetics.admin"))
            m.set(35, Menu.item(ItemStack.of(Material.COMPARATOR), "<#ffc23d>Manage", List.of("<gray>Only admins see this."), false), k -> admin(p));
        m.open(p);
    }

    private ItemStack hatIcon(Player p) {
        ItemStack block = plugin.hats().block(plugin.wardrobe().pick(p, HAT));
        return block != null ? block : ItemStack.of(HAT.icon);
    }

    private String selected(Player p, CosmeticType t) {
        String pick = plugin.wardrobe().pick(p, t);
        if (pick == null) return "nothing";
        if (pick.startsWith(Hats.BLOCK)) return plugin.hats().blockName(pick);
        Cosmetic c = plugin.catalog().get(t, pick);
        return c == null ? "nothing" : c.name();
    }

    private ItemStack icon(Player p, Cosmetic c) {
        boolean pack = plugin.pack().has(p);
        if (c.type() == HAT) return Hats.item(c, pack);
        ItemStack it = ItemStack.of(c.icon());
        if (c.type() == PET && pack) it.setData(DataComponentTypes.ITEM_MODEL, Key.key("areacosmetics", "pet/" + c.id()));
        return it;
    }

    void category(Player p, CosmeticType t) {
        List<Cosmetic> list = plugin.catalog().of(t).stream().filter(plugin.catalog()::enabled).toList();
        int count = list.size() + (t == HAT ? 1 : 0), rows = Math.min(6, 2 + (count + 6) / 7);
        Menu m = new Menu(rows, "<dark_green>" + t.title);
        String pick = plugin.wardrobe().pick(p, t);
        int i = 0;
        for (Cosmetic c : list) {
            if (i >= GRID.length) break;
            boolean owns = plugin.catalog().owns(p, c), on = owns && c.id().equals(pick);
            List<String> lore = new ArrayList<>();
            if (t == MESSAGE) lore.add(c.data().replace("<player>", p.getName()));
            lore.add("<gray>Included in " + plugin.catalog().rankName(plugin.catalog().rank(c)));
            long price = owns ? 0 : plugin.shop().price(c);
            if (price > 0) lore.add("<gray>or <#ffc23d>" + Shop.amount(price));
            lore.add("");
            lore.add(!owns ? locked(p, price) : on ? "<#ffc23d>Selected. Click to take it off" : "<#8fd6a6>Click to use");
            m.set(GRID[i++], Menu.item(icon(p, c), (owns ? "<white>" : "<gray>") + c.name(), lore, on), k -> {
                if (!owns) { if (price > 0 && plugin.shop().coins(p) >= price) confirm(p, c); else locked(p, c); return; }
                plugin.wardrobe().pick(p, t, on ? null : c.id());
                if (!on) preview(p, c);
                category(p, t);
            });
        }
        if (t == HAT && i < GRID.length && plugin.hats().blockCount() > 0) {
            long blockPrice = plugin.shop().blockHatPrice();
            boolean owns = plugin.catalog().ownsBlockHat(p), on = owns && plugin.hats().block(pick) != null;
            List<String> lore = new ArrayList<>();
            lore.add("<gray>" + plugin.hats().blockCount() + " to choose from");
            if (on) lore.add("<gray>Selected: <white>" + plugin.hats().blockName(pick));
            if (!plugin.catalog().ranks().isEmpty()) lore.add("<gray>Included in " + plugin.catalog().rankName(plugin.catalog().ranks().getFirst()));
            if (!owns && blockPrice > 0) lore.add("<gray>or <#ffc23d>" + Shop.amount(blockPrice));
            lore.add("");
            lore.add(owns ? "<#8fd6a6>Click to choose a block" : locked(p, blockPrice));
            m.set(GRID[i], Menu.item(on ? hatIcon(p) : ItemStack.of(Material.MAGENTA_STAINED_GLASS), (owns ? "<white>" : "<gray>") + "Block hats", lore, on), k -> {
                if (owns) blocks(p); else if (blockPrice > 0 && plugin.shop().coins(p) >= blockPrice) confirmBlockHat(p); else lockedBlockHat(p);
            });
        }
        m.set(rows * 9 - 5, Menu.item(ItemStack.of(Material.ARROW), "<white>Back", List.of(), false), k -> main(p));
        m.open(p);
    }

    /** Only the blocks from config.yml, laid out like the list there. */
    void blocks(Player p) {
        if (!plugin.catalog().ownsBlockHat(p)) { lockedBlockHat(p); return; }
        List<String> list = plugin.hats().blocks();
        String pick = plugin.wardrobe().pick(p, HAT);
        int rows = Math.min(6, (list.size() + 8) / 9 + (list.size() > 45 ? 0 : 1)), back = rows * 9 - 5;
        Menu m = new Menu(rows, "<dark_green>Block hats");
        for (int s = 0, n = 0; s < rows * 9 && n < list.size(); s++) {
            if (s == back) continue;
            String id = list.get(n++);
            if (id == null) { m.set(s, null, null); continue; }
            boolean on = id.equals(pick);
            m.set(s, Menu.item(plugin.hats().block(id), "<white>" + plugin.hats().blockName(id), List.of(on ? "<#ffc23d>Selected. Click to take it off" : "<#8fd6a6>Click to wear"), on), k -> {
                if (!plugin.catalog().ownsBlockHat(p)) { lockedBlockHat(p); return; }
                plugin.wardrobe().pick(p, HAT, on ? null : id);
                if (!on) {
                    p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.MASTER, .4f, 1.4f);
                    ItemStack real = p.getInventory().getHelmet();
                    if (!plugin.allowed(HAT)) Text.send(p, "Saved. It shows in " + plugin.worksIn(HAT) + ", not here.");
                    else if (real != null && !real.isEmpty() && !plugin.getConfig().getBoolean("hats.cover-real-helmets")) Text.send(p, "Saved. Take your helmet off to show it.");
                }
                blocks(p);
            });
        }
        m.set(back, Menu.item(ItemStack.of(Material.ARROW), "<white>Back", List.of(), false), k -> category(p, HAT));
        m.open(p);
    }

    private void lockedBlockHat(Player p) {
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.MASTER, .6f, .8f);
        long price = plugin.shop().blockHatPrice(), has = plugin.shop().coins(p);
        String rank = plugin.catalog().ranks().isEmpty() ? null : plugin.catalog().rankName(plugin.catalog().ranks().getFirst());
        Text.sendLink(p, "<white>Block hats</white>: " + (rank == null ? "you don't have them yet" : rank + "<gray> has them") + (price > 0 ? ", or they cost " + Shop.amount(price) + ". You have " + Shop.amount(has) : "") + ".",
                plugin.getConfig().getString("shop-url"), price > 0 && has >= price ? "/cosmetics buy hat.block" : null);
    }

    private void preview(Player p, Cosmetic c) {
        p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.MASTER, .4f, 1.4f);
        if (c.type() == MESSAGE) plugin.joinEffects().message(p, p, c);
        else if (!plugin.allowed(c.type())) Text.send(p, "Saved. It shows in " + plugin.worksIn(c.type()) + ", not here.");
        else if (c.type() == BEAM) Text.send(p, "Saved. You'll see it the next time you join the lobby.");
    }

    void locked(Player p, Cosmetic c) {
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.MASTER, .6f, .8f);
        long price = plugin.shop().price(c);
        Text.sendLink(p, "<white>" + c.name() + "</white>: " + plugin.catalog().rankName(plugin.catalog().rank(c)) + "<gray> has it" + (price > 0 ? ", or it costs " + Shop.amount(price) + ". You have " + Shop.amount(plugin.shop().coins(p)) : "") + ".",
                plugin.getConfig().getString("shop-url"), price > 0 && plugin.shop().coins(p) >= price ? "/cosmetics buy " + c.key() : null);
    }

    private String locked(Player p, long price) {
        long has = plugin.shop().coins(p);
        return price < 1 ? "<#ff9a90>You don't have this yet" : has >= price ? "<#8fd6a6>Click to buy" : "<#ff9a90>You need " + Shop.amount(price - has) + " more";
    }

    void confirm(Player p, Cosmetic c) {
        if (plugin.shop().price(c) > 0) confirm(p, icon(p, c), c.name(), plugin.shop().price(c), () -> plugin.shop().buy(p, c), () -> category(p, c.type()));
    }

    void confirmBlockHat(Player p) {
        if (plugin.shop().blockHatPrice() > 0) confirm(p, ItemStack.of(Material.MAGENTA_STAINED_GLASS), "Block hats", plugin.shop().blockHatPrice(), () -> plugin.shop().buyBlockHat(p), () -> category(p, HAT));
    }

    private void confirm(Player p, ItemStack icon, String name, long price, Runnable yes, Runnable no) {
        long has = plugin.shop().coins(p), opened = System.currentTimeMillis();
        Menu m = new Menu(3, "<dark_green>Buy with coins?");
        m.set(11, has >= price
                ? Menu.item(ItemStack.of(Material.LIME_CONCRETE), "<#8fd6a6>Buy for " + Shop.amount(price), List.of("<gray>You have " + Shop.amount(has) + ",", "<gray>so " + Shop.amount(has - price) + " will be left."), false)
                : Menu.item(ItemStack.of(Material.GRAY_CONCRETE), "<#ff9a90>You need " + Shop.amount(price - has) + " more", List.of("<gray>/vote gets you coins."), false), has >= price ? k -> {
            if (System.currentTimeMillis() - opened > 600) yes.run(); // so a double click in the list doesn't buy straight away
        } : null);
        m.set(13, Menu.item(icon, "<white>" + name, List.of("<gray>Yours for good, on every server."), false), null);
        m.set(15, Menu.item(ItemStack.of(Material.RED_CONCRETE), "<white>Back", List.of(), false), k -> no.run());
        m.open(p);
    }

    // ------------------------------------------------------------------ admins

    void admin(Player p) {
        Menu m = new Menu(4, "<dark_green>Manage cosmetics");
        int slot = 11;
        for (CosmeticType t : values()) {
            boolean on = plugin.allowed(t);
            m.set(slot++, Menu.item(ItemStack.of(on ? t.icon : Material.GRAY_DYE), "<white>" + t.title, List.of(
                    "<gray>" + plugin.serverName() + ": " + (on ? "<#8fd6a6>on" : "<#ff9a90>off"), "",
                    "<gray>Left click: change items and ranks", "<gray>Right click: turn " + (on ? "off" : "on") + " on this server"), false), k -> {
                if (k.isRightClick()) { plugin.allow(t, !on); admin(p); } else adminList(p, t);
            });
        }
        m.set(22, Menu.item(ItemStack.of(Material.PAINTING), "<white>Resource pack", List.of("<gray>" + plugin.pack().describe()), false), null);
        m.set(27, Menu.item(ItemStack.of(Material.ARROW), "<white>Back", List.of(), false), k -> main(p));
        m.open(p);
    }

    private void adminList(Player p, CosmeticType t) {
        List<Cosmetic> list = plugin.catalog().of(t);
        int rows = Math.min(6, 2 + (list.size() + 6) / 7);
        Menu m = new Menu(rows, "<dark_green>Manage " + t.title.toLowerCase(java.util.Locale.ROOT));
        int i = 0;
        for (Cosmetic c : list) {
            if (i >= GRID.length) break;
            boolean on = plugin.catalog().enabled(c);
            m.set(GRID[i++], Menu.item(on ? icon(p, c) : ItemStack.of(Material.GRAY_DYE), "<white>" + c.name(), List.of(
                    "<gray>Rank: " + plugin.catalog().rankName(plugin.catalog().rank(c)), on ? "<#8fd6a6>On" : "<#ff9a90>Off, nobody can use it",
                    "<dark_gray>" + c.permission(), "", "<gray>Left click: next rank", "<gray>Right click: turn " + (on ? "off" : "on"), "<dark_gray>Counts on every server"), false), k -> {
                if (k.isRightClick()) plugin.catalog().toggle(c); else plugin.catalog().nextRank(c);
                plugin.refreshAll();
                adminList(p, t);
            });
        }
        m.set(rows * 9 - 5, Menu.item(ItemStack.of(Material.ARROW), "<white>Back", List.of(), false), k -> admin(p));
        m.open(p);
    }
}
