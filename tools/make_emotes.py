"""The addon's built-in emotes (content/cutscenes/emotes/cutscenes.json): the
gait cycles, the stances and a few gestures, as keyframes for RP Engine's
player rig, plus the two black PNGs the fade and letterbox glyphs draw with.

    python tools/make_emotes.py src/main/resources/content/cutscenes/emotes/cutscenes.json \
        src/main/resources/content/cutscenes/assets/textures/font

Rig frame: the figure faces -z, +X turns a limb forward, the root pivots at the
hip (12 px up). Studio's preview plays these from the catalogue the addon sends.
"""
import json, sys, struct, zlib, os

OUT = sys.argv[1]

def kf(times_vals, interp="smooth"):
    return [{"time": round(t, 4), "value": [round(v[0], 2), round(v[1], 2), round(v[2], 2)], "interpolation": interp}
            for t, v in times_vals]

def cycle(length, values):
    """values at fractions 0, 1/n, ... with the first repeated at the end, so the loop closes."""
    n = len(values)
    pts = [(length * i / n, values[i]) for i in range(n)]
    pts.append((length, values[0]))
    return kf(pts)

def x(a): return [a, 0, 0]

def gait(name, title, length, swing, arm_swing, lean, forearm, knee, bob):
    # Phases at 0, 1/4, 1/2, 3/4 of the cycle. Limbs: +X swings forward (rig frame, the figure faces -z).
    # Right leg forward at 0, back at 1/2; arms opposite. A lean is the root pitched forward (negative X)
    # with both thighs counter-rotated by the same angle so the feet stay under the body, and the head back.
    L = length
    animators = {
        "rightLeg": {"rotation": cycle(L, [x(swing + lean), x(lean), x(-swing + lean), x(lean)])},
        "leftLeg": {"rotation": cycle(L, [x(-swing + lean), x(lean), x(swing + lean), x(lean)])},
        # A knee bends (negative) while its leg swings through, from behind to in front.
        "rightShin": {"rotation": cycle(L, [x(-knee * 0.1), x(-knee * 0.25), x(-knee * 0.2), x(-knee)])},
        "leftShin": {"rotation": cycle(L, [x(-knee * 0.2), x(-knee), x(-knee * 0.1), x(-knee * 0.25)])},
        "rightArm": {"rotation": cycle(L, [[-arm_swing, 0, 4], [0, 0, 5], [arm_swing, 0, 4], [0, 0, 5]])},
        "leftArm": {"rotation": cycle(L, [[arm_swing, 0, -4], [0, 0, -5], [-arm_swing, 0, -4], [0, 0, -5]])},
        "rightForearm": {"rotation": cycle(L, [x(forearm * 0.7), x(forearm), x(forearm * 1.2), x(forearm)])},
        "leftForearm": {"rotation": cycle(L, [x(forearm * 1.2), x(forearm), x(forearm * 0.7), x(forearm)])},
        "head": {"rotation": cycle(L, [x(lean * 0.8 - 1), x(lean * 0.8), x(lean * 0.8 - 1), x(lean * 0.8)])},
    }
    root = {
        "rotation": cycle(L, [x(-lean), x(-lean), x(-lean), x(-lean)]),
        # Lowest with the feet apart, highest as they pass.
        "position": cycle(L, [[0, -bob, 0], [0, 0, 0], [0, -bob, 0], [0, 0, 0]]),
    }
    return {"name": title, "length": L, "loop": True, "animators": animators, "root": root}

E = {}
# Leaning angles are positive numbers here and applied as forward pitch.
E["cutscenes_idle"] = {
    "name": "Cutscenes - idle", "length": 3.0, "loop": True,
    "animators": {
        "head": {"rotation": cycle(3.0, [x(0), x(-2), x(-1), x(1)])},
        "body": {"rotation": cycle(3.0, [x(0), x(-1), x(0), x(-0.5)])},
        "rightArm": {"rotation": cycle(3.0, [[0, 0, 3], [1, 0, 5], [0, 0, 4], [-1, 0, 3]])},
        "leftArm": {"rotation": cycle(3.0, [[0, 0, -3], [1, 0, -5], [0, 0, -4], [-1, 0, -3]])},
        "rightForearm": {"rotation": cycle(3.0, [x(4), x(6), x(5), x(4)])},
        "leftForearm": {"rotation": cycle(3.0, [x(4), x(6), x(5), x(4)])},
    },
    "root": {"position": cycle(3.0, [[0, 0, 0], [0, 0.3, 0], [0, 0, 0], [0, -0.1, 0]])},
}
E["cutscenes_walk"] = gait("cutscenes_walk", "Cutscenes - walk", 1.0, 30, 30, 0, 12, 40, 0.5)
E["cutscenes_run"] = gait("cutscenes_run", "Cutscenes - run", 0.66, 50, 50, 8, 70, 85, 1.0)
E["cutscenes_sprint"] = gait("cutscenes_sprint", "Cutscenes - sprint", 0.5, 65, 65, 18, 85, 105, 1.5)
for k in ("cutscenes_walk", "cutscenes_run", "cutscenes_sprint"):
    E[k]["name"] = {"cutscenes_walk": "Cutscenes - walk", "cutscenes_run": "Cutscenes - run", "cutscenes_sprint": "Cutscenes - sprint"}[k]

def once(points):
    return kf(points)

# Wave: the right arm up and out to the side (+Z is outward on the right arm), the hand waving from the elbow.
E["cutscenes_wave"] = {
    "name": "Cutscenes - wave", "length": 1.6, "loop": False,
    "animators": {
        "rightArm": {"rotation": once([(0, [0, 0, 0]), (0.25, [0, 0, 150]), (1.3, [0, 0, 150]), (1.6, [0, 0, 0])])},
        "rightForearm": {"rotation": once([(0, x(0)), (0.25, [0, 0, 20]), (0.45, [0, 0, -20]), (0.65, [0, 0, 20]),
                                           (0.85, [0, 0, -20]), (1.05, [0, 0, 20]), (1.3, [0, 0, 0]), (1.6, x(0))])},
        "head": {"rotation": once([(0, x(0)), (0.3, [2, -6, 0]), (1.3, [2, -6, 0]), (1.6, x(0))])},
    },
}
# Talk: a head bob and hands that gesture in front.
E["cutscenes_talk"] = {
    "name": "Cutscenes - talk", "length": 2.0, "loop": True,
    "animators": {
        "head": {"rotation": cycle(2.0, [x(0), x(-4), [1, 3, 0], x(-3), [0, -3, 0], x(-2), x(1), x(-3)])},
        "rightArm": {"rotation": cycle(2.0, [[18, 0, 6], [30, 0, 10], [24, 0, 4], [34, 0, 12]])},
        "rightForearm": {"rotation": cycle(2.0, [x(45), x(60), x(40), x(55)])},
        "leftArm": {"rotation": cycle(2.0, [[10, 0, -5], [8, 0, -6], [16, 0, -8], [10, 0, -5]])},
        "leftForearm": {"rotation": cycle(2.0, [x(25), x(20), x(35), x(25)])},
    },
}
# Sit: thighs forward, shins hanging; the hip stays where it stands, a chair's height.
E["cutscenes_sit"] = {
    "name": "Cutscenes - sit", "length": 2.0, "loop": True,
    "animators": {
        "rightLeg": {"rotation": cycle(2.0, [[90, 0, 4], [90, 0, 4]])},
        "leftLeg": {"rotation": cycle(2.0, [[90, 0, -4], [90, 0, -4]])},
        "rightShin": {"rotation": cycle(2.0, [x(-90), x(-90)])},
        "leftShin": {"rotation": cycle(2.0, [x(-90), x(-90)])},
        "rightArm": {"rotation": cycle(2.0, [[30, 0, 4], [31, 0, 4]])},
        "leftArm": {"rotation": cycle(2.0, [[30, 0, -4], [31, 0, -4]])},
        "rightForearm": {"rotation": cycle(2.0, [x(30), x(31)])},
        "leftForearm": {"rotation": cycle(2.0, [x(30), x(31)])},
        "head": {"rotation": cycle(2.0, [x(0), x(-2)])},
    },
}
# Sneaking, as the game draws it: hips a little down, pitched forward from the
# hip with the thighs counter-turned so the feet stay under, knees bent, head up.
E["cutscenes_sneak"] = {
    "name": "Cutscenes - sneak", "length": 2.0, "loop": True,
    "animators": {
        "rightLeg": {"rotation": cycle(2.0, [x(34), x(35)])},
        "leftLeg": {"rotation": cycle(2.0, [x(30), x(31)])},
        "rightShin": {"rotation": cycle(2.0, [x(-16), x(-17)])},
        "leftShin": {"rotation": cycle(2.0, [x(-12), x(-13)])},
        "rightArm": {"rotation": cycle(2.0, [[6, 0, 6], [7, 0, 6]])},
        "leftArm": {"rotation": cycle(2.0, [[6, 0, -6], [7, 0, -6]])},
        "rightForearm": {"rotation": cycle(2.0, [x(12), x(13)])},
        "leftForearm": {"rotation": cycle(2.0, [x(12), x(13)])},
        "head": {"rotation": cycle(2.0, [x(22), x(21)])},
    },
    "root": {
        "rotation": cycle(2.0, [x(-28), x(-28)]),
        "position": cycle(2.0, [[0, -3, 0], [0, -3, 0]]),
    },
}
# Lying on its back where its path is: turned back a quarter about the hip and
# lowered onto the ground (hips 2 px up, half the body's depth), breathing.
E["cutscenes_sleep"] = {
    "name": "Cutscenes - sleep", "length": 4.0, "loop": True,
    "animators": {
        "body": {"rotation": cycle(4.0, [x(0), x(-1)])},
        "rightArm": {"rotation": cycle(4.0, [[0, 0, 3], [-1, 0, 3]])},
        "leftArm": {"rotation": cycle(4.0, [[0, 0, -3], [-1, 0, -3]])},
        "head": {"rotation": cycle(4.0, [[0, 6, 0], [-1, 6, 0]])},
    },
    "root": {
        "rotation": cycle(4.0, [x(90), x(90)]),
        "position": cycle(4.0, [[0, -10, 0], [0, -10, 0]]),
    },
}
E["cutscenes_point"] = {
    "name": "Cutscenes - point", "length": 1.5, "loop": False,
    "animators": {
        "rightArm": {"rotation": once([(0, x(0)), (0.25, [90, 0, -4]), (1.2, [90, 0, -4]), (1.5, x(0))])},
        "head": {"rotation": once([(0, x(0)), (0.25, [-2, 4, 0]), (1.2, [-2, 4, 0]), (1.5, x(0))])},
    },
}
E["cutscenes_nod"] = {
    "name": "Cutscenes - nod", "length": 1.0, "loop": False,
    "animators": {"head": {"rotation": once([(0, x(0)), (0.2, x(-20)), (0.45, x(2)), (0.65, x(-15)), (1.0, x(0))])}},
}
# Bow: the root pitched forward with the thighs counter-rotated (feet stay put), the arms hanging plumb.
E["cutscenes_bow"] = {
    "name": "Cutscenes - bow", "length": 2.0, "loop": False,
    "animators": {
        "rightLeg": {"rotation": once([(0, x(0)), (0.5, x(40)), (1.4, x(40)), (2.0, x(0))])},
        "leftLeg": {"rotation": once([(0, x(0)), (0.5, x(40)), (1.4, x(40)), (2.0, x(0))])},
        "rightArm": {"rotation": once([(0, x(0)), (0.5, x(40)), (1.4, x(40)), (2.0, x(0))])},
        "leftArm": {"rotation": once([(0, x(0)), (0.5, x(40)), (1.4, x(40)), (2.0, x(0))])},
    },
    "root": {"rotation": once([(0, x(0)), (0.5, x(-40)), (1.4, x(-40)), (2.0, x(0))])},
}
E["cutscenes_cheer"] = {
    "name": "Cutscenes - cheer", "length": 1.2, "loop": True,
    "animators": {
        "rightArm": {"rotation": cycle(1.2, [[0, 0, 155], [0, 0, 170], [0, 0, 150], [0, 0, 168]])},
        "leftArm": {"rotation": cycle(1.2, [[0, 0, -155], [0, 0, -170], [0, 0, -150], [0, 0, -168]])},
        "rightForearm": {"rotation": cycle(1.2, [x(10), x(30), x(10), x(30)])},
        "leftForearm": {"rotation": cycle(1.2, [x(30), x(10), x(30), x(10)])},
        "head": {"rotation": cycle(1.2, [x(8), x(14), x(8), x(14)])},
    },
    "root": {"position": cycle(1.2, [[0, 0, 0], [0, 2, 0], [0, 0, 0], [0, 2, 0]])},
}
# Attack: wind up over the shoulder, strike down and across, recover.
E["cutscenes_attack"] = {
    "name": "Cutscenes - attack", "length": 0.6, "loop": False,
    "animators": {
        "rightArm": {"rotation": once([(0, x(10)), (0.15, [160, 0, 10]), (0.3, [40, 0, -20]), (0.6, x(10))])},
        "rightForearm": {"rotation": once([(0, x(20)), (0.15, x(30)), (0.3, x(5)), (0.6, x(20))])},
        "leftArm": {"rotation": once([(0, x(0)), (0.15, x(-20)), (0.3, x(25)), (0.6, x(0))])},
    },
    "root": {"rotation": once([(0, x(0)), (0.15, [0, 15, 0]), (0.3, [-6, -15, 0]), (0.6, x(0))])},
}
E["cutscenes_jump"] = {
    "name": "Cutscenes - jump", "length": 0.8, "loop": False,
    "animators": {
        "rightLeg": {"rotation": once([(0, x(0)), (0.1, x(35)), (0.3, x(-5)), (0.45, x(20)), (0.62, x(30)), (0.8, x(0))])},
        "leftLeg": {"rotation": once([(0, x(0)), (0.1, x(35)), (0.3, x(-5)), (0.45, x(20)), (0.62, x(30)), (0.8, x(0))])},
        "rightShin": {"rotation": once([(0, x(0)), (0.1, x(-70)), (0.3, x(-5)), (0.45, x(-40)), (0.62, x(-60)), (0.8, x(0))])},
        "leftShin": {"rotation": once([(0, x(0)), (0.1, x(-70)), (0.3, x(-5)), (0.45, x(-40)), (0.62, x(-60)), (0.8, x(0))])},
        "rightArm": {"rotation": once([(0, x(0)), (0.1, x(-35)), (0.3, [70, 0, 10]), (0.62, x(20)), (0.8, x(0))])},
        "leftArm": {"rotation": once([(0, x(0)), (0.1, x(-35)), (0.3, [70, 0, -10]), (0.62, x(20)), (0.8, x(0))])},
    },
    "root": {
        "rotation": once([(0, x(0)), (0.1, x(-20)), (0.3, x(0)), (0.62, x(-15)), (0.8, x(0))]),
        "position": once([(0, [0, 0, 0]), (0.1, [0, -4, 0]), (0.35, [0, 12, 0]), (0.6, [0, 0, 0]), (0.68, [0, -3, 0]), (0.8, [0, 0, 0])]),
    },
}
# The thighs of a leaned bow are counter-rotated; the root rotation pivots at the hip.

for _e in E.values():
    _e.pop("name", None)

with open(OUT, "w", newline="\n") as f:
    json.dump(E, f, indent=1)
    f.write("\n")

# Solid black PNGs for the fade and letterbox glyphs.
def png(path, w, h):
    raw = b"".join(b"\x00" + b"\x00\x00\x00\xff" * w for _ in range(h))
    def chunk(t, d):
        c = struct.pack(">I", len(d)) + t + d
        return c + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) \
        + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(data)

fontdir = sys.argv[2]
os.makedirs(fontdir, exist_ok=True)
png(os.path.join(fontdir, "cutscenes_black.png"), 64, 16)
png(os.path.join(fontdir, "cutscenes_bar.png"), 1024, 16)
print("ok", len(E))
