# RPE Cutscenes

Cutscenes for RP Engine. Select an area of your world with a wand, open it in
a 3D editor in your browser, put people, creatures, models and cameras in it
on a timeline, press **Send to server**, and play it for your players. They
watch through the scene's own cameras; a figure wearing their own skin acts
the scene out; nobody outside the scene sees any of it.

## Installing

1. RP Engine **0.2.99 or newer** on Spigot or Paper **1.21.4 or newer**
   (people in a scene are RP Engine puppets, which need 1.21.4 and
   `emotes.rigs: true`, the default).
2. Put `RPE-cutscenes-<version>.jar` in `plugins/` beside `RPEngine.jar` and
   restart. On its first start it installs its own content into
   `plugins/RPEngine/content/cutscenes/` (the walk, run and idle cycles, a set of
   gestures, and the glyphs the letterbox and fades are drawn with) and RP
   Engine reloads once.

## Making a scene

```
/cutscene wand                 the selection wand
  left-click a block           first corner
  right-click a block          second corner
/cutscene create intro         a new scene in that box
/cutscene edit intro           open the editor (the link is in chat)
```

WorldEdit works too: with no wand selection, `/cutscene create` takes your
WorldEdit selection. While you hold the wand the box is drawn in particles and
its size is in your action bar. `/cutscene pos1` and `/cutscene pos2` set a
corner where you stand.

A scene's area is at most **128 x 96 x 128** blocks by default
(`area.max-size` in `config.yml`, never more than 256 x 128 x 256): the editor
draws every block of it.

`/cutscene edit <id>` captures the area as it is now (blocks, signs, heads,
item frames, armour stands, paintings, displays and placed RP Engine models),
lists everything the scene can use on this server (emotes, models, custom mobs,
vehicles, VFX, sounds, music, transitions, dialogs, HUDs, items, the players
online) and uploads it with your resource packs, so the editor shows your world
with your art. The link opens the editor once and lasts three hours.

- **Send to server** saves the scene into `plugins/RPECutscenes/scenes/<id>.json`.
- **Play on server** plays the scene as it is in the editor for you, without
  saving it. A preview never runs a console command the saved scene does not
  already run.
- `/cutscene edit close` hangs up.

When the editor adds a console command to a scene, the chat and the console
say so: whoever holds the link can change what the scene runs.

The editor's **AI** button writes or changes the scene from a description. It
runs on the editing person's ResourcePack AI account (they sign in to Studio in
the same browser) and uses that account's credits; nothing about it runs on
the server, and the server needs no key of its own. The editor can also fly a
camera by hand and record the flight, and write orbits, dollies, cranes, pans
and reveals with one click.

## Playing a scene

```
/cutscene play intro                     for yourself
/cutscene play intro Steve,Alex          for them, together
/cutscene play intro @a                  for everybody online
/cutscene play intro radius:10           for everybody within 10 blocks of you
/cutscene play intro at:here             a portable scene where you stand (also at:<player>, at:x,y,z[,yaw])
/cutscene stop [player|all]              take somebody out of a scene
/cutscene skip                           leave the scene you are watching (or vote to skip it)
/cutscene jump <marker>                  move your scene to a marker
/cutscene stats intro [reset]            how it has been watched
```

Viewers become spectators looking through the scene's camera; they are put
back exactly as they were (where they stood, game mode, flight, health, food,
effects, held slot) when it ends, or where the scene says
(`end: stay` or `end: position`). That state is written to
`plugins/RPECutscenes/stranded/` **before** anything changes, so if the server
stops mid-scene, a viewer is put back the next time they join.

Holding sneak for a second skips a scene that allows it. With several viewers
the scene's `skipMode` says what one skip does: take only them out (`self`, the
default), end it for everybody (`anyone`), or end it once more than half are
holding sneak or have typed `/cutscene skip` (`majority`). While a scene plays,
its viewers and everybody else cannot see each other (and with
`hideOthers`, the viewers see nobody else at all).

### Playing a scene anywhere

A scene with an **anchor** (the editor's "Play it anywhere") is portable: played
`at:` a place, its anchor lands there and everything else in it keeps its place
around it, turned to the place's facing when `anchorTurn` is on. The blocks of
its area are not copied. `cutscenes.play.at` is the node for `at:`.

### After a scene

`settings.after` can name the next scene to play for the same viewers and
console commands to run for each of them once they are put back
(`{player}` and PlaceholderAPI filled), when it plays to the end, or also after a
skip with `always`. A preview runs neither. A chained portable scene plays at
the same place when the first was played away from home.

## Triggers

A scene can start on its own (set in the editor):

- **region**: a player walks into a box inside the area;
- **join**: a player joins the server;
- **entity**: a player right-clicks an entity with the scoreboard tag
  `cutscene:<scene id>` (`/tag @e[type=villager,limit=1,sort=nearest] add cutscene:intro`);
- **block**: a player right-clicks a block inside a box of the area;
- **world**: a player arrives in a world (the area's, unless it names one);
- **respawn**: a player respawns after dying;
- **advancement**: a player earns an advancement (`minecraft:story/mine_diamond`);
- **item**: a player right-clicks holding an item (`minecraft:compass` or a content id);
- **npc**: a player right-clicks a Citizens NPC, by id or name (needs Citizens);
- **mythic**: a MythicMobs mob of a type spawns, for everyone within `radius` (needs MythicMobs).

Each can be once per player (remembered in `data/seen.yml`) or have a cooldown
(`data/cooldowns.yml`), be for the player alone or everybody near them, and need
a permission. A portable scene's trigger can play it **at** the player or at
what set it off (the entity, block or NPC clicked, the mob that spawned).

## Branches, placeholders and languages

A **branch** event tests a condition for the first viewer and jumps to a marker:
`perm:<node>`, `tag:<tag>`, `seen:<scene>` (watched to the end, `data/watched.yml`),
`world:<name>`, `holding:<item>`, or a comparison over placeholders
(`%vault_eco_balance% >= 100`, `==` `!=` `>=` `<=` `>` `<` `contains`), joined with
`&&` and `||`, `!` to negate and brackets to group.

Subtitles, titles, HUD values and commands fill `{player}`, values other plugins
set through RP Engine, and PlaceholderAPI's placeholders when it is installed.
Subtitles and titles can carry `translations` keyed by the game's locale code
(`es_es`) or a language (`es`); each viewer sees their client's.

## Recording in game

```
/cutscene record <scene> <actor>             into an actor (made as an NPC with your skin if new)
/cutscene record <scene> camera:<id>         into a camera, from your eyes
        [from:<seconds>] [for:<seconds>]     where it starts in the scene, and the most it runs (30 s)
/cutscene record stop | cancel               keep or drop the take
```

After a three-second countdown your movement, facing, crouching, swings and held
items are sampled every tick, thinned to the keys that matter, and written over
that stretch of the actor's or camera's path; the rest of the scene is left as
it was. It is refused while the editor is open on the scene, whose next Send
would replace it.

## Dialogs in a scene

A dialog item can **pause** the scene until the viewer answers. Give its
buttons the command `/cutscene jump <marker>` and the scene carries on from
that marker. A jump is taken only from a button of the dialog the viewer was
shown, so nobody can type their way past a branch or to a scene's end;
`cutscenes.jump.any` (op) lets staff jump anywhere. Pressing Escape on a dialog tells the server nothing, so a paused
scene also carries on when the dialog closes from the server's side, or after
`dialog-pause-timeout` seconds (120 by default); holding sneak still skips.

## Permissions

| Node | Default | What |
|---|---|---|
| `cutscenes.admin` | op | everything below |
| `cutscenes.player` | everybody | `cutscenes.skip`, `cutscenes.jump` |
| `cutscenes.wand` | op | `/cutscene wand`, and using the wand |
| `cutscenes.pos1`, `cutscenes.pos2` | op | a corner at your feet |
| `cutscenes.create`, `.delete`, `.resize` | op | making and changing scenes |
| `cutscenes.list`, `.info`, `.area` | op | looking at scenes |
| `cutscenes.edit` | op | opening the editor |
| `cutscenes.play` | op | playing a scene for yourself |
| `cutscenes.play.others` | op | for anybody else |
| `cutscenes.play.at` | op | a portable scene somewhere else (`at:`) |
| `cutscenes.record` | op | `/cutscene record` |
| `cutscenes.stats`, `.stats.reset` | op | `/cutscene stats`, and forgetting the counts |
| `cutscenes.stop` | op | stopping your own scene (also skips one that may not be skipped) |
| `cutscenes.stop.others` | op | stopping somebody else's, or all |
| `cutscenes.skip`, `cutscenes.jump` | everybody | while watching |
| `cutscenes.jump.any` | op | `/cutscene jump` to any marker, not only one a dialog offered |
| `cutscenes.reload` | op | re-read `config.yml`, `messages.yml` and every scene |
| `cutscenes.update` | op | told in chat when a newer version is out (`update-check: false` turns the check off) |

## What it cannot do

- **The field of view cannot be set** from a server, so a zoom is a dolly: the
  camera moves along the way it looks.
- **There is no camera roll**: a spectator's view has yaw and pitch only.
- **A vanilla mob cannot be posed bone by bone**: it walks because it moves,
  swings and flinches when told, sits or sleeps if its kind can, and that is
  all. Use a custom mob or a model for anything more.
- **An NPC shows what it holds, but not armour, and cannot be invisible**:
  those settings apply to vanilla mobs.
- **The editor's lighting is approximate**: it shades the blocks it draws, it
  does not light them the way the game does.
- **Bedrock players (Geyser) are untested.**
- A new NPC skin is baked into RP Engine's rigs pack, which sends every player
  the pack again. That waits until no scene is playing.
- Not for Folia yet.

## Files

```
plugins/RPECutscenes/
  config.yml          sizes, the wand, the editor's address, subtitles
  messages.yml        everything the plugin says, to translate or reword
  scenes/<id>.json    one scene each (Studio's scene format; edit by hand if you like)
  stranded/           viewers to put back after a crash
  data/seen.yml       which once-only triggers each player has used up
  data/cooldowns.yml  when each trigger with a cooldown last fired for each player
  data/stats.yml      how each scene has been watched
  data/watched.yml    which scenes each player has watched to the end
```

## Building

```bash
./gradlew build
```

The jar is `build/libs/RPE-cutscenes-<version>.jar`. The build compiles
against RP Engine, which it downloads from `cdn.resourcepack.ai` the first time
and checks against a SHA-256. Set `ENGINE_JAR` to compile against a jar of your
own. `src/test/resources/cutscene/sampling.json` holds the answers the editor's
own sampler gives, so the tests keep the server playing a scene exactly as the
editor previews it.

## Support

Questions and bug reports: [our Discord](https://resourcepack.ai/discord), or
an issue here.

## Licence

GPL-3.0. See [LICENSE](LICENSE).
