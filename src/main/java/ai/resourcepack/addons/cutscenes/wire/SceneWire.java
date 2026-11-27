// GENERATED from Studio's description of this wire. Do not edit by hand.
package ai.resourcepack.addons.cutscenes.wire;

import java.util.List;
import java.util.Map;

/**
 * A cutscene as its file holds it, and what the editor is sent about the
 * place it plays in.
 *
 * <p><strong>Generated</strong> from Studio's description of this wire, the
 * same one Studio's cutscene editor is built from, so the two cannot
 * disagree about a field. Do not edit it by hand.
 *
 * <p>Times are ticks, except inside a {@link Pose} (seconds, as an
 * emote's keyframes are). Positions are blocks relative to the area's min
 * corner. Angles are Minecraft's.
 */
public final class SceneWire {

    private SceneWire() {
    }

    /** One cutscene, as its file holds it. */
    public static final class Scene {
        public int format;
        public String id;
        public String name;
        public Area area;
        public int length;
        public Settings settings;
        public List<Actor> actors;
        public List<Camera> cameras;
        public List<Shot> shots;
        public List<ScreenItem> screen;
        public List<SceneEvent> events;
        public List<Marker> markers;
    }

    public static final class Area {
        public String world;
        public int[] min;
        public int[] max;
    }

    public static final class Settings {
        public String skip;
        public String skipMode;
        public boolean hideOthers;
        public String end;
        public Placement endPosition;
        public boolean letterbox;
        public boolean freezeTime;
        public Integer time;
        public Placement anchor;
        public boolean anchorTurn;
        public After after;
        public Integer viewerSlots;
        public List<Trigger> triggers;
    }

    public static final class After {
        public String scene;
        public List<String> commands;
        public boolean always;
    }

    public static final class Trigger {
        public String kind;
        public Box region;
        public String value;
        public Integer cooldown;
        public String at;
        public boolean once;
        public String who;
        public Double radius;
        public String permission;
    }

    public static final class Box {
        public double[] min;
        public double[] max;
    }

    public static final class Placement {
        public double[] pos;
        public float yaw;
        public float pitch;
    }

    public static final class Actor {
        public String id;
        public String name;
        public String kind;
        public String ref;
        public Skin skin;
        public Integer slot;
        public String nameTag;
        public String audience;
        public int spawn;
        public Integer despawn;
        public Double scale;
        public boolean smooth;
        public boolean facePath;
        public List<Key> path;
        public Equipment equipment;
        public String stance;
        public String base;
        public boolean strideMatch;
        public boolean baby;
        public String variant;
        public boolean onFire;
        public boolean invisible;
        public boolean sounds;
        public String nameVisible;
        public String viewerFallback;
        public boolean viewerItems;
        public String gait;
        public List<Look> look;
        public List<Clip> clips;
    }

    public static final class Equipment {
        public String head;
        public String chest;
        public String legs;
        public String feet;
        public String mainHand;
        public String offHand;
    }

    public static final class Skin {
        public String player;
        public String png;
        public boolean slim;
    }

    public static final class Key {
        public int t;
        public double[] pos;
        public float yaw;
        public float pitch;
        public String ease;
    }

    public static final class Look {
        public int t;
        public String target;
        public Float yaw;
        public Float pitch;
    }

    public static final class Clip {
        public int t;
        public String kind;
        public String id;
        public Integer length;
        public Double speed;
        public Boolean loop;
        public Integer blend;
        public String hand;
        public Integer seat;
        public Double volume;
        public Double pitch;
        public Integer count;
        public Double spread;
        public double[] offset;
        public String text;
        public Pose pose;
    }

    public static final class Pose {
        public double length;
        public boolean loop;
        public Map<String, Map<String, List<Keyframe>>> animators;
        public Map<String, List<Keyframe>> root;
    }

    public static final class Keyframe {
        public double time;
        public float[] value;
        public String interpolation;
    }

    public static final class Camera {
        public String id;
        public String name;
        public boolean smooth;
        public List<Key> path;
        public List<CameraTarget> target;
        public List<Zoom> zoom;
        public List<Shake> shake;
    }

    public static final class CameraTarget {
        public int t;
        public String actor;
        public String mode;
        public double[] offset;
        public Double height;
        public Integer lag;
    }

    public static final class Zoom {
        public int t;
        public double value;
        public String ease;
    }

    public static final class Shake {
        public int t;
        public int length;
        public double strength;
    }

    public static final class Shot {
        public int t;
        public String camera;
        public Integer blend;
    }

    public static final class ScreenItem {
        public int t;
        public String kind;
        public String id;
        public Integer length;
        public Integer hold;
        public String text;
        public String subtitle;
        public String speaker;
        public String voice;
        public boolean typewriter;
        public boolean pause;
        public Map<String, String> values;
        public String color;
        public Map<String, Translation> translations;
    }

    public static final class Translation {
        public String text;
        public String subtitle;
        public String speaker;
    }

    public static final class SceneEvent {
        public int t;
        public String kind;
        public String id;
        public double[] pos;
        public Double volume;
        public Double pitch;
        public Integer count;
        public Double spread;
        public Double speed;
        public Integer length;
        public String text;
        public String value;
        public Float yaw;
        public String condition;
        public String then;
        public String orElse;
        public Integer level;
        public boolean breaks;
    }

    public static final class Marker {
        public int t;
        public String name;
    }

    /** The blocks of the area as they are now, for the editor to draw. */
    public static final class Snapshot {
        public int format;
        public int[] size;
        public int[] origin;
        public List<String> palette;
        public String blocks;
        public List<String> biomes;
        public String biomeCells;
        public List<BlockEntity> blockEntities;
        public List<Scenery> scenery;
        public String minecraftVersion;
        public int dayTime;
    }

    public static final class BlockEntity {
        public int[] pos;
        public List<String> lines;
        public String owner;
        public String item;
    }

    public static final class Scenery {
        public String kind;
        public String ref;
        public ItemLook item;
        public double[] pos;
        public float yaw;
        public float pitch;
        public Double scale;
        public String facing;
    }

    public static final class ItemLook {
        public String material;
        public String itemModel;
        public List<String> strings;
    }

    public static final class Catalogue {
        public List<CatalogueEmote> emotes;
        public List<CatalogueModel> models;
        public List<CatalogueEntry> vfx;
        public List<CatalogueSound> sounds;
        public List<CatalogueEntry> music;
        public List<CatalogueTransition> transitions;
        public List<CatalogueEntry> dialogs;
        public List<CatalogueEntry> huds;
        public List<CatalogueItem> items;
        public List<CataloguePlayer> players;
        public List<String> scenes;
        public SceneStats stats;
    }

    public static final class SceneStats {
        public int plays;
        public int finished;
        public int skipped;
        public int stopped;
        public int quit;
        public List<Integer> skipSeconds;
        public String since;
    }

    public static final class CatalogueEntry {
        public String id;
        public String name;
    }

    public static final class CatalogueEmote {
        public String id;
        public String name;
        public double length;
        public boolean loop;
        public Map<String, Map<String, List<Keyframe>>> animators;
        public Map<String, List<Keyframe>> root;
    }

    public static final class CatalogueModel {
        public String id;
        public String kind;
        public String name;
        public ItemLook look;
        public Double scale;
        public Double turn;
        public List<CatalogueAnimation> animations;
        public Map<String, String> states;
        public List<double[]> seats;
    }

    public static final class CatalogueAnimation {
        public String name;
        public double length;
        public boolean loop;
    }

    public static final class CatalogueSound {
        public String id;
        public String event;
        public double length;
    }

    public static final class CatalogueTransition {
        public String id;
        public String name;
        public int inTicks;
        public int holdTicks;
        public int outTicks;
    }

    public static final class CatalogueItem {
        public String id;
        public String name;
        public ItemLook look;
    }

    public static final class CataloguePlayer {
        public String name;
        public String uuid;
        public String skin;
        public boolean slim;
    }
}
