package dev.areasurvival.cosmetics;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

final class Commands implements TabExecutor {
    private final AreaCosmetics plugin;

    Commands(AreaCosmetics plugin) { this.plugin = plugin; }

    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("cosmetics") && a.length > 0 && a[0].equalsIgnoreCase("admin")) { admin(s, a); return true; }
        if (!(s instanceof Player p)) { Text.send(s, "Only players can do that. From the console: /cosmetics admin help"); return true; }
        if (!p.hasPermission("areacosmetics.use")) { Text.send(p, "<#ff9a90>You can't use cosmetics."); return true; }
        switch (cmd.getName()) {
            case "hat" -> {
                if (a.length > 0) choose(p, CosmeticType.HAT, a[0]);
                else if (p.getInventory().getItemInMainHand().isEmpty() && plugin.wardrobe().pick(p, CosmeticType.HAT) != null) choose(p, CosmeticType.HAT, "off");
                else if (p.getInventory().getItemInMainHand().isEmpty()) plugin.menus().category(p, CosmeticType.HAT);
                else blockHat(p);
            }
            case "trail" -> { if (a.length > 0) choose(p, CosmeticType.TRAIL, a[0]); else plugin.menus().category(p, CosmeticType.TRAIL); }
            case "pet" -> { if (a.length > 0) choose(p, CosmeticType.PET, a[0]); else plugin.menus().category(p, CosmeticType.PET); }
            default -> {
                if (a.length == 0) { plugin.menus().main(p); break; }
                if (a[0].equalsIgnoreCase("buy") && a.length > 1) {
                    if (a[1].equalsIgnoreCase("hat.block")) { if (!plugin.catalog().ownsBlockHat(p)) plugin.menus().confirmBlockHat(p); break; }
                    Cosmetic c = plugin.catalog().all().stream().filter(x -> x.key().equalsIgnoreCase(a[1])).findFirst().orElse(null);
                    if (c != null && plugin.catalog().enabled(c) && !plugin.catalog().owns(p, c)) plugin.menus().confirm(p, c);
                    break;
                }
                CosmeticType t = CosmeticType.of(a[0]);
                if (t == null) { Text.send(p, "Type <white>/cosmetics</white> to open the menu."); break; }
                if (a.length > 1) choose(p, t, a[1]); else plugin.menus().category(p, t);
            }
        }
        return true;
    }

    void blockHat(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!plugin.catalog().ownsBlockHat(p)) {
            long price = plugin.shop().blockHatPrice();
            Text.sendLink(p, "<white>/hat</white> with any block comes with " + plugin.catalog().rankName(plugin.catalog().ranks().getFirst()) + (price > 0 ? "<gray> or costs " + Shop.amount(price) : "<gray>") + ".",
                    plugin.getConfig().getString("shop-url"), price > 0 ? "/cosmetics buy hat.block" : null);
            return;
        }
        if (hand.isEmpty()) { Text.send(p, "Hold a block first, then type <white>/hat</white>."); return; }
        if (!plugin.hats().wearable(hand.getType())) { Text.send(p, "You can't wear that. Try a block."); return; }
        plugin.wardrobe().pick(p, CosmeticType.HAT, Hats.blockId(hand.getType()));
        ItemStack real = p.getInventory().getHelmet();
        boolean covered = real != null && !real.isEmpty() && !plugin.getConfig().getBoolean("hats.cover-real-helmets");
        Text.send(p, !plugin.allowed(CosmeticType.HAT) ? "Saved. Hats show in " + plugin.worksIn(CosmeticType.HAT) + ", not here."
                : covered ? "Saved. Take your helmet off to show it." : "Nice hat! You keep the block. <white>/hat</white> with an empty hand takes it off.");
    }

    private void choose(Player p, CosmeticType t, String id) {
        if (id.equalsIgnoreCase("off") || id.equalsIgnoreCase("none")) {
            plugin.wardrobe().pick(p, t, null);
            Text.send(p, t.title + " off.");
            return;
        }
        Cosmetic c = plugin.catalog().get(t, id.toLowerCase(Locale.ROOT));
        if (c == null || !plugin.catalog().enabled(c)) { Text.send(p, "There's no <white>" + clean(id) + "</white>. Look in <white>/cosmetics</white>."); return; }
        if (!plugin.catalog().owns(p, c)) { plugin.menus().locked(p, c); return; }
        plugin.wardrobe().pick(p, t, c.id());
        Text.send(p, "<white>" + c.name() + "</white> on." + (plugin.allowed(t) ? "" : " It shows in " + plugin.worksIn(t) + ", not here."));
    }

    private static String clean(String s) { return s.replaceAll("[^A-Za-z0-9_.-]", ""); }

    // ------------------------------------------------------------------ admins

    private void admin(CommandSender s, String[] a) {
        if (!s.hasPermission("areacosmetics.admin")) { Text.send(s, "<#ff9a90>You can't do that."); return; }
        if (a.length == 1) {
            if (s instanceof Player p) plugin.menus().admin(p); else help(s);
            return;
        }
        switch (a[1].toLowerCase(Locale.ROOT)) {
            case "reload" -> { plugin.reload(); Text.send(s, "Reloaded. This server is <white>" + plugin.serverName() + "</white>."); }
            case "status" -> {
                Text.send(s, "Server: <white>" + plugin.serverName() + "</white>, allows: <white>" + String.join(", ", plugin.allowedKeys()));
                Text.send(s, "Choices are stored in: <white>" + plugin.sync().describe());
                Text.send(s, "Resource pack: <white>" + plugin.pack().describe());
                Text.send(s, "Pets out: <white>" + plugin.pets().count());
            }
            case "give", "take" -> {
                Player p = a.length < 4 ? null : Bukkit.getPlayerExact(a[2]);
                Cosmetic c = a.length < 4 ? null : plugin.catalog().all().stream().filter(x -> x.key().equalsIgnoreCase(a[3])).findFirst().orElse(null);
                if (a.length < 4 || c == null) { Text.send(s, "/cosmetics admin " + a[1] + " [player] [cosmetic], for example <white>pet.fox"); return; }
                String who = p != null ? p.getName() : clean(a[2]);
                boolean give = a[1].equalsIgnoreCase("give");
                boolean ok = Bukkit.getPluginManager().isPluginEnabled("LuckPerms")
                        && Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + who + " permission " + (give ? "set " + c.permission() + " true" : "unset " + c.permission()));
                Text.send(s, ok ? (give ? "Gave <white>" + c.name() + "</white> to " : "Took <white>" + c.name() + "</white> from ") + who + "." : "That needs LuckPerms.");
            }
            case "clear" -> {
                Player p = a.length < 3 ? null : Bukkit.getPlayerExact(a[2]);
                if (p == null) { Text.send(s, "/cosmetics admin clear [player], they have to be on this server"); return; }
                for (CosmeticType t : CosmeticType.values()) if (plugin.wardrobe().pick(p, t) != null) plugin.wardrobe().pick(p, t, null);
                Text.send(s, "Took everything off " + p.getName() + ".");
            }
            case "beam" -> {
                Cosmetic c = a.length < 3 ? null : plugin.catalog().get(CosmeticType.BEAM, a[2].toLowerCase(Locale.ROOT));
                if (!(s instanceof Player p) || c == null) { Text.send(s, "/cosmetics admin beam [colour] shows one at your spot"); return; }
                plugin.joinEffects().beam(p, c);
            }
            default -> help(s);
        }
    }

    private void help(CommandSender s) {
        for (String l : List.of("<white>/cosmetics admin</white>: menu to switch things on or off and change ranks",
                "<white>/cosmetics admin give|take [player] [cosmetic]</white>: for single items, e.g. pet.fox",
                "<white>/cosmetics admin clear [player]</white>: take everything off someone",
                "<white>/cosmetics admin beam [colour]</white>: try a join beam",
                "<white>/cosmetics admin status</white> and <white>reload")) Text.send(s, l);
    }

    @Override public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        Stream<String> out = Stream.empty();
        boolean admin = s.hasPermission("areacosmetics.admin");
        String name = cmd.getName();
        if (!name.equals("cosmetics")) {
            if (a.length == 1) out = ids(s, name.equals("hat") ? CosmeticType.HAT : name.equals("pet") ? CosmeticType.PET : CosmeticType.TRAIL);
        } else if (a.length == 1) {
            List<String> l = new ArrayList<>(Arrays.stream(CosmeticType.values()).map(t -> t.key).toList());
            if (admin) l.add("admin");
            out = l.stream();
        } else if (a[0].equalsIgnoreCase("admin")) {
            if (!admin) return List.of();
            if (a.length == 2) out = Stream.of("give", "take", "clear", "beam", "status", "reload");
            else if (a.length == 3 && a[1].equalsIgnoreCase("beam")) out = plugin.catalog().of(CosmeticType.BEAM).stream().map(Cosmetic::id);
            else if (a.length == 3) return null; // player names
            else if (a.length == 4 && (a[1].equalsIgnoreCase("give") || a[1].equalsIgnoreCase("take"))) out = plugin.catalog().all().stream().map(Cosmetic::key);
        } else if (a.length == 2 && CosmeticType.of(a[0]) != null) out = ids(s, CosmeticType.of(a[0]));
        String typed = a[a.length - 1].toLowerCase(Locale.ROOT);
        return out.filter(x -> x.startsWith(typed)).toList();
    }

    private Stream<String> ids(CommandSender s, CosmeticType t) {
        return Stream.concat(plugin.catalog().of(t).stream().filter(c -> !(s instanceof Player p) || plugin.catalog().owns(p, c)).map(Cosmetic::id), Stream.of("off"));
    }
}
