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
    private static final int STEP = PetMotion.STEP;

    private final class Pet {
        final Player owner;
        final Cosmetic kind;
        final PetModel model;
        final List<ItemDisplay> parts = new ArrayList<>();
        final Set<UUID> seesModel = new HashSet<>(), seesAnimal = new HashSet<>();
        Mob animal;
        World world;
        final PetMotion motion;
        /** Catching up needs three updates: no gliding, jump, gliding again. */
        int jump;
        long noAnimalUntil;
        /** What the clients were last told, so a pet that sits still costs almost nothing. */
        Transformation[] sent = {};

        Pet(Player owner, Cosmetic kind, PetModel model) {
            this.owner = owner;
            this.kind = kind;
            this.model = model;
            this.motion = new PetMotion(model, new Terrain(), new java.util.Random());
            place(true);
        }

        /** Behind the owner or beside them, wherever there is room. False if there is no floor for it. */
        boolean place(boolean must) {
            Location o = owner.getLocation();
            world = o.getWorld();
            Terrain t = new Terrain();
            double floor = o.getY();
            if (!hovering()) {
                RayTraceResult hit = loaded(o.getX(), o.getZ()) ? world.rayTraceBlocks(o.clone().add(0, .3, 0), new Vector(0, -1, 0), 24, FluidCollisionMode.ALWAYS, true) : null;
                if (hit != null) floor = hit.getHitPosition().getY(); else if (!must) return false;
            }
            for (int side : new int[]{150, -150, 180, 90, -90, 30, -30}) {
                double a = Math.toRadians(o.getYaw() + side), x = o.getX() - Math.sin(a) * 1.7, z = o.getZ() + Math.cos(a) * 1.7, f = t.floor(x, floor, z);
                if (Math.abs(f - floor) > 1.3 || !t.clear(o.getX(), floor + .6, o.getZ(), x, f + .6, z)) continue;
                motion.put(x, f, z, Math.toDegrees(Math.atan2(-(o.getX() - x), o.getZ() - z)));
                return true;
            }
            motion.put(o.getX(), floor, o.getZ(), o.getYaw());
            return true;
        }

        boolean loaded(double x, double z) { return world.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4); }

        private final class Terrain implements PetMotion.Ground {
            @Override public double floor(double x, double y, double z) {
                if (!loaded(x, z)) return y;
                Location top = new Location(world, x, y + 1.4, z);
                if (!top.getBlock().isPassable()) {
                    RayTraceResult low = world.rayTraceBlocks(new Location(world, x, y + .9, z), new Vector(0, -1, 0), 1.2, FluidCollisionMode.ALWAYS, true); // under a low ceiling
                    return low == null || !new Location(world, x, y + .9, z).getBlock().isPassable() ? Double.POSITIVE_INFINITY : low.getHitPosition().getY();
                }
                RayTraceResult hit = world.rayTraceBlocks(top, new Vector(0, -1, 0), 6.4, FluidCollisionMode.ALWAYS, true);
                return hit == null ? y - 5 : hit.getHitPosition().getY();
            }

            @Override public boolean clear(double x, double y, double z, double tx, double ty, double tz) {
                Vector way = new Vector(tx - x, ty - y, tz - z);
                double d = way.length();
                return d < .01 || loaded(tx, tz) && world.rayTraceBlocks(new Location(world, x, y, z), way.multiply(1 / d), d, FluidCollisionMode.NEVER, true) == null;
            }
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
                parts.add(world.spawn(new Location(world, motion.x, motion.y, motion.z), ItemDisplay.class, CreatureSpawnEvent.SpawnReason.CUSTOM, d -> {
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
            ItemDisplay body = parts.getFirst();
            if (jump == 1) {
                Location to = new Location(world, motion.x, motion.y, motion.z);
                body.teleport(to);
                if (animal != null) animal.teleport(to);
                pose(step * STEP / 20.0, 0);
                jump = 2;
                return;
            }
            if (jump == 2) { body.setTeleportDuration(STEP + 1); jump = 0; }
            Location o = owner.getLocation();
            if (motion.lost() || Math.hypot(o.getX() - motion.x, o.getZ() - motion.z) > 14 || Math.abs(o.getY() - motion.y) > 10) {
                if (place(false)) { body.setTeleportDuration(0); jump = 1; return; }
                if (Math.hypot(o.getX() - motion.x, o.getZ() - motion.z) > 30) return; // waits there until the owner is near the ground again
            }
            if (!motion.step(o.getX(), o.getY(), o.getZ(), o.getY() + owner.getEyeHeight())) return;
            Location at = new Location(world, motion.x, motion.y, motion.z);
            body.teleport(at);
            if (animal != null && animal.isValid()) {
                at.setYaw((float) motion.yaw);
                at.setY(motion.y + model.hover());
                animal.teleport(at);
                animal.setRotation((float) motion.yaw, 0);
            }
        }

        boolean hovering() { return model.hover() > 0; }

        void pose(double t, int ticks) {
            motion.pose(t);
            for (int i = 0; i < parts.size(); i++) {
                Transformation next = new Transformation(motion.at[i], motion.turned[i], new Vector3f(model.scale()), new Quaternionf());
                if (same(sent[i], next)) continue;
                sent[i] = next;
                ItemDisplay d = parts.get(i);
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(ticks);
                d.setTransformation(next);
            }
        }

        private static boolean same(Transformation a, Transformation b) {
            if (a == null || a.getTranslation().distanceSquared(b.getTranslation()) >= 1e-6) return false;
            // Not Quaternionf.dot(): Paper builds come with different versions of JOML, and that method isn't the same in all of them
            Quaternionf p = a.getLeftRotation(), q = b.getLeftRotation();
            return Math.abs(p.x * q.x + p.y * q.y + p.z * q.z + p.w * q.w) > .999995f;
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
            Entity e = world.spawn(new Location(world, motion.x, motion.y + model.hover(), motion.z), type.getEntityClass(), CreatureSpawnEvent.SpawnReason.CUSTOM, n -> {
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
            if (!now.intact()) { now.place(true); now.spawn(); }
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
            if (pet.jump == 2) continue;
            if (!pet.motion.resting()) pet.pose(t, STEP + 1);
            else if (pet.hovering()) { if (step % 2 == 0) pet.pose(t, STEP * 2 + 1); }
            else if (step % 3 == 0) pet.pose(t, STEP * 3 + 1);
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
