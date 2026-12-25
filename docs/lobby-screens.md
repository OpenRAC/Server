# Lobby screens

A game server decides what the online menus of Up Your Arsenal and Deadlocked say and offer on it: the message of the
day, the announcements, the largest room, **pages of its own**, and which commands the online menu
leaves out. The game draws the pages in its own look. The host writes them as JSON, or has a program
of their own answer players ([below](#your-own-program)).

The packets are in [protocol.md](protocol.md#ui-opcodes). A description is at most 32,768 bytes
(`MAX_UI_LENGTH`). The game checks it whole and changes nothing when it is refused.

## A page in five minutes

Put this in `ui/rac3.json`, or `ui/rac4.json` for Deadlocked (`UI_DIRECTORY`), and restart the server:

```json
{
  "schema": 3,
  "name": "Veldin Nights",
  "revision": 1,
  "text": { "motd": "Siege night starts at 20:00 UTC." },
  "show": "night",
  "screens": [
    { "id": "night", "title": "SIEGE NIGHT", "help": "Tonight's event and its map vote.",
      "on": ["online", "staging"],
      "items": [
        { "kind": "text", "label": "Starts at 20:00 UTC", "look": "heading" },
        { "kind": "choice", "key": "map", "label": "NEXT MAP", "choices": ["Bakisi Isles", "Hoven Gorge"],
          "action": "server:vote", "help": "The map with the most votes is played first." },
        { "kind": "button", "label": "SERVER RULES", "action": "open:rules" },
        { "kind": "button", "label": "FIND A GAME", "action": "game:find" }
      ] },
    { "id": "rules", "title": "SERVER RULES",
      "items": [
        { "kind": "text", "label": "Play fair and be kind." },
        { "kind": "button", "label": "OK", "action": "back" }
      ] }
  ],
  "server": { "notices": { "vote": "Thanks, your vote counts." } }
}
```

SIEGE NIGHT opens when a player arrives. After that it is a command of the online menu, and Select
opens it in the staging room.

## The schema

What every key does and its limits are in OpenRAC's
[MULTIPLAYER_LOBBY.md, section 4](https://git.openrac.dev/OpenRAC/OpenRAC/src/branch/develop/docs/port/MULTIPLAYER_LOBBY.md#4-what-a-server-describes).
The server checks a file against the same rules (`MenuSchema`, `PageSchema`) when it starts, and logs
what is wrong with one it refuses and where: `page vote: item 2: invalid or repeated key color`.

- `schema` is 3 for pages. Schemas 1 and 2 still work.
- `revision` is a number of your own. A new one opens the page `show` names again.
- `text.motd` comes first, then each of `text.announcements` (at most 8 of 512 bytes).
- A game from before the pages gets the name, the limits and the texts of a schema 3 file alone.

The built-in description (`rac3.json` and `rac4.json` in `services/server/src/main/resources/ui/`) only has
announcements.

## Where a description comes from

Hosts describe their server with files in `UI_DIRECTORY` (`ui`). For a `GET` with a family, the
server answers with the first that exists:

1. `<family>.json` for one disc (`rac3-pal-1.json`);
2. `<game>.json` for every disc of a game (`rac3.json`), the family's part before its first dash;
3. the server's built-in description of that game (`services/server/src/main/resources/ui`);
4. none: an empty `DESCRIPTION`, and the menus stay as they are.

Files are read at start; an invalid one is logged and skipped.

## Server actions

A file may hold a `server` block that never reaches clients:

```json
{"server": {"notices": {"<key>": "line"}}}
```

When a player chooses a `server:<key>` action, the game sends `UI ACTION` with the key, a value and
the text they typed. The server answers with `NOTICE` and the line the block names for that key, or
with nothing. A notice in a file is at most 128 bytes. Requests share the `UI_BURST` /
`UI_PER_SECOND` rate; the game keeps to it.

| Item | Value | Text |
|---|---|---|
| button | 0 | |
| choice | the choice's place, from 0 | |
| toggle | 0 or 1 | |
| number | the number | |
| input | 0 | what was typed, at most 200 characters |
| table | the row's place, from 0 | |

## Your own program

Set `UI_HOOK` to an http(s) address and the server tells it what players do. It can count votes,
keep a shop, or give each player pages of their own, in any language. Run it on the same machine or a
private network: the server sends it players' names and account numbers, and does what it answers.

The server sends a `POST` with JSON when a player's menus open (`open`) and for every
`server:` action (`action`):

```json
{ "event": "action", "family": "rac3-60-1", "schema": 3,
  "player": { "session": 12, "name": "Ratchet", "account": 34 },
  "room": "A7K2QX",
  "key": "vote", "value": 1, "text": "" }
```

`account` is 0 for a guest, `room` is missing outside a game, and `open` has no `key`, `value` or
`text`. Answer `204` for nothing to say, or `200` with any of these:

```json
{ "notice": "Thanks, your vote counts.", "description": { "schema": 3 }, "room": true }
```

| Key | What it does |
|---|---|
| `notice` | shows a message, at most 256 bytes |
| `description` | replaces the player's description, checked like a file; pages that are open and still there stay open |
| `room` | sends both to everyone in the player's room too |

A control without a `value` (an input without a `text`) keeps what each player set, so one page can go
to a whole room. A whole program that counts votes and shows everyone in the room the count:

```python
from http.server import BaseHTTPRequestHandler, HTTPServer
import json

MAPS, votes = ["Bakisi Isles", "Hoven Gorge"], {}

def page():
    rows = [[name, str(list(votes.values()).count(n))] for n, name in enumerate(MAPS, 1)]
    return {"schema": 3, "revision": 1, "screens": [{
        "id": "vote", "title": "MAP VOTE", "on": ["online", "staging"], "items": [
            {"kind": "choice", "key": "map", "label": "MY VOTE", "choices": ["None", *MAPS],
             "action": "server:vote"},
            {"kind": "table", "rows": rows, "columns": [
                {"label": "MAP", "width": 80}, {"label": "VOTES", "width": 20, "align": "right"}]}]}]}

class Hook(BaseHTTPRequestHandler):
    def do_POST(self):
        event = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        voted = event.get("key") == "vote"
        if voted:
            votes[event["player"]["session"]] = event["value"]
        reply = json.dumps({"description": page(), "room": voted}).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(reply)))
        self.end_headers()
        self.wfile.write(reply)

HTTPServer(("127.0.0.1", 9000), Hook).serve_forever()
```

The server waits at most 5 seconds for an answer and asks about one choice of a player at a time.
A program that is away, slow or wrong is logged and changes nothing.

## Reference

What a description can offer (custom modes on a stock mode, custom maps loading a stock level,
per-game rules the host sets) follows the Horizon Private Server project
(https://github.com/Horizon-Private-Server/horizon-server), read for reference only.
