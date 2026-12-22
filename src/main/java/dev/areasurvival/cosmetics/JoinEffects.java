package dev.areasurvival.cosmetics;

import com.destroystokyo.paper.ParticleBuilder;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The beam of light and the message when someone joins. Neither needs the resource pack. */
final class JoinEffects {
    private static final float HEIGHT = 48;

    private final AreaCosmetics plugin;
    private final Map<UUID, Long> last = new HashMap<>();
    private final List<Entity> live = new ArrayList<>();

    JoinEffects(AreaCosmetics plugin) { this.plugin = plugin; }

    void joined(Player p) {
        long now = System.currentTimeMillis(), wait = plugin.getConfig().getLong("join-cooldown", 60) * 1000;
        if (now - last.getOrDefault(p.getUniqueId(), 0L) < wait) return;
        // Vanish plugins and spawn teleports need a moment first.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || !plugin.wardrobe().visible(p)) return;
            Cosmetic beam = plugin.wardrobe().active(p, CosmeticType.BEAM), msg = plugin.wardrobe().active(p, CosmeticType.MESSAGE);
            if (beam == null && msg == null) return;
            last.put(p.getUniqueId(), System.currentTimeMillis());
            last.values().removeIf(t -> t < System.currentTimeMillis() - 3_600_000);
            if (beam != null) beam(p, beam);
            if (msg != null) for (Player v : Bukkit.getOnlinePlayers()) if (plugin.wardrobe().shows(v, p)) message(v, p, msg);
        }, 30);
    }

    void message(Player to, Player who, Cosmetic msg) { to.sendMessage(Text.mm(msg.data(), Placeholder.unparsed("player", who.getName()))); }

    void beam(Player p, Cosmetic c) {
        Location at = p.getLocation().clone();
        at.setYaw(0);
        at.setPitch(0);
        List<Player> to = plugin.wardrobe().viewers(p, 96);
        Material glass = Material.matchMaterial(c.data() + "_STAINED_GLASS"), core = Material.matchMaterial(c.data() + "_CONCRETE_POWDER");
        if (glass == null || core == null) return;
        List<BlockDisplay> parts = new ArrayList<>();
        float[] widths = {1.15f, .7f, .3f};
        Material[] blocks = {glass, glass, Material.WHITE_CONCRETE};
        for (int i = 0; i < widths.length; i++) {
            Material m = blocks[i];
            float w = widths[i];
            BlockDisplay d = at.getWorld().spawn(at, BlockDisplay.class, e -> {
                e.setBlock(m.createBlockData());
                e.setPersistent(false);
                e.setVisibleByDefault(false);
                e.setBrightness(new Display.Brightness(15, 15));
                e.setViewRange(4);
                e.setTransformation(shape(w, .01f));
            });
            parts.add(d);
            live.add(d);
            for (Player v : to) v.showEntity(plugin, d);
        }
        later(3, () -> grow(parts, widths, HEIGHT, 1, 12));
        later(48, () -> grow(parts, widths, HEIGHT, 0, 14));
        later(66, () -> { parts.forEach(Entity::remove); live.removeAll(parts); });

        for (Player v : to) {
            v.playSound(at, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, .7f, 1.5f);
            v.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, .9f, 1.2f);
        }
        // Bedrock doesn't draw displays, so there is also a column of light and a ring on the floor.
        for (int i = 0; i < 26; i++) new ParticleBuilder(Particle.END_ROD).location(at.clone().add(0, i * .8, 0)).count(1).offset(.05, .2, .05).extra(.004).receivers(to).spawn();
        for (int k = 0; k < 4; k++) {
            double r = .8 + k * .55;
            later(6 + k * 3, () -> {
                for (int i = 0; i < 26; i++) {
                    double a = i / 26.0 * Math.PI * 2;
                    new ParticleBuilder(Particle.END_ROD).location(at.clone().add(Math.cos(a) * r, .15, Math.sin(a) * r)).count(1).offset(0, 0, 0).extra(0).receivers(to).spawn();
                }
            });
        }
    }

    private void grow(List<BlockDisplay> parts, float[] widths, float height, float wide, int ticks) {
        for (int i = 0; i < parts.size(); i++) {
            BlockDisplay d = parts.get(i);
            if (!d.isValid()) continue;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(ticks);
            d.setTransformation(shape(widths[i] * wide, height));
        }
    }

    /** Block displays start at a corner, so move them back by half their width. */
    private static Transformation shape(float w, float h) {
        float s = Math.max(w, .001f);
        return new Transformation(new Vector3f(-s / 2, 0, -s / 2), new Quaternionf(), new Vector3f(s, h, s), new Quaternionf());
    }

    private void later(int ticks, Runnable r) { Bukkit.getScheduler().runTaskLater(plugin, r, ticks); }

    void removeAll() { live.forEach(Entity::remove); live.clear(); }
}
