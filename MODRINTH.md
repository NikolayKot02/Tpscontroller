# Modrinth page

Text for the TPS Controller page on Modrinth. Copy the **Summary** into the "Summary" field and everything under **Description** into the "Description" field (Modrinth uses Markdown).

Suggested settings:
- **Categories:** Utility, Management, Game Mechanics
- **Environment:** Server-side required, client-side optional (with the mod on the client, messages show in your own game language, and Mod Menu gets a settings screen)
- **Loaders:** Fabric (`tpscontroller-fabric-...jar`), Paper (`tpscontroller-paper-...jar`)
- **Dependencies:** Fabric API (required, Fabric), Mod Menu (optional, Fabric), LuckPerms (optional)

---

## Summary

Set your server's TPS with one command, from 1 to 20. Make the whole server lag like an overloaded one, players included, or run the game in smooth slow motion.

---

## Description

**TPS Controller** lets you choose the server's TPS (ticks per second) with a single command. Set anything from 1 to 20, decimals included, and the server runs at that speed until you change it back. The setting stays after a restart.

Use it for challenges and videos, to test farms and redstone at low TPS, to show what a lagging server feels like, or just for fun.

### Features

- `/tps set <1-20>`: pick any TPS, e.g. `/tps set 5` or `/tps set 12.5`
- **Two modes:**
  - **Lag** (default): the server behaves like a truly overloaded one
  - **Slow motion**: the whole game runs smoothly but slower
- **Jumpy TPS**: the TPS jumps around your value, e.g. 10 TPS jumps between 9 and 11, like on a real struggling server
- **Players lag too** in lag mode: chests open late, hits land late, blocks break with a delay, like a high ping
- `/tps` shows the current TPS to everyone; `/tps info` shows the details to admins
- **LuckPerms** support: a permission node for every command
- **Config file** that you can edit by hand and apply with `/tps reload`
- **Translatable:** English and Russian built in, add your own language with one file
- **Mod Menu** settings screen (Fabric)
- Works on **Fabric** and **Paper**

### Commands

| Command | What it does | Who can use it |
|---|---|---|
| `/tps` | Show the current server TPS | everyone |
| `/tps info` | Target TPS, actual TPS, mode, player delay, jitter and language | operators |
| `/tps set <tps>` | Set the TPS, from 1 to 20 | operators |
| `/tps reset` | Back to the normal 20 TPS | operators |
| `/tps mode lag` / `slow` | Switch the mode | operators |
| `/tps lang <language>` | Change the message language | operators |
| `/tps reload` | Reload the config and language files | operators |

### Modes

**Lag** makes every tick last longer without telling the players. You get what a really overloaded server feels like:
- mobs stutter and teleport, redstone, farms and plants slow down;
- you rubber-band when walking, and broken blocks pop back;
- the console prints `Can't keep up! Is the server overloaded?`;
- your actions reach the server late, like a high ping:

| TPS | 20 | 15 | 10 | 5 | 2 | 1 |
|---|---|---|---|---|---|---|
| Player delay | none | 100 ms | 200 ms | 500 ms | 800 ms | 1 s |

If only the world should lag, turn the player delay off with `player-lag=false` in the config.

**Slow motion** uses Minecraft's built-in tick rate (the same as `/tick rate`). Players are told the new speed, so everything moves smoothly but slower, without any stuttering.

### Permissions (LuckPerms)

Without a permissions plugin, `/tps` works for everyone and every other command needs operator rights. With LuckPerms, you can give any command to anyone:

| Node | Command |
|---|---|
| `tpscontroller.command.tps` | `/tps` |
| `tpscontroller.command.info` | `/tps info` |
| `tpscontroller.command.set` | `/tps set` |
| `tpscontroller.command.reset` | `/tps reset` |
| `tpscontroller.command.mode` | `/tps mode` |
| `tpscontroller.command.lang` | `/tps lang` |
| `tpscontroller.command.reload` | `/tps reload` |

On Paper, `tpscontroller.admin` gives all of them at once.

Example: `/lp group moderator permission set tpscontroller.command.set true`

### Config

- Fabric: `config/tpscontroller/config.properties`
- Paper: `plugins/TpsController/config.yml`

| Option | Values |
|---|---|
| `tps` | the target TPS, 1 to 20 |
| `mode` | `lag` or `slow` |
| `player-lag` | `true` (players lag too in lag mode) or `false` |
| `jitter` | how much the TPS jumps around the target, in percent: `10` (default) means 10 TPS jumps between 9 and 11; `0` turns it off |
| `language` | message language |

### Languages

English and Russian are built in.

On Fabric, the default `language=auto` shows messages in each player's own Minecraft language, if they have the mod installed. Everyone else and the console see English.

To add a language, copy the English file from the `lang` folder (Fabric: `en_us.json`, Paper: `en.yml`), translate it and select it with `/tps lang <name>`. Color codes with `&` are supported.

### Versions

| File | Platform | Minecraft | Java |
|---|---|---|---|
| `tpscontroller-fabric-26.3-26.4.1-<version>.jar` | Fabric + Fabric API | 26.3 – 26.4.1 | 25 |
| `tpscontroller-paper-<version>.jar` | Paper | 26.3 – 26.4.1 | 25 |

### Installation

**Fabric:** put the mod and [Fabric API](https://modrinth.com/mod/fabric-api) into the `mods` folder of your server. You only need it on the server. Add it to your client too if you want messages in your own language, or the Mod Menu settings screen in singleplayer.

**Paper:** put the plugin into the `plugins` folder and restart the server.

**Note:** an empty server stops ticking after a while (`pause-when-empty-seconds` in `server.properties`). While nobody is online, `/tps` can show 20 even at a lower setting.

### Source and issues

Source code, issues and builds: [GitHub](https://github.com/NikolayKot02/Tpscontroller)
