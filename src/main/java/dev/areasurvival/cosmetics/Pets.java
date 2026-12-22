package dev.areasurvival.cosmetics;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pets are item displays made of a few moving parts. Only the body is moved; the other parts ride on it,
 * which keeps it to one position update per pet. They have no hitbox and are never saved with the world.
 * People without the resource pack see a vanilla baby animal at the same spot instead.
 */
final class Pets implements Listener {
    private static final int STEP = 2; // ticks between updates

    private final class Pet {
        final Player owner;
        final Cosmetic kind;
        final PetModel model;
        final List<ItemDisplay> parts = new ArrayList<>();
        final Set<UUID> seesModel = new HashSet<>(), seesAnimal = new HashSet<>();
        Mob animal;
        World world;
        double x, y, z, yaw, walk, pace;
        long noAnimalUntil;
        /** What the clients were last told, so a pet that sits still costs almost nothing. */
        Transformation[] sent = {};

        Pet(Player owner, Cosmetic kind, PetModel model) {
            this.owner = owner;
            this.kind = kind;
            this.model = model;
            place();
        }

        /** Next to the owner, on the side that is free. */
        void place() {
            Location o = owner.getLocation();
            world = o.getWorld();
            double[] s = spot(o, 1);
            x = s[0]; z = s[1];
            y = ground(x, o.getY(), z, o.getY());
            yaw = o.getYaw();
        }

        double[] spot(Location o, int side) {
            double a = Math.toRadians(o.getYaw());
            double back = -.7, right = 1.25 * side;
            return new double[]{o.getX() - Math.sin(a) * back - Math.cos(a) * right, o.getZ() + Math.cos(a) * back - Math.sin(a) * right};
        }

        boolean intact() {
            if (parts.size() != model.parts().size()) return false;
            for (ItemDisplay d : parts) if (!d.isValid()) return false;
            return parts.getFirst().getWorld() == owner.getWorld();
        }

        void spawn() {
            remove();
            world = owner.getWorld();
            for (PetModel.Part p : model.parts()) {
                ItemStack it = ItemStack.of(Material.PAPER);
                it.setData(DataComponentTypes.ITEM_MODEL, Key.key("areacosmetics", "pet/" + model.id() + "_" + p.id()));
                parts.add(world.spawn(new Location(world, x, y, z), ItemDisplay.class, CreatureSpawnEvent.SpawnReason.CUSTOM, d -> {
                    d.setItemStack(it);
                    d.setPersistent(false);
                    d.setVisibleByDefault(false);
                    d.setTeleportDuration(STEP + 1);
                    d.setInterpolationDuration(STEP + 1);
                    d.setViewRange(.8f);
                    d.setShadowRadius(p.role().equals("body") ? .32f : 0);
                    d.setShadowStrength(.7f);
                    d.getPersistentDataContainer().set(tag, PersistentDataType.STRING, owner.getUniqueId().toString());
                }));
            }
            ItemDisplay body = parts.getFirst();
            for (int i = 1; i < parts.size(); i++) body.addPassenger(parts.get(i));
            sent = new Transformation[parts.size()];
            pose(0, STEP + 1);
        }

        void remove() {
            parts.forEach(Entity::remove);
            parts.clear();
            seesModel.clear();
            dropAnimal();
        }

        void dropAnimal() {
            if (animal != null) animal.remove();
            animal = null;
            seesAnimal.clear();
        }

        void move() {
            Location o = owner.getLocation();
            double dx = o.getX() - x, dz = o.getZ() - z, far = Math.hypot(dx, dz);
            if (far > 14 || Math.abs(o.getY() - y) > 12) {
                place();
                Location to = new Location(world, x, y, z);
                parts.getFirst().setTeleportDuration(0);
                parts.getFirst().teleport(to);
                parts.getFirst().setTeleportDuration(STEP + 1);
                if (animal != null) animal.teleport(to);
                return;
            }
            double[] a = spot(o, 1), b = spot(o, -1);
            double[] to = Math.hypot(a[0] - x, a[1] - z) <= Math.hypot(b[0] - x, b[1] - z) ? a : b;
            double tx = to[0] - x, tz = to[1] - z, d = Math.hypot(tx, tz);
            // Stay put while the owner only looks around; set off once they walk away.
            boolean go = pace > .05 ? d > .25 : far > 2.6 || far < .55;
            double speed = go ? Math.min(d, Math.min(1.1, .1 + d * .22)) : 0;
            if (speed > 0) { x += tx / d * speed; z += tz / d * speed; }
            double beforeY = y, beforeYaw = yaw;
            pace += ((speed > 0 ? Math.min(1, speed / .35) : 0) - pace) * .4;
            if (pace < .02) pace = 0;
            walk += speed * 5.2 + (hovering() ? 0 : pace * .15);
            y += (ground(x, y, z, o.getY()) - y) * (hovering() ? .25 : .55);

            double want = speed > .03 ? Math.toDegrees(Math.atan2(-tx, tz)) : far > .4 ? Math.toDegrees(Math.atan2(-dx, dz)) : yaw;
            yaw += wrap(want - yaw) * (speed > .03 ? .35 : .15);

            if (speed == 0 && Math.abs(y - beforeY) < .001 && Math.abs(yaw - beforeYaw) < .05) return;
            Location at = new Location(world, x, y, z);
            parts.getFirst().teleport(at);
            if (animal != null && animal.isValid()) {
                at.setYaw((float) yaw);
                at.setY(y + model.hover());
                animal.teleport(at);
                animal.setRotation((float) yaw, 0);
            }
        }

        boolean hovering() { return model.hover() > 0; }

        /** The floor under a spot, looking down from a bit above it. In the air pets float next to their owner. */
        double ground(double px, double from, double pz, double ownerY) {
            World w = owner.getWorld();
            if (!w.isChunkLoaded((int) Math.floor(px) >> 4, (int) Math.floor(pz) >> 4)) return ownerY;
            Location top = new Location(w, px, Math.max(from, ownerY) + 1.3, pz);
            if (!top.getBlock().isPassable()) return ownerY;
            RayTraceResult hit = w.rayTraceBlocks(top, new Vector(0, -1, 0), 5, FluidCollisionMode.ALWAYS, true);
            return hit == null ? ownerY : hit.getHitPosition().getY();
        }

        void pose(double t, int ticks) {
            Quaternionf turn = new Quaternionf().rotationY((float) -Math.toRadians(yaw));
            double w = Math.sin(walk), idle = 1 - pace;
            float bob = (float) (hovering() ? model.hover() + Math.sin(t * 2.1) * .06 : Math.abs(w) * .045 * pace);
            for (int i = 0; i < parts.size(); i++) {
                PetModel.Part p = model.parts().get(i);
                float side = Math.signum(p.joint().x);
                Quaternionf r = new Quaternionf();
                boolean leg = false;
                switch (p.role()) {
                    case "body" -> r.rotateZ((float) (w * .05 * pace)).rotateX((float) (hovering() ? pace * .18 : 0));
                    case "head" -> r.rotateY((float) (Math.sin(t * .7) * .3 * idle)).rotateX((float) (Math.sin(t * 1.9) * .05 + Math.abs(w) * .06 * pace));
                    case "leg_a" -> { r.rotateX((float) (w * model.swing() * pace)); leg = true; }
                    case "leg_b" -> { r.rotateX((float) (-w * model.swing() * pace)); leg = true; }
                    case "tail" -> r.rotateY((float) (Math.sin(t * (6 + pace * 5)) * .38)).rotateX((float) (Math.sin(t * 1.7) * .08));
                    case "wing_l", "wing_r" -> r.rotateZ(side * (float) (hovering()
                            ? .3 + Math.sin(t * (9 + pace * 5)) * .55 : -.08 - (Math.abs(w) * .35 * pace) - Math.max(0, Math.sin(t * .9) - .9) * 5));
                    case "arm_l", "arm_r" -> r.rotateX((float) (Math.sin(t * 2.2 + side) * .16 - pace * .35));
                    case "spin" -> r.rotateY((float) (t * 1.6 % (Math.PI * 2)));
                    default -> { }
                }
                Vector3f at = turn.transform(new Vector3f(p.joint()));
                at.y += leg && !hovering() ? 0 : bob;
                Transformation next = new Transformation(at, new Quaternionf(turn).mul(r), new Vector3f(model.scale()), new Quaternionf());
                if (same(sent[i], next)) continue;
                sent[i] = next;
                ItemDisplay d = parts.get(i);
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(ticks);
                d.setTransformation(next);
            }
        }

        private static boolean same(Transformation a, Transformation b) {
            return a != null && a.getTranslation().distanceSquared(b.getTranslation()) < 1e-6
                    && Math.abs(a.getLeftRotation().dot(b.getLeftRotation())) > .999995f;
        }

        /** Works out who sees the model, who sees the animal, and who sees nothing. */
        void show() {
            double range = plugin.getConfig().getDouble("pets.view-distance", 40);
            Set<UUID> model = new HashSet<>(), plain = new HashSet<>();
            for (Player v : plugin.wardrobe().viewers(owner, range)) (plugin.pack().has(v) ? model : plain).add(v.getUniqueId());
            sync(seesModel, model, parts);

            if (plain.isEmpty()) { if (animal != null) dropAnimal(); return; }
            if (animal == null || !animal.isValid()) {
                dropAnimal();
                if (System.currentTimeMillis() < noAnimalUntil) return;
                animal = spawnAnimal();
                if (animal == null) { noAnimalUntil = System.currentTimeMillis() + 15_000; return; }
            }
            sync(seesAnimal, plain, List.of(animal));
        }

        private void sync(Set<UUID> now, Set<UUID> want, List<? extends Entity> what) {
            for (UUID id : Set.copyOf(now)) if (!want.contains(id)) {
                now.remove(id);
                Player v = Bukkit.getPlayer(id);
                if (v != null) for (Entity e : what) v.hideEntity(plugin, e);
            }
            for (UUID id : want) if (now.add(id)) {
                Player v = Bukkit.getPlayer(id);
                if (v != null) for (Entity e : what) v.showEntity(plugin, e);
            }
        }

        private Mob spawnAnimal() {
            EntityType type;
            try { type = EntityType.valueOf(kind.data()); } catch (IllegalArgumentException e) { return null; }
            if (type.getEntityClass() == null || !Mob.class.isAssignableFrom(type.getEntityClass())) return null;
            Entity e = world.spawn(new Location(world, x, y + model.hover(), z), type.getEntityClass(), CreatureSpawnEvent.SpawnReason.CUSTOM, n -> {
                Mob m = (Mob) n;
                m.setVisibleByDefault(false);
                m.setPersistent(false);
                m.setAI(false);
                m.setInvulnerable(true);
                m.setSilent(true);
                m.setGravity(false);
                m.setCollidable(false);
                m.setCanPickupItems(false);
                if (m instanceof Ageable a) { a.setBaby(); }
                if (m.getEquipment() != null) m.getEquipment().clear();
                m.getPersistentDataContainer().set(tag, PersistentDataType.STRING, owner.getUniqueId().toString());
            });
            return e.isValid() ? (Mob) e : null; // another plugin may have stopped it
        }
    }

    private final AreaCosmetics plugin;
    private final NamespacedKey tag;
    private final Map<String, PetModel> models;
    private final Map<UUID, Pet> pets = new HashMap<>();
    private long step;

    Pets(AreaCosmetics plugin) throws IOException {
        this.plugin = plugin;
        this.tag = new NamespacedKey(plugin, "pet");
        this.models = PetModel.load(plugin.getResource("pets.json"));
    }

    private static double wrap(double deg) { return ((deg + 180) % 360 + 360) % 360 - 180; }

    /** Makes the pet match what the player picked. */
    void refresh(Player p) {
        Cosmetic want = p.isDead() ? null : plugin.wardrobe().active(p, CosmeticType.PET);
        if (want != null && (p.isGliding() || p.getGameMode() == GameMode.SPECTATOR)) want = null;
        Pet now = pets.get(p.getUniqueId());
        if (now != null && (want == null || !want.equals(now.kind) || now.owner != p)) {
            now.remove();
            pets.remove(p.getUniqueId());
            now = null;
        }
        if (want != null && now == null && models.containsKey(want.id())) {
            now = new Pet(p, want, models.get(want.id()));
            pets.put(p.getUniqueId(), now);
        }
        if (now != null) {
            if (!now.intact()) { now.place(); now.spawn(); }
            now.show();
        }
    }

    /** Every {@link #STEP} ticks. */
    void tick() {
        step++;
        if (step % 10 == 0) for (Player p : Bukkit.getOnlinePlayers())
            if (pets.containsKey(p.getUniqueId()) || plugin.wardrobe().pick(p, CosmeticType.PET) != null) refresh(p);
        double t = step * STEP / 20.0;
        for (Pet pet : pets.values()) {
            if (!pet.owner.isOnline() || !pet.intact()) continue; // put right by the next refresh
            pet.move();
            if (pet.seesModel.isEmpty()) continue;
            if (pet.pace > 0) pet.pose(t, STEP + 1);
            else if (pet.hovering()) { if (step % 2 == 0) pet.pose(t, STEP * 2 + 1); }
            else if (step % 4 == 0) pet.pose(t, STEP * 4 + 1);
        }
    }

    void refreshFor(Player viewer) {
        for (Pet p : pets.values()) if (p.owner.getWorld() == viewer.getWorld() && p.intact()) p.show();
    }

    void remove(Player p) {
        Pet pet = pets.remove(p.getUniqueId());
        if (pet != null) pet.remove();
        for (Pet other : pets.values()) { other.seesModel.remove(p.getUniqueId()); other.seesAnimal.remove(p.getUniqueId()); }
    }

    void removeAll() {
        pets.values().forEach(Pet::remove);
        pets.clear();
    }

    int count() { return pets.size(); }

    // ------------------------------------------------------------------ the vanilla animals are only for looking at

    private void guard(Entity e, Cancellable c) {
        if (e.getPersistentDataContainer().has(tag, PersistentDataType.STRING)) c.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST) public void onDamage(EntityDamageEvent e) { if (e.getCause() != EntityDamageEvent.DamageCause.KILL) guard(e.getEntity(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void onClick(PlayerInteractEntityEvent e) { guard(e.getRightClicked(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void onClickAt(PlayerInteractAtEntityEvent e) { guard(e.getRightClicked(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void onLeash(PlayerLeashEntityEvent e) { guard(e.getEntity(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void onMount(EntityMountEvent e) { if (!(e.getMount() instanceof ItemDisplay)) guard(e.getMount(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void onPortal(EntityPortalEnterEvent e) { guard(e.getEntity(), e); }
    @EventHandler(priority = EventPriority.LOWEST) public void onTarget(EntityTargetEvent e) { if (e.getTarget() != null) guard(e.getTarget(), e); }
}
