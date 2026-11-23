# RPE Cutscenes

Cutscenes for RP Engine. Select an area of your world with a wand, open it in
a 3D editor in your browser, put people, creatures, models and cameras in it
on a timeline, press **Send to server**, and play it for your players. They
watch through the scene's own cameras; a figure wearing their own skin acts
the scene out; nobody outside the scene sees any of it.

## Installing

1. RP Engine **0.2.92 or newer** on Spigot or Paper **1.21.4 or newer**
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
/cutscene stop [player|all]              take somebody out of a scene
/cutscene skip                           leave the scene you are watching
/cutscene jump <marker>                  move your scene to a marker
```

Viewers become spectators looking through the scene's camera; they are put
back exactly as they were (where they stood, game mode, flight, health, food,
effects, held slot) when it ends, or where the scene says
(`end: stay` or `end: position`). That state is written to
`plugins/RPECutscenes/stranded/` **before** anything changes, so if the server
stops mid-scene, a viewer is put back the next time they join.

Holding sneak for a second skips a scene that allows it. While a scene plays,
its viewers and everybody else cannot see each other (and with
`hideOthers`, the viewers see nobody else at all).

## Triggers

A scene can start on its own (set in the editor):

- **region**: a player walks into a box inside the area;
- **join**: a player joins the server;
- **entity**: a player right-clicks an entity with the scoreboard tag
  `cutscene:<scene id>` (`/tag @e[type=villager,limit=1,sort=nearest] add cutscene:intro`).

Each can be once per player (remembered in `data/seen.yml`), for the player
alone or everybody near them, and need a permission.

## Dialogs in a scene

A dialog item can **pause** the scene until the viewer answers. Give its
buttons the command `/cutscene jump <marker>` and the scene carries on from
that marker. Pressing Escape on a dialog tells the server nothing, so a paused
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
| `cutscenes.stop` | op | stopping your own scene (also skips one that may not be skipped) |
| `cutscenes.stop.others` | op | stopping somebody else's, or all |
| `cutscenes.skip`, `cutscenes.jump` | everybody | while watching |
| `cutscenes.reload` | op | re-read `config.yml` and every scene |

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
  config.yml          sizes, the wand, the editor's address, subtitles, every message
  scenes/<id>.json    one scene each (Studio's scene format; edit by hand if you like)
  stranded/           viewers to put back after a crash
  data/seen.yml       which once-only triggers each player has used up
```
