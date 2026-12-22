package dev.areasurvival.cosmetics;

import com.destroystokyo.paper.ParticleBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Particle trails: footsteps while walking, a slow swirl while standing. */
final class Trails {
    private static final double RANGE = 32;

    private final AreaCosmetics plugin;
    private final Map<UUID, Location> last = new HashMap<>();
    private long step;

    Trails(AreaCosmetics plugin) { this.plugin = plugin; }

    /** Every 2 ticks. */
    void tick() {
        step++;
        if (!plugin.allowed(CosmeticType.TRAIL)) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (plugin.wardrobe().pick(p, CosmeticType.TRAIL) == null) continue;
            Cosmetic c = plugin.wardrobe().active(p, CosmeticType.TRAIL);
            if (c == null) continue;
            Location at = p.getLocation(), before = last.put(p.getUniqueId(), at);
            boolean moving = before != null && before.getWorld() == at.getWorld() && before.distanceSquared(at) > 0.0025;
            if (!moving && step % 2 != 0) continue;
            List<Player> to = plugin.wardrobe().viewers(p, RANGE);
            if (!to.isEmpty()) draw(c.id(), at, moving, to);
        }
    }

    void forget(Player p) { last.remove(p.getUniqueId()); }

    private void draw(String id, Location at, boolean moving, List<Player> to) {
        double t = step / 10.0; // seconds
        switch (id) {
            case "sparkle" -> {
                dust(spread(at, .35, .1, 1.1), 0xFFC83D, .8f, to);
                if (step % 3 == 0) one(Particle.WAX_ON, spread(at, .4, .1, 1.4), to);
            }
            case "petals" -> many(Particle.CHERRY_LEAVES, moving ? at.clone().add(0, .5, 0) : ring(at, t, .8, 1.9), moving ? 2 : 1, .3, to);
            case "flame" -> {
                if (moving) for (int side = -1; side <= 1; side += 2) one(Particle.FLAME, foot(at, side), to);
                else for (int i = 0; i < 2; i++) one(Particle.SMALL_FLAME, ring(at, t * 1.4 + i * .5, .7, .1), to);
            }
            case "stars" -> {
                one(Particle.END_ROD, moving ? spread(at, .3, .1, .9) : ring(at, t, .8, .3 + (t % 2) * .8), to);
                dust(spread(at, .4, .1, 1.2), step % 2 == 0 ? 0xB98CFF : 0xFFFFFF, .7f, to);
            }
            case "galaxy" -> {
                for (int i = 0; i < 2; i++) {
                    Location l = moving ? spread(at, .3, .1, 1) : ring(at, t * 1.2 + i * .5, .75, .15 + (t * .7 + i * .9) % 1.9);
                    new ParticleBuilder(Particle.DUST_COLOR_TRANSITION).location(l).colorTransition(Color.fromRGB(0x8A4DFF), Color.fromRGB(0x3FD9F5), 1.1f).receivers(to).spawn();
                }
                if (step % 8 == 0) one(Particle.END_ROD, spread(at, .6, .3, 1.7), to);
            }
            case "rainbow" -> {
                for (int i = 0; i < 3; i++) {
                    int rgb = java.awt.Color.HSBtoRGB((float) (t * .35 + i * .12), .75f, 1f) & 0xFFFFFF;
                    dust(moving ? spread(at, .12, .05 + i * .16, .06 + i * .16) : ring(at, t + i * .1, .75, .2), rgb, 1.1f, to);
                }
            }
            case "notes" -> {
                if (step % 3 != 0) return;
                Location l = spread(at, .5, 1.2, 2.1);
                new ParticleBuilder(Particle.NOTE).location(l).count(0).offset(ThreadLocalRandom.current().nextInt(25) / 24.0, 0, 0).extra(1).receivers(to).spawn();
            }
            case "snow" -> many(Particle.SNOWFLAKE, at.clone().add(0, moving ? .4 : 2.1, 0), 2, .35, to);
            case "hearts" -> { if (step % (moving ? 4 : 8) == 0) one(Particle.HEART, spread(at, .45, .6, 1.9), to); }
            case "soul" -> {
                if (moving) for (int side = -1; side <= 1; side += 2) one(Particle.SOUL_FIRE_FLAME, foot(at, side), to);
                else one(Particle.SOUL_FIRE_FLAME, ring(at, t * 1.2, .7, .1 + (t * .5) % 1.2), to);
                if (step % 10 == 0) one(Particle.SOUL, spread(at, .4, .2, .8), to);
            }
            default -> { }
        }
    }

    private static Location spread(Location at, double side, double low, double high) {
        var r = ThreadLocalRandom.current();
        return at.clone().add(r.nextDouble(-side, side), low + r.nextDouble() * (high - low), r.nextDouble(-side, side));
    }

    /** A point on a circle around the player; one turn per second of {@code t}. */
    private static Location ring(Location at, double t, double radius, double y) {
        double a = t * Math.PI * 2 / 2.4;
        return at.clone().add(Math.cos(a) * radius, y, Math.sin(a) * radius);
    }

    private static Location foot(Location at, int side) {
        double yaw = Math.toRadians(at.getYaw());
        return at.clone().add(Math.cos(yaw) * .14 * side, .06, Math.sin(yaw) * .14 * side);
    }

    private static void one(Particle p, Location l, List<Player> to) { new ParticleBuilder(p).location(l).count(1).offset(0, 0, 0).extra(0).receivers(to).spawn(); }

    private static void many(Particle p, Location l, int n, double spread, List<Player> to) {
        new ParticleBuilder(p).location(l).count(n).offset(spread, spread * .6, spread).extra(0.01).receivers(to).spawn();
    }

    private static void dust(Location l, int rgb, float size, List<Player> to) {
        new ParticleBuilder(Particle.DUST).location(l).color(Color.fromRGB(rgb), size).receivers(to).spawn();
    }
}
