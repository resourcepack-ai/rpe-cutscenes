package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.text.Text;
import ai.resourcepack.addons.cutscenes.util.Looks;
import ai.resourcepack.addons.cutscenes.util.MobLooks;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Actor;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Clip;
import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.EntityInfo;
import ai.resourcepack.engine.api.ItemOptions;
import ai.resourcepack.engine.api.Keyframe;
import ai.resourcepack.engine.api.MobState;
import ai.resourcepack.engine.api.Puppet;
import ai.resourcepack.engine.api.PuppetAnimation;
import ai.resourcepack.engine.api.PuppetOptions;
import ai.resourcepack.engine.api.VehicleInfo;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Breedable;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Fox;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sittable;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The actors of one run, each standing up as what its kind says:
 *
 * <ul>
 *   <li>{@code npc}, {@code viewer}: an RP Engine puppet, shown to the audience
 *       only, posed by {@link ActorClock} (its clip, else its gait), its head
 *       turned by the look track, things in its hands, a name over it.</li>
 *   <li>{@code mob}, {@code model}, {@code vehicle}, {@code item}: an invisible
 *       item display hidden from everybody else, wearing the model through
 *       {@code Models.bind(host, model, scale, audience)} and moved with
 *       {@code Models.move}, so the parts glide with it; animations through
 *       {@code Models.animate}. An item is the display showing the item.</li>
 *   <li>{@code vanilla}: a real entity of that type with its AI off, silent,
 *       invulnerable, never saved, shown to the audience only and teleported
 *       every tick (its legs walk because it moves).</li>
 * </ul>
 */
final class Cast {

    /** What a member needs from its run. */
    interface Context {
        CutscenesPlugin plugin();

        SceneWire.Scene scene();

        World world();

        /** Scene coordinates (blocks from the area's min corner) to a world location. */
        Location at(double[] pos, double yaw, double pitch);

        List<Player> viewers();

        /** Who sees an actor: the run's viewers, or null for everybody. */
        List<Player> audience(Actor actor);

        /** The viewer in a viewer slot, or null. */
        Player viewerInSlot(int slot);

        ActorClock.Lengths lengths();

        /** A vehicle actor's seat, blocks from its origin (x right, y up, z forward), or null. */
        double[] seat(Actor vehicle, int index);
    }

    private Cast() {
    }

    static Member of(Context ctx, Actor actor) {
        String kind = actor.kind == null ? "" : actor.kind;
        return switch (kind) {
            case "npc", "viewer" -> new Figure(ctx, actor);
            case "vanilla" -> new Vanilla(ctx, actor);
            case "mob", "model", "vehicle", "item" -> new Hosted(ctx, actor);
            default -> null;
        };
    }

    /** Where an actor is at {@code t}: on its vehicle's seat while it rides, else on its path. */
    static Sampler.Pose pose(Context ctx, Actor actor, double t) {
        Clip ride = ActorClock.latestOf(actor, "ride", null, t);
        if (ride != null && ride.id != null && !ride.id.isEmpty()) {
            Actor vehicle = Sampler.actor(ctx.scene(), ride.id);
            if (vehicle != null && vehicle != actor) {
                Sampler.Pose v = Sampler.actorPose(vehicle, t);
                if (v != null) {
                    double scale = vehicle.scale != null && vehicle.scale > 0 ? vehicle.scale : 1;
                    return ActorClock.seatPose(v, ctx.seat(vehicle, ride.seat == null ? 0 : ride.seat), scale);
                }
            }
        }
        return Sampler.actorPose(actor, t);
    }

    /** One actor standing in a run. */
    abstract static class Member {
        final Context ctx;
        final Actor actor;
        final RPEnginePlugin engine;
        boolean failed;

        Member(Context ctx, Actor actor) {
            this.ctx = ctx;
            this.actor = actor;
            this.engine = ctx.plugin().engine();
        }

        /** Brings it to tick {@code t}. {@code jumped}: the clock moved by more than a tick, so nothing continues. */
        final void update(int t, boolean jumped) {
            boolean present = Sampler.actorPresent(actor, t);
            Sampler.Pose pose = present ? pose(ctx, actor, t) : null;
            if (pose == null) {
                if (spawned()) despawn();
                return;
            }
            Location at = ctx.at(pose.pos(), pose.yaw(), pose.pitch());
            boolean fresh = false;
            if (!spawned()) {
                if (failed) return;
                if (!spawn(at)) {
                    failed = true;
                    return;
                }
                fresh = true;
            }
            tick(t, at, fresh || jumped);
        }

        abstract boolean spawned();

        abstract boolean spawn(Location at);

        abstract void tick(int t, Location at, boolean fresh);

        abstract void despawn();

        /** An entity sounds and effects can follow, or null. */
        abstract Entity entity();

        /** Where it stands now, or null when it is not in the scene. */
        abstract Location location();
    }

    // ------------------------------------------------------------------ puppets

    static final class Figure extends Member {
        private Puppet puppet;
        private ActorClock.Showing showing;
        private Float lookYaw;
        private Float lookPitch;
        private Clip mainHand;
        private Clip offHand;
        private String name;
        private boolean firstName = true;
        /** The player whose body a viewer actor is, for viewerItems; null for an NPC or a stand-in. */
        private Player viewer;

        Figure(Context ctx, Actor actor) {
            super(ctx, actor);
        }

        @Override
        boolean spawned() {
            return puppet != null && puppet.isValid();
        }

        @Override
        boolean spawn(Location at) {
            if (!engine.puppets().available()) {
                ctx.plugin().getLogger().warning("Actor " + actor.id + " is a player figure, and RP Engine cannot stand puppets"
                        + " up here (it needs Minecraft 1.21.4+ with emotes.rigs on).");
                return false;
            }
            String skin;
            viewer = null;
            if ("viewer".equals(actor.kind)) {
                Player who = ctx.viewerInSlot(actor.slot == null ? 0 : actor.slot);
                if (who != null) {
                    skin = engine.puppets().skinOf(who.getUniqueId());
                    viewer = who;
                } else if ("stand_in".equals(actor.viewerFallback)) {
                    skin = ctx.plugin().skins().keyFor(ctx.scene(), actor); // played by a stand-in
                } else {
                    return false; // a slot nobody fills: watched without a body
                }
            } else {
                skin = ctx.plugin().skins().keyFor(ctx.scene(), actor);
            }
            List<Player> audience = ctx.audience(actor);
            PuppetOptions.Builder b = PuppetOptions.builder().skin(skin).audience(audience);
            if (actor.skin != null && actor.skin.slim) b.slim(true);
            String tag = nameShown(actor, 0);
            if (tag != null) b.name(Text.colour(tag));
            Optional<Puppet> made = engine.puppets().spawn(at, b.build());
            if (made.isEmpty()) return false;
            puppet = made.get();
            showing = null;
            mainHand = null;
            offHand = null;
            lookYaw = null;
            lookPitch = null;
            firstName = true;
            return true;
        }

        @Override
        void tick(int t, Location at, boolean fresh) {
            puppet.move(at, fresh ? 0 : 2);
            ActorClock.Showing now = ActorClock.figureAt(actor, t, ctx.lengths());
            boolean change = fresh || (now == null ? showing != null : !now.sameAs(showing));
            if (change) play(now);
            else if (now != null && now.gait() && actor.strideMatch) puppet.seek(now.seconds()); // the cycle keeps pace with its feet
            showing = now;

            Sampler.Angles look = Sampler.headLook(ctx.scene(), actor, t);
            Float y = look == null ? null : (float) look.yaw();
            Float p = look == null ? null : (float) look.pitch();
            if (fresh || differs(y, lookYaw) || differs(p, lookPitch)) {
                puppet.look(y, p);
                lookYaw = y;
                lookPitch = p;
            }

            Clip main = ActorClock.latestOf(actor, "hold", "main", t);
            if (fresh || main != mainHand) {
                puppet.hold(false, main != null ? held(main) : standing(false));
                mainHand = main;
            }
            Clip off = ActorClock.latestOf(actor, "hold", "off", t);
            if (fresh || off != offHand) {
                puppet.hold(true, off != null ? held(off) : standing(true));
                offHand = off;
            }

            String n = nameShown(actor, t);
            if (firstName || !Objects.equals(n, name)) {
                puppet.name(n == null ? null : Text.colour(n));
                name = n;
                firstName = false;
            }
            boolean glow = ActorClock.latestOf(actor, "glow", null, t) != null;
            if (fresh || puppetGlow == null || puppetGlow != glow) {
                puppet.glow(glow);
                puppetGlow = glow;
            }
        }

        private Boolean puppetGlow;

        private void play(ActorClock.Showing now) {
            if (now == null) {
                puppet.rest(Gait.DEFAULT_BLEND);
                return;
            }
            int blend = now.clip() != null && now.clip().blend != null ? Math.max(0, now.clip().blend) : Gait.DEFAULT_BLEND;
            if (now.emote() != null) {
                if (!puppet.play(now.emote(), now.seconds(), now.speed(), now.loop(), blend)) puppet.rest(blend);
            } else if (now.clip() != null && now.clip().pose != null) {
                puppet.play(animation(now.clip().pose, now.loop()), now.seconds(), now.speed(), blend);
            }
        }

        private ItemStack held(Clip c) {
            if (c == null || c.id == null || c.id.isBlank()) return null;
            return Looks.stack(engine, c.id).orElse(null);
        }

        /** What a hand holds with no hold clip: the viewer's own item (viewerItems), else its equipment's. */
        private ItemStack standing(boolean off) {
            if (actor.viewerItems && viewer != null && viewer.isOnline()) {
                ItemStack own = off ? viewer.getInventory().getItemInOffHand() : viewer.getInventory().getItemInMainHand();
                if (!own.getType().isAir()) return own.clone();
            }
            return equipped(engine, actor, off ? "offHand" : "mainHand");
        }

        private static boolean differs(Float a, Float b) {
            if (a == null || b == null) return a != b;
            return Math.abs(a - b) > 0.05f;
        }

        @Override
        void despawn() {
            if (puppet != null) puppet.remove();
            puppet = null;
            showing = null;
        }

        @Override
        Entity entity() {
            // The body: VFX and sounds follow it (RP Engine 0.2.92's Puppet.anchor).
            return spawned() ? puppet.anchor().orElse(null) : null;
        }

        @Override
        Location location() {
            return spawned() ? puppet.location() : null;
        }
    }

    /** The name over an actor at {@code t}, or null when it has none or it is never shown. */
    static String nameShown(Actor actor, double t) {
        return "never".equals(actor.nameVisible) ? null : ActorClock.nameAt(actor, t);
    }

    /** One slot of an actor's equipment as an item, or null. */
    static ItemStack equipped(RPEnginePlugin engine, Actor actor, String slot) {
        SceneWire.Equipment e = actor.equipment;
        if (e == null) return null;
        String id = switch (slot) {
            case "head" -> e.head;
            case "chest" -> e.chest;
            case "legs" -> e.legs;
            case "feet" -> e.feet;
            case "mainHand" -> e.mainHand;
            case "offHand" -> e.offHand;
            default -> null;
        };
        if (id == null || id.isBlank()) return null;
        return Looks.stack(engine, id.trim()).orElse(null);
    }

    /** A pose clip's keyframes as RP Engine's: the same shape, the engine's class. */
    static PuppetAnimation animation(SceneWire.Pose pose, boolean loop) {
        Map<String, Map<String, List<Keyframe>>> bones = new LinkedHashMap<>();
        if (pose.animators != null) {
            for (Map.Entry<String, Map<String, List<SceneWire.Keyframe>>> bone : pose.animators.entrySet()) {
                Map<String, List<Keyframe>> channels = new LinkedHashMap<>();
                if (bone.getValue() != null) {
                    for (Map.Entry<String, List<SceneWire.Keyframe>> ch : bone.getValue().entrySet()) {
                        channels.put(ch.getKey(), frames(ch.getValue()));
                    }
                }
                bones.put(bone.getKey(), channels);
            }
        }
        Map<String, List<Keyframe>> root = null;
        if (pose.root != null) {
            root = new LinkedHashMap<>();
            for (Map.Entry<String, List<SceneWire.Keyframe>> ch : pose.root.entrySet()) root.put(ch.getKey(), frames(ch.getValue()));
        }
        return new PuppetAnimation(bones, root, pose.length, loop);
    }

    private static List<Keyframe> frames(List<SceneWire.Keyframe> in) {
        List<Keyframe> out = new ArrayList<>();
        if (in == null) return out;
        for (SceneWire.Keyframe k : in) {
            if (k == null || k.value == null || k.value.length < 3) continue;
            out.add(new Keyframe(k.time, k.value.clone(), k.interpolation));
        }
        return out;
    }

    // ------------------------------------------------------------------ models on a host

    static final class Hosted extends Member {
        private ItemDisplay host;
        private boolean bound;
        private float turn;
        private EntityInfo mob;
        private Clip animation;
        private Boolean glowing;

        Hosted(Context ctx, Actor actor) {
            super(ctx, actor);
        }

        @Override
        boolean spawned() {
            return host != null && host.isValid();
        }

        private float scale() {
            return actor.scale != null && actor.scale > 0 ? actor.scale.floatValue() : 1f;
        }

        @Override
        boolean spawn(Location at) {
            List<Player> audience = ctx.audience(actor);
            Location placed = turned(at);
            host = Stage.display(ctx.plugin(), placed, audience);
            bound = false;
            animation = null;
            glowing = null;
            String ref = actor.ref == null ? "" : actor.ref.trim();
            switch (actor.kind) {
                case "model" -> {
                    Optional<ContentId> id = ref.contains(":") ? ContentId.parse(ref) : ContentId.of("studio", ref.toLowerCase(Locale.ROOT));
                    if (id.isPresent()) bound = engine.models().bind(host, id.get(), scale(), audience);
                    if (!bound && !ref.contains(":")) {
                        // A Studio model with no item behind it: drawn still, as its own item.
                        engine.models().itemFor(ref, ItemOptions.defaults()).ifPresent(this::show);
                    }
                }
                case "mob" -> {
                    mob = ContentId.parse(ref).flatMap(id -> engine.mobs().info(id)).orElse(null);
                    if (mob != null) {
                        turn = mob.turn();
                        float k = scale() * (mob.scale() > 0 ? mob.scale() : 1f);
                        if (mob.model().isPresent()) bound = engine.models().bind(host, mob.model().get(), k, audience);
                        else mob.carrier().ifPresent(c -> show(Looks.carrier(c), k));
                    }
                }
                case "vehicle" -> {
                    VehicleInfo v = ContentId.parse(ref).flatMap(id -> engine.vehicles().info(id)).orElse(null);
                    if (v != null) {
                        float k = scale() * (float) (v.scale() > 0 ? v.scale() : 1);
                        if (v.model().isPresent()) bound = engine.models().bind(host, v.model().get(), k, audience);
                        else v.carrier().ifPresent(c -> show(Looks.carrier(c), k));
                    }
                }
                case "item" -> Looks.stack(engine, ref).ifPresent(this::show);
                default -> {
                }
            }
            if (!bound && host.getItemStack().getType().isAir()) {
                ctx.plugin().getLogger().warning("Actor " + actor.id + ": nothing on this server draws " + actor.kind + " '" + ref + "'.");
            }
            return true;
        }

        private void show(ItemStack stack) {
            show(stack, scale());
        }

        private void show(ItemStack stack, float k) {
            host.setItemStack(stack);
            Transformation t = host.getTransformation();
            host.setTransformation(new Transformation(t.getTranslation(), t.getLeftRotation(), new Vector3f(k, k, k), t.getRightRotation()));
        }

        private Location turned(Location at) {
            Location l = at.clone();
            l.setYaw(at.getYaw() + turn);
            if (!"item".equals(actor.kind)) l.setPitch(0);
            return l;
        }

        @Override
        void tick(int t, Location at, boolean fresh) {
            Location to = turned(at);
            if (fresh) {
                Stage.glide(host, 0);
                engine.models().move(host, to, 0);
                Stage.glide(host, 2);
            } else {
                engine.models().move(host, to, 2);
            }
            if (bound) {
                Clip a = ActorClock.animationAt(actor, t);
                if (fresh || a != animation) {
                    String name = animationName(a);
                    if (name == null) engine.models().stopAnimating(host);
                    else {
                        engine.models().animate(host, name);
                        // After a jump, land inside the clip rather than at its start.
                        if (fresh && a != null && t > a.t) {
                            engine.models().seek(host, (t - a.t) / 20.0 * (a.speed == null ? 1 : a.speed));
                        }
                    }
                    animation = a;
                }
            }
            Clip glow = ActorClock.latestOf(actor, "glow", null, t);
            boolean on = glow != null;
            if (glowing == null || glowing != on) {
                host.setGlowing(on);
                glowing = on;
            }
        }

        private String animationName(Clip a) {
            // Nothing playing: the actor's base loop, if it has one.
            if (a == null) return actor.base == null || actor.base.isBlank() ? null : actor.base;
            if (a.id == null || a.id.isEmpty()) return null;
            if ("state".equals(a.kind) && mob != null) {
                try {
                    return mob.animations().get(MobState.valueOf(a.id.toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException e) {
                    return null;
                }
            }
            return a.id;
        }

        @Override
        void despawn() {
            if (host != null) {
                if (bound) engine.models().unbind(host);
                host.remove();
            }
            host = null;
        }

        @Override
        Entity entity() {
            return spawned() ? host : null;
        }

        @Override
        Location location() {
            return spawned() ? host.getLocation() : null;
        }
    }

    // ------------------------------------------------------------------ real mobs

    static final class Vanilla extends Member {
        private Entity entity;
        private Clip mainHand;
        private Clip offHand;
        private String name;
        private Boolean glowing;
        private Boolean resting;

        Vanilla(Context ctx, Actor actor) {
            super(ctx, actor);
        }

        @Override
        boolean spawned() {
            return entity != null && entity.isValid();
        }

        @Override
        boolean spawn(Location at) {
            NamespacedKey key = Looks.key(actor.ref == null ? "" : (actor.ref.contains(":") ? actor.ref : "minecraft:" + actor.ref));
            EntityType type = key == null ? null : Registry.ENTITY_TYPE.get(key);
            if (type == null || !type.isSpawnable() || type.getEntityClass() == null || type == EntityType.PLAYER) {
                ctx.plugin().getLogger().warning("Actor " + actor.id + ": '" + actor.ref + "' is not an entity this server can spawn.");
                return false;
            }
            List<Player> audience = ctx.audience(actor);
            @SuppressWarnings("unchecked")
            Class<Entity> cls = (Class<Entity>) type.getEntityClass();
            entity = at.getWorld().spawn(at, cls, e -> {
                e.setPersistent(false);
                e.addScoreboardTag(Stage.TAG);
                e.setSilent(!actor.sounds);
                e.setInvulnerable(true);
                e.setGravity(false);
                if (audience != null) e.setVisibleByDefault(false);
                if (actor.onFire) e.setVisualFire(true);
                if (e instanceof LivingEntity living) {
                    living.setAI(false);
                    living.setRemoveWhenFarAway(false);
                    living.setCollidable(false);
                    living.setCanPickupItems(false);
                    if (actor.invisible) living.setInvisible(true);
                    wear(living);
                }
                if (e instanceof Mob m) m.setTarget(null);
                if (actor.baby && e instanceof Ageable a) {
                    a.setBaby();
                    if (e instanceof Breedable b) b.setAgeLock(true);
                }
                MobLooks.apply(e, actor.variant, ctx.plugin().getLogger(), actor.id);
            });
            if (audience != null) {
                for (Player p : audience) p.showEntity(ctx.plugin(), entity);
            }
            mainHand = null;
            offHand = null;
            name = null;
            glowing = null;
            resting = null;
            return true;
        }

        /** Its armour slots from the scene's equipment (hands are set each tick, under hold clips). */
        private void wear(LivingEntity living) {
            EntityEquipment eq = living.getEquipment();
            if (eq == null || actor.equipment == null) return;
            eq.setHelmet(equipped(engine, actor, "head"));
            eq.setChestplate(equipped(engine, actor, "chest"));
            eq.setLeggings(equipped(engine, actor, "legs"));
            eq.setBoots(equipped(engine, actor, "feet"));
        }

        @Override
        void tick(int t, Location at, boolean fresh) {
            Stage.move(entity, at);
            for (Clip c : startingNow(t)) {
                if (!(entity instanceof LivingEntity living)) break;
                if ("swing".equals(c.kind)) {
                    if ("off".equals(c.hand)) living.swingOffHand();
                    else living.swingMainHand();
                } else if ("hurt".equals(c.kind)) {
                    try {
                        living.playHurtAnimation(at.getYaw());
                    } catch (NoSuchMethodError ignored) {
                        // Older than 1.20.1.
                    }
                }
            }
            if (entity instanceof LivingEntity living && living.getEquipment() != null) {
                EntityEquipment eq = living.getEquipment();
                Clip main = ActorClock.latestOf(actor, "hold", "main", t);
                if (fresh || main != mainHand) {
                    eq.setItemInMainHand(main != null ? held(main) : equipped(engine, actor, "mainHand"));
                    mainHand = main;
                }
                Clip off = ActorClock.latestOf(actor, "hold", "off", t);
                if (fresh || off != offHand) {
                    eq.setItemInOffHand(off != null ? held(off) : equipped(engine, actor, "offHand"));
                    offHand = off;
                }
            }
            String n = ActorClock.nameAt(actor, t);
            if (fresh || !Objects.equals(n, name)) {
                entity.setCustomName(n == null ? null : Text.colour(n));
                entity.setCustomNameVisible(n != null && !"never".equals(actor.nameVisible));
                name = n;
            }
            // A stance holds while it stands still: a sitting wolf stands to walk.
            if (actor.stance != null) {
                boolean still = Sampler.pathSpeed(actor.path, t, actor.smooth) < Gait.WALK;
                if (resting == null || resting != still) {
                    if (entity instanceof Fox f) {
                        f.setSitting(still && "sit".equals(actor.stance));
                        f.setSleeping(still && "sleep".equals(actor.stance));
                    } else if (entity instanceof Sittable s) {
                        s.setSitting(still && "sit".equals(actor.stance));
                    }
                    resting = still;
                }
            }
            boolean on = ActorClock.latestOf(actor, "glow", null, t) != null;
            if (glowing == null || glowing != on) {
                entity.setGlowing(on);
                glowing = on;
            }
        }

        private List<Clip> startingNow(int t) {
            List<Clip> out = new ArrayList<>();
            if (actor.clips == null) return out;
            for (Clip c : actor.clips) {
                if (c != null && c.t == t) out.add(c);
            }
            return out;
        }

        private ItemStack held(Clip c) {
            if (c == null || c.id == null || c.id.isBlank()) return null;
            return Looks.stack(engine, c.id).orElse(null);
        }

        @Override
        void despawn() {
            if (entity != null) entity.remove();
            entity = null;
        }

        @Override
        Entity entity() {
            return spawned() ? entity : null;
        }

        @Override
        Location location() {
            return spawned() ? entity.getLocation() : null;
        }
    }
}
