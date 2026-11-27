# RPE Cutscenes API

For plugin developers. `softdepend: [RPECutscenes]` (or `depend`) in your
`plugin.yml`, compile against the addon's jar, and use only
`ai.resourcepack.addons.cutscenes.api` and the scene classes in
`ai.resourcepack.addons.cutscenes.wire.SceneWire`.

## Getting in

```java
Cutscenes cutscenes = Cutscenes.get().orElseThrow();   // or the ServicesManager
cutscenes.ids();                                       // every scene id, sorted
cutscenes.scene("intro");                              // Optional<SceneWire.Scene>
cutscenes.play("intro", List.of(player))               // Optional<CutsceneRun>
        .ifPresent(run -> getLogger().info("playing for " + run.viewers()));
cutscenes.play("boss_intro", viewers, boss.getLocation()); // a portable scene, at a place
cutscenes.runOf(player);                               // the run they are watching
cutscenes.runs();                                      // every run playing
```

`play` takes everyone in the list into one run, together. A player already
watching a scene leaves it first. It answers empty when there is no such scene,
its world is not loaded, nobody is left to watch, or a `CutsceneStartEvent`
listener cancelled it. Main thread.

`play(id, viewers, location)` plays a **portable** scene (one with
`settings.anchor`, set in the editor's "Play it anywhere") at a place: its
anchor lands on the location, in its world, and with `anchorTurn` the scene
turns to the location's yaw. A null location plays it in its own area; a scene
without an anchor answers empty.

The scene object is the one that plays: read it, do not change it. Its shape
is the scene file's (`scenes/<id>.json`), documented field by field in
`SceneWire`.

## A run

```java
run.tick();          // ticks since it started
run.paused();        // waiting on a dialog
run.seek(200);       // move the clock (moments in between are skipped)
run.jump("ending");  // move to a marker, and un-pause
run.stop();          // end it now, for everybody in it
run.ended();
```

Where everything stands is worked out from the clock alone, so a seek lands on
the right pose; a sound, a command or a title between the old tick and the new
one does not fire.

## Events

| Event | When |
|---|---|
| `CutsceneStartEvent` | A scene is about to play. `scene()`, `viewers()`, `preview()` (Play on server from the editor). Cancellable: nothing about the viewers has changed yet |
| `CutsceneEndEvent` | A run ended, after its viewers were put back. `cause()`: `FINISHED`, `SKIPPED`, `STOPPED` or `QUIT`. One viewer leaving a run others still watch does not end it |
| `CutsceneMarkerEvent` | The clock reached a marker, by playing past it or by a jump. `marker()` |
| `CutsceneEvent` | A scene's own **event** item: a named moment the author put on the timeline (`name()`), for your plugin to act on. The scene goes on regardless |

```java
@EventHandler
public void onMoment(CutsceneEvent event) {
    if (event.name().equals("gate_opens")) gates.open("north");
}
```

None of these but the start event is cancellable.
