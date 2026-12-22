package dev.areasurvival.cosmetics;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Random;

/**
 * How a pet follows its owner: like a dog. It stays where it is while the owner stands or looks around, sets off when they
 * walk away, goes where it faces, turns in curves, hops up blocks, falls off ledges and sits down after a while.
 * It never looks at the owner's yaw, only at where they are. No Bukkit in here, so it can be tried out without a server.
 */
final class PetMotion {
    static final int STEP = 2; // ticks between updates
    private static final double START = 3.4, STOP = 2.0, CLIMB = 1.3;

    interface Ground {
        /** Height of the floor at this spot, seen from someone standing at y. Infinite inside a wall, y - 5 or less where it drops. */
        double floor(double x, double y, double z);

        /** Nothing solid between two points. */
        boolean clear(double x, double y, double z, double tx, double ty, double tz);
    }

    private record Crumb(double x, double y, double z) {}

    final PetModel model;
    private final Ground ground;
    private final Random random;
    private final ArrayDeque<Crumb> crumbs = new ArrayDeque<>();
    private final boolean flies, sits;
    private final Vector3f hip = new Vector3f();
    final Vector3f[] at;
    final Quaternionf[] turned;

    double x, y, z, yaw;
    private double speed, vy, walk, pace, sit, bank, headYaw, headPitch, air, lookYaw, lookPitch;
    private boolean going, grounded = true;
    private int delay, stuck, idle, glance, updates;

    PetMotion(PetModel model, Ground ground, Random random) {
        this.model = model;
        this.ground = ground;
        this.random = random;
        flies = model.hover() > 0;
        int legs = 0;
        for (PetModel.Part p : model.parts()) if (p.role().startsWith("leg")) { legs++; if (p.joint().z > 0) hip.set(0, p.joint().y, p.joint().z); }
        sits = legs == 4;
        at = new Vector3f[model.parts().size()];
        turned = new Quaternionf[at.length];
    }

    void put(double x, double y, double z, double yaw) {
        this.x = x; this.y = y; this.z = z; this.yaw = yaw;
        speed = vy = pace = sit = bank = headYaw = headPitch = 0;
        going = false;
        grounded = true;
        stuck = idle = 0;
        crumbs.clear();
    }

    boolean moving() { return pace > .01 || !grounded || Math.abs(bank) > .01; }

    /** Nothing but breathing and looking around, so it needs fewer updates. */
    boolean resting() { return !moving() && (sit < .01 || sit > .99); }

    boolean lost() { return stuck > 15; }

    private static double wrap(double deg) { return ((deg + 180) % 360 + 360) % 360 - 180; }
    private static double clamp(double v, double m) { return Math.max(-m, Math.min(m, v)); }

    /** One update. Returns whether the pet is somewhere else than before. */
    boolean step(double ox, double oy, double oz, double eye) {
        updates++;
        double bx = x, by = y, bz = z, byaw = yaw, dx = ox - x, dz = oz - z, far = Math.hypot(dx, dz), up = oy - y;
        Crumb last = crumbs.peekLast();
        if (last == null ? far > START : Math.hypot(ox - last.x, oz - last.z) > .7) { crumbs.add(new Crumb(ox, oy, oz)); if (crumbs.size() > 40) crumbs.poll(); }

        if (going) {
            if (far < STOP && (flies || Math.abs(up) < 2.2)) going = false;
        } else if (far > START || far > STOP && Math.abs(up) > 2.2 && !flies) {
            if (delay-- <= 0) { going = true; stuck = 0; }
        } else {
            delay = 1 + random.nextInt(4); // a moment until it notices
            crumbs.clear();
        }

        double goal = 0, want = yaw;
        if (going) {
            while (!crumbs.isEmpty() && Math.hypot(crumbs.peek().x - x, crumbs.peek().z - z) < .8) crumbs.poll();
            if (!crumbs.isEmpty() && updates % 3 == 0) {
                if (open(ox, oy, oz)) crumbs.clear();
                else if (crumbs.size() > 1) { Crumb first = crumbs.poll(); if (!open(crumbs.peek().x, crumbs.peek().y, crumbs.peek().z)) crumbs.addFirst(first); }
            }
            Crumb c = crumbs.isEmpty() ? new Crumb(ox, oy, oz) : crumbs.peek();
            want = Math.toDegrees(Math.atan2(-(c.x - x), c.z - z));
            goal = Math.min(1.25, .18 + Math.max(0, far - STOP) * .17);
        } else if (far < .7 && far > .01 && grounded) { // make room if someone stands on it
            double nx = x - dx / far * .09, nz = z - dz / far * .09;
            if (Math.abs(ground.floor(nx, y, nz) - y) < .6) { x = nx; z = nz; }
        } else if (idle > 25 && far > 1 && Math.abs(wrap(bearing(dx, dz) - yaw)) > 100) {
            want = bearing(dx, dz); // turns round to keep an eye on the owner
            goal = -1;
        }

        double off = wrap(want - yaw), rate = clamp(off * .45, goal < 0 ? 9 : flies ? 17 : 24);
        yaw = wrap(yaw + rate);
        bank += ((flies ? clamp(rate * .02, .35) * Math.min(1, speed * 3) : 0) - bank) * .3;
        if (goal > 0) { double left = Math.abs(wrap(want - yaw)); goal = left > 75 ? 0 : goal * Math.cos(Math.toRadians(left)); }
        speed += Math.max(-.16, Math.min(.09, Math.max(0, goal) - speed));
        if (speed < .005) speed = 0;

        double s = speed / STEP, moved = 0;
        for (int i = 0; i < STEP; i++) moved += flies ? fly(s, ox, oy, oz) : tick(s, oy);
        pace += (Math.min(1, moved / .4) - pace) * .45;
        if (pace < .02) pace = 0;
        walk += Math.min(1.45, moved * 6.5) + (goal < 0 ? .5 : 0);
        if (goal < 0) pace = Math.max(pace, .25);
        air += ((grounded || flies ? 0 : clamp(vy * 1.4, .45)) - air) * .5;
        stuck = going && moved < .02 && Math.abs(off) < 60 ? stuck + 1 : 0;

        idle = moving() || going ? 0 : idle + 1;
        sit += ((sits && idle > 60 ? 1 : 0) - sit) * (idle > 0 ? .16 : .5);
        if (sit < .004) sit = 0; else if (sit > .996) sit = 1;

        // The head: at the owner most of the time, sometimes somewhere else, ahead while running
        if (--glance <= 0) {
            glance = 15 + random.nextInt(55);
            boolean owner = random.nextInt(10) < 7;
            lookYaw = owner ? Double.NaN : random.nextDouble() * 110 - 55;
            lookPitch = random.nextDouble() * 24 - 10;
        }
        dx = ox - x; dz = oz - z;
        boolean owner = Double.isNaN(lookYaw) || pace > .3;
        double toOwner = clamp(wrap(bearing(dx, dz) - yaw), 62), level = y + (flies ? model.hover() : 0) + .45;
        double wy = owner ? pace > .3 ? toOwner * .35 : Math.abs(wrap(bearing(dx, dz) - yaw)) > 130 ? 0 : toOwner : lookYaw;
        double wp = owner ? pace > .3 ? 0 : Math.max(-20, Math.min(38, Math.toDegrees(Math.atan2(eye - level, Math.max(.6, Math.hypot(dx, dz)))))) : lookPitch;
        headYaw += (wy - headYaw) * .3;
        headPitch += (wp - headPitch) * .3;
        return Math.abs(x - bx) + Math.abs(y - by) + Math.abs(z - bz) > 1e-4 || Math.abs(yaw - byaw) > .05;
    }

    private static double bearing(double dx, double dz) { return Math.toDegrees(Math.atan2(-dx, dz)); }

    /** Can it go there in a straight line? */
    private boolean open(double tx, double ty, double tz) {
        double d = Math.hypot(tx - x, tz - z);
        if (d > 12 || !flies && Math.abs(ty - y) > CLIMB) return false;
        double lift = flies ? model.hover() + .2 : .55;
        if (!ground.clear(x, y + lift, z, tx, ty + lift, tz)) return false;
        for (int i = 1; !flies && i < d; i++) if (Math.abs(ground.floor(x + (tx - x) * i / d, y + (ty - y) * i / d, z + (tz - z) * i / d) - y - (ty - y) * i / d) > CLIMB) return false;
        return true;
    }

    /** One game tick on foot: goes s blocks ahead, with steps, jumps and gravity. */
    private double tick(double s, double ownerY) {
        double sin = -Math.sin(Math.toRadians(yaw)), cos = Math.cos(Math.toRadians(yaw)), done = 0;
        if (s > 0) {
            double nx = x + sin * s, nz = z + cos * s, rise = ground.floor(nx + sin * .22, y, nz + cos * .22) - y;
            boolean cliff = rise < -3.2 && ownerY > y - 1.5;
            if (rise <= .6 && !cliff) { x = nx; z = nz; done = s; }
            else if (rise <= CLIMB && !cliff && grounded) { vy = .46; grounded = false; }
            else if (rise > CLIMB || cliff) speed *= .5;
        }
        double f = ground.floor(x, y, z);
        if (f == Double.POSITIVE_INFINITY) f = y; // a block was put on it
        if (grounded && Math.abs(f - y) <= .62) { y += clamp(f - y, .28); vy = 0; return done; }
        grounded = false;
        vy = Math.max(-1.5, vy - .08);
        y += vy;
        if (vy <= 0 && y <= f) { y = f; vy = 0; grounded = true; }
        return done;
    }

    private double fly(double s, double ox, double oy, double oz) {
        x -= Math.sin(Math.toRadians(yaw)) * s;
        z += Math.cos(Math.toRadians(yaw)) * s;
        double f = ground.floor(x, y, z), next = ground.floor(x - Math.sin(Math.toRadians(yaw)) * .9, y, z + Math.cos(Math.toRadians(yaw)) * .9);
        if (s > 0 && next > f && next != Double.POSITIVE_INFINITY) f = next; // rises before the step, not inside it
        double to = Math.abs(oy - y) > 2.5 || f < y - 3 || f == Double.POSITIVE_INFINITY ? oy : f;
        y += clamp((to - y) * (to > y ? .28 : .13), .5);
        return s;
    }

    /** Where every part is now, from the pet's position. */
    void pose(double t) {
        Quaternionf turn = new Quaternionf().rotationY((float) -Math.toRadians(yaw));
        List<PetModel.Part> parts = model.parts();
        Vector3f middle = parts.getFirst().joint();
        double w = Math.sin(walk), rest = 1 - pace, tilt = -.5 * sit;
        boolean waddles = !flies && !sits;
        float bob = (float) (flies ? model.hover() + Math.sin(t * 2.1) * .06 : Math.abs(Math.cos(walk)) * .05 * pace + Math.sin(t * 2.6) * .004 * rest);
        Quaternionf body = new Quaternionf().rotateZ((float) (waddles ? w * .17 * pace : w * .05 * pace + bank)).rotateX((float) (flies ? pace * .2 : Math.sin(walk * 2) * .05 * pace - air));
        for (int i = 0; i < parts.size(); i++) {
            PetModel.Part p = parts.get(i);
            Vector3f j = new Vector3f(p.joint());
            Quaternionf r = new Quaternionf();
            float side = Math.signum(j.x);
            boolean leg = p.role().startsWith("leg"), front = j.z > 0;
            j.sub(middle);
            body.transform(j);
            j.add(middle);
            if (tilt != 0) { j.sub(hip); new Quaternionf().rotateX((float) tilt).transform(j); j.add(hip); }
            if (!leg) { r.rotateX((float) tilt).mul(body); j.y += bob; }
            switch (p.role()) {
                case "head" -> r.rotateX((float) (-tilt - Math.toRadians(headPitch) * .8 + Math.sin(t * 1.9) * .03 + air * .6)).rotateY((float) -Math.toRadians(headYaw)).rotateX((float) (Math.abs(w) * .05 * pace));
                case "leg_a", "leg_b" -> r.rotateX((float) ((p.role().equals("leg_a") ? w : -w) * model.swing() * (.8 + .5 * pace) * Math.min(1, pace * 1.4)
                        + (front ? -1 : 1) * Math.min(.8, Math.abs(air) * 1.8) * (waddles ? 0 : 1) - (front ? 0 : 1.3 * sit)));
                case "tail" -> r.rotateX((float) (-tilt * 1.5 + Math.sin(t * 1.7) * .08)).rotateY((float) (Math.sin(t * (6 + pace * 6)) * (.38 - .12 * sit)));
                case "wing_l", "wing_r" -> r.rotateZ(side * (float) (flies ? .3 + Math.sin(t * (8 + pace * 6)) * .55
                        : -.08 - Math.abs(w) * .3 * pace - Math.abs(air) * 1.8 - Math.max(0, Math.sin(t * .9) - .9) * 5));
                case "arm_l", "arm_r" -> r.rotateX((float) (Math.sin(t * 2.2 + side) * .16 - pace * .35));
                case "spin" -> r.rotateY((float) (t * 1.6 % (Math.PI * 2)));
                default -> { }
            }
            at[i] = turn.transform(j);
            turned[i] = new Quaternionf(turn).mul(r);
        }
    }
}
