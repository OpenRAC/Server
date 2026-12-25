# Custom maps

A game server can offer maps that players made for Up Your Arsenal's online mode. Deadlocked has none yet. Players pick one
when they create a game, and everybody else downloads it in the room.

## How to turn them on

Set `CUSTOM_MAPS=true` in `.env` and restart the game server. That is all: the server takes the
Up Your Arsenal planets of [openrac.dev/mods](https://openrac.dev/mods?game=rac3&cat=planets) by itself. The files come from
their makers' releases on GitHub, or from git.openrac.dev. It looks for new maps, new versions and maps
taken down every ten minutes. Rooms that play a map keep it until they end.

To put your own map on openrac.dev/mods, release it in a repository of your own:
[how to publish a planet](https://git.openrac.dev/OpenRAC/openrac-mods/src/branch/master/docs/MAPS.md).

## Your own files (optional)

For a map that is not on openrac.dev/mods, put its `.openrac-map` file into the folder `maps`, next to
the server or next to `docker-compose.yml`. After about ten seconds every player can pick it. To take
it away, delete the file. To update it, replace the file.

In Docker the server must be allowed to read the file: `chmod 644 maps/*.openrac-map`. Compose
gives the server the folder read-only. Without Compose, add
`-v "$PWD/maps:/app/maps:ro" -e CUSTOM_MAPS=true` to `docker run`.

## What the log says

| Line | Meaning |
|---|---|
| `Custom maps are off.` | `CUSTOM_MAPS` is not `true` |
| `Custom maps are on: those of openrac.dev/mods come by themselves, and 0 in /app/maps.` | Both sources, and how many files the folder has |
| `Took map "Docks" by Kate from openrac.dev/mods.` | Players can pick this map now |
| `The map list of openrac.dev could not be read: ...` | The server keeps the maps it has and tries again. After a restart it has none until it gets through |
| `Took docks.openrac-map: ...` | Players can pick this map now |
| `Skipped docks.openrac-map: ...` | The file is not used, and the rest of the line says why |
| `docks.openrac-map is gone, ...` | The file was removed |

A bad file never stops the server or the other maps. A file that is still being copied is taken when
it is whole.

## Rules for files

- The name ends in `.openrac-map`. Folders and links inside `maps` are ignored.
- A file has at most 32 MiB, and the server offers at most 64 maps. The same file twice counts once.
  With more maps, your own files go first, then the newest of openrac.dev/mods.
- All maps are kept in memory. Together they take at most 256 MiB, or a quarter of what Java may use
  if that is less. Those of openrac.dev/mods take at most half of that.

## Who can play

- The game must be new enough to know custom maps. An older game cannot join such a room, and all
  its other rooms work as before.
- Quick Match never picks a room with a custom map.
- These matches are not ranked.

## Is it safe?

A map file holds numbers and pictures, no code. A maintainer looks at every map before it is on
openrac.dev/mods. The list of maps is signed with the key of OpenRAC's mod index, which the server
checks, and it names each file by its SHA-256. An old or changed list is refused.

The server checks each file's header and only ever hands the bytes on. It runs nothing from a file, and
writes nothing it downloads to the disk. Players can only download maps on offer, name them by their
checksum, and need a secret ticket that the server gives them when they are let in. Downloads are
[limited](limits.md#map-downloads), so they do not slow the matches down. Put only files from people
you trust into the folder all the same.

The settings are in [configuration.md](configuration.md#custom-maps), and the packets in
[protocol.md](protocol.md#custom-maps).
