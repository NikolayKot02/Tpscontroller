# Modrinth page

Text for the TPS Controller page on Modrinth. Copy the **Summary** into the "Summary" field and everything under **Description** into the "Description" field (Modrinth uses Markdown).

Suggested settings:
- **Categories:** Utility, Management, Game Mechanics
- **Environment:** Server-side required, client-side optional (with the mod on the client, messages show in your own game language, and Mod Menu gets a settings screen)
- **Loaders:** Fabric (`tpscontroller-fabric-...jar`); Paper, Purpur, Folia, Spigot, Bukkit (`tpscontroller-plugin-...jar`)
- **Dependencies:** Fabric API (required, Fabric), Mod Menu (optional, Fabric), LuckPerms (optional)

---

## Summary

Set your server's TPS with one command, from 1 to 20. Make the whole server lag like an overloaded one, players included, or run the game in smooth slow motion.

---

## Description

[![Available for Fabric](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/fabric_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=fabric) [![Available for Paper](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/paper_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=paper) [![Available for Purpur](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/purpur_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=purpur) [![Available for Spigot](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/spigot_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=spigot) [![Available for Bukkit](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/bukkit_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=bukkit)

Also works on **[Folia](https://modrinth.com/plugin/tps-controller/versions?l=folia)** (everything except slow mode).

**TPS Controller** lets you choose the server's TPS (ticks per second) with a single command. Set anything from 1 to 20, decimals included, and the server runs at that speed until you change it back. The setting stays after a restart.

Use it for challenges and videos, to test farms and redstone at low TPS, to show what a lagging server feels like, or just for fun.

### Features

- `/tps set <1-20>`: pick any TPS, e.g. `/tps set 5` or `/tps set 12.5`
- **Two modes:**
  - **Lag** (default): the server behaves like a truly overloaded one
  - **Slow motion**: the whole game runs smoothly but slower
- **Jumpy TPS**: the TPS jumps around your value, e.g. 10 TPS jumps between 9 and 11, like on a real struggling server
- **Players lag too** in lag mode: chests open late, hits land late, blocks break with a delay, like a high ping
- **Ping modes**: choose how much players lag at each TPS, or write your own mode in a simple file
- `/tps` shows the current TPS to everyone; `/tps info` shows the details to admins
- **LuckPerms** support: a permission node for every command
- **Config file** that you can edit by hand and apply with `/tps reload`
- **Translatable:** English and Russian built in, add your own language with one file
- **Update notifications**: the server log and admins in chat are told when a new version is out on Modrinth (beta versions included)
- **Mod Menu** settings screen (Fabric)
- Works on **Fabric**, **Paper**, **Purpur**, **Folia**, **Spigot** and **Bukkit**

### Commands

| Command | What it does | Who can use it |
|---|---|---|
| `/tps` | Show the current server TPS | everyone |
| `/tps info` | Target TPS, actual TPS, mode, player delay, jitter and language | operators |
| `/tps set <tps>` | Set the TPS, from 1 to 20 | operators |
| `/tps reset` | Back to the normal 20 TPS | operators |
| `/tps mode lag` / `slow` | Switch the mode | operators |
| `/tps lang <language>` | Change the message language | operators |
| `/tps ping <mode>` | Change the ping mode (how much players lag) | operators |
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

These are the numbers of the `default` [ping mode](#ping-modes); you can pick another one or make your own. If only the world should lag, turn the player delay off with `player-lag=false` in the config.

**Slow motion** uses Minecraft's built-in tick rate (the same as `/tick rate`). Players are told the new speed, so everything moves smoothly but slower, without any stuttering. (Not available on Folia.)

### Ping modes

How much the players lag at each TPS is set by a **ping mode**: a small file in the `ping-modes` folder next to the config. Three are built in, and you can make your own.

| TPS | 20 | 15 | 10 | 5 | 2 | 1 |
|---|---|---|---|---|---|---|
| `default` | none | 100 ms | 200 ms | 500 ms | 800 ms | 1 s |
| `light` | none | 50 ms | 100 ms | 250 ms | 400 ms | 500 ms |
| `heavy` | none | 150 ms | 400 ms | 1 s | 1.6 s | 2 s |

Switch with `/tps ping heavy`. A mode file is just "TPS: delay in ms", one line each:

```yaml
20: 0
10: 200
5: 500
2: 800
1: 1000
```

Between the lines the delay changes smoothly. To make your own, copy `default.yml` to e.g. `my-mode.yml`, change the numbers and run `/tps ping my-mode`.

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
| `tpscontroller.command.ping` | `/tps ping` |
| `tpscontroller.command.reload` | `/tps reload` |
| `tpscontroller.update` | get a chat message on join when a new version is out |

On Paper, `tpscontroller.admin` gives all of them at once.

Example: `/lp group moderator permission set tpscontroller.command.set true`

### Config

- Fabric: `config/tpscontroller/config.properties`
- Paper: `plugins/TpsController/config.yml`
- Ping modes: the `ping-modes` folder next to the config

| Option | Values |
|---|---|
| `tps` | the target TPS, 1 to 20 |
| `mode` | `lag` or `slow` |
| `player-lag` | `true` (players lag too in lag mode) or `false` |
| `ping-mode` | which ping mode to use: `default`, `light`, `heavy` or your own |
| `jitter` | how much the TPS jumps around the target, in percent: `10` (default) means 10 TPS jumps between 9 and 11; `0` turns it off |
| `update-check` | `true` (default): check Modrinth for a new version every 12 hours; `false`: never check |
| `language` | message language |

The config is created on the first start with every option explained. When you update, new options are added to your config automatically, and your values stay. After editing the file by hand, run `/tps reload`.

<details>
<summary>Fabric: <code>config/tpscontroller/config.properties</code></summary>

```properties
# TPS Controller configuration
# You can edit this file and run /tps reload, or use the /tps commands.

# Message language:
#   auto  - every player who has the mod sees messages in their own Minecraft language
#           (players without the mod and the console see English)
#   en_us, ru_ru, ... - everyone sees this language
#   your own: copy lang/en_us.json to e.g. lang/de_de.json, translate it and set de_de
language=auto

# Target TPS, from 1 to 20
tps=20

# Mode:
#   lag  - the server stutters like an overloaded one (rubber-banding, teleporting mobs)
#   slow - the game runs smoothly but slower, like slow motion
mode=lag

# Player lag (lag mode only): players' actions reach the server late, like a high ping,
# so chests open, hits land and blocks break with a delay. How long: see ping-mode below.
#   true  - players lag too
#   false - only the world lags (mobs, redstone, plants), players act at once
player-lag=true

# Ping mode: how long the players' actions are delayed at each TPS, from a file in the
# ping-modes folder. Built in: default, light (half the lag), heavy (twice the lag).
# Your own: copy ping-modes/default.yml to e.g. ping-modes/my-mode.yml, change the
# numbers and set my-mode here or with /tps ping my-mode.
ping-mode=default

# Jitter: the TPS jumps around the target, a new value every second, in percent of the target.
# 10 means 10 TPS jumps between 9 and 11, 5 TPS between 4.5 and 5.5 (never above 20 or below 1).
# 0 turns it off. At 20 TPS the server always runs at a steady 20. From 0 to 50.
jitter=10

# Update check: once every 12 hours ask Modrinth whether a newer version is out.
# If so, it is written to the server log, and admins (operators or the permission
# tpscontroller.update) get a message with a download link when they join.
#   true  - check for updates
#   false - never check
update-check=true
```

</details>

<details>
<summary>Paper: <code>plugins/TpsController/config.yml</code></summary>

```yaml
# TPS Controller configuration
# You can edit this file and run /tps reload, or use the /tps commands.

# Message language: a file name from the lang folder
# (en, ru, or your own: copy lang/en.yml to lang/de.yml, translate it and set "de")
language: en

# Target TPS, from 1 to 20
tps: 20.0

# Mode:
#   lag  - the server stutters like an overloaded one (rubber-banding, teleporting mobs)
#   slow - the game runs smoothly but slower, like slow motion (not on Folia)
mode: lag

# Player lag (lag mode only): players' actions reach the server late, like a high ping,
# so chests open, hits land and blocks break with a delay. How long: see ping-mode below.
#   true  - players lag too
#   false - only the world lags (mobs, redstone, plants), players act at once
player-lag: true

# Ping mode: how long the players' actions are delayed at each TPS, from a file in the
# ping-modes folder. Built in: default, light (half the lag), heavy (twice the lag).
# Your own: copy ping-modes/default.yml to e.g. ping-modes/my-mode.yml, change the
# numbers and set my-mode here or with /tps ping my-mode.
ping-mode: default

# Jitter: the TPS jumps around the target, a new value every second, in percent of the target.
# 10 means 10 TPS jumps between 9 and 11, 5 TPS between 4.5 and 5.5 (never above 20 or below 1).
# 0 turns it off. At 20 TPS the server always runs at a steady 20. From 0 to 50.
jitter: 10

# Update check: once every 12 hours ask Modrinth whether a newer version is out.
# If so, it is written to the server log, and admins (operators or the permission
# tpscontroller.update) get a message with a download link when they join.
#   true  - check for updates
#   false - never check
update-check: true
```

</details>

### Languages

English and Russian are built in.

On Fabric, the default `language=auto` shows messages in each player's own Minecraft language, if they have the mod installed. Everyone else and the console see English.

To add a language, copy the English file from the `lang` folder (Fabric: `en_us.json`, Paper: `en.yml`), translate it and select it with `/tps lang <name>`. Color codes with `&` are supported.

### Versions

| File | Platform | Minecraft | Java |
|---|---|---|---|
| `tpscontroller-fabric-26.3-26.4.1-<version>.jar` | Fabric + Fabric API | 26.3 – 26.4.1 | 25 |
| `tpscontroller-plugin-<version>.jar` | Paper, Purpur, Folia, Spigot, Bukkit | 1.21 – 26.4.1 | 21+ |

### Installation

**Fabric:** put the mod and [Fabric API](https://modrinth.com/mod/fabric-api) into the `mods` folder of your server. You only need it on the server. Add it to your client too if you want messages in your own language, or the Mod Menu settings screen in singleplayer.

**Paper, Purpur, Folia, Spigot, Bukkit:** put the plugin into the `plugins` folder and restart the server. On Folia everything works except slow mode (Folia can't change the game speed).

**Note:** an empty server stops ticking after a while (`pause-when-empty-seconds` in `server.properties`). While nobody is online, `/tps` can show 20 even at a lower setting.

### Source and issues

Source code, issues and builds: [GitHub](https://github.com/NikolayKot02/Tpscontroller)
