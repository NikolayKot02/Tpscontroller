# TPS Controller

[![Available for Fabric](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/fabric_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=fabric) [![Available for Paper](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/paper_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=paper) [![Available for Purpur](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/purpur_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=purpur) [![Available for Spigot](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/spigot_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=spigot) [![Available for Bukkit](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/supported/bukkit_vector.svg)](https://modrinth.com/plugin/tps-controller/versions?l=bukkit) [![Available on Github](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/compact/available/github_vector.svg)](https://github.com/NikolayKot02/Tpscontroller)

A Minecraft server mod/plugin: set the TPS (ticks per second) with a command and the server runs at that speed.

## Downloads

| File | Platform | Minecraft versions | Java |
|---|---|---|---|
| `tpscontroller-fabric-26.3-26.4.1-<version>.jar` | Fabric (+ Fabric API) | **26.3 – 26.4.1** | 25 |
| `tpscontroller-plugin-<version>.jar` | Paper, Purpur, Folia, Spigot, Bukkit | **1.21 – 26.4.1** (and newer) | 21+ |

The Fabric mod works on 26.3, 26.4 and 26.4.1 (one jar for all three). The plugin is one jar for Paper, its forks (Purpur and others), Folia and Bukkit/Spigot, on every version from 1.21 up to the latest. Servers older than 1.21 refuse to load it. Differences:
- **Paper, Purpur:** everything works.
- **Bukkit/Spigot:** everything works.
- **Folia:** lag mode works (the global region and every region with players in it lag); **slow mode is not available**, because Folia has no game speed control. `/tps` shows the TPS of the global region.

In this README, "Paper" means all of these server types unless said otherwise.

## Commands

`/tps` is available to everyone. All other commands are for admins: operators by default, or anyone you give the permission to with [LuckPerms](https://luckperms.net/) (or any other permissions mod/plugin).

| Command | What it does | Permission | Default |
|---|---|---|---|
| `/tps` | Show the current server TPS | `tpscontroller.command.tps` | everyone |
| `/tps info` | Details: target TPS, actual TPS, mode, player delay, jitter and language | `tpscontroller.command.info` | operators |
| `/tps set <tps>` | Set the TPS from 1 to 20 (decimals allowed, e.g. `12.5`) | `tpscontroller.command.set` | operators |
| `/tps reset` | Back to the default 20 TPS | `tpscontroller.command.reset` | operators |
| `/tps mode` | Show the current mode | `tpscontroller.command.mode` | operators |
| `/tps mode lag` | "Lag" mode (default) | `tpscontroller.command.mode` | operators |
| `/tps mode slow` | "Slow motion" mode | `tpscontroller.command.mode` | operators |
| `/tps lang` | Show the current language and the available ones | `tpscontroller.command.lang` | operators |
| `/tps lang <language>` | Change the message language, e.g. `/tps lang ru_ru` (Fabric) or `/tps lang ru` (Paper) | `tpscontroller.command.lang` | operators |
| `/tps ping` | Show the current ping mode and the available ones | `tpscontroller.command.ping` | operators |
| `/tps ping <mode>` | Change the ping mode, e.g. `/tps ping heavy` (see [Ping modes](#ping-modes)) | `tpscontroller.command.ping` | operators |
| `/tps reload` | Reload the config, language and ping mode files after editing them by hand | `tpscontroller.command.reload` | operators |

## Permissions (LuckPerms)

Examples:

```
/lp group moderator permission set tpscontroller.command.set true
/lp group admin permission set tpscontroller.* true
/lp group default permission set tpscontroller.command.tps false
```

- Without a permissions mod/plugin, `/tps` works for everyone and the other commands need operator rights (permission level 2 on Fabric, `op` on Paper).
- Players only see the subcommands they are allowed to use in tab completion.
- **Plugin (Paper, Spigot, Folia…):** works with LuckPerms and any other Bukkit permissions plugin. `tpscontroller.admin` gives all commands. The old `tpscontroller.use` permission still works and means the same as `tpscontroller.admin`.
- `tpscontroller.update` (operators by default): get a chat message on join when a new version is out (see [Update check](#update-check)).
- **Fabric 26.3 – 26.4.1:** uses Fabric API's permission API, which LuckPerms for Fabric 26.x supports.

The plugin replaces the server's built-in `/tps` command (Paper, Spigot and Folia have one) (it only displayed the TPS; `/tps` without arguments does the same).

The maximum is 20 TPS (normal game speed); you can't go higher. If a saved value above 20 is found (from an older version), it is lowered to 20 on startup.

## Modes

- **Lag (`lag`, default)** – the server behaves like an overloaded one. Every tick is made artificially longer while players don't know about it: rubber-banding when walking, mobs stutter and teleport, broken blocks come back, and the console prints `Can't keep up! Is the server overloaded?`.
  Players lag too: their actions reach the server late, like a high ping, so chests open, hits land and blocks break with a delay. How long depends on the TPS and the [ping mode](#ping-modes); with the default one: 10 TPS – 200 ms, 5 TPS – 500 ms, 2 TPS – 800 ms, 1 TPS – 1 second, 20 TPS – none. Turn it off with `player-lag` in the config if only the world (mobs, redstone, plants) should lag.
- **Slow motion (`slow`)** – uses Minecraft's built-in tick rate (like `/tick rate`). The server tells players the new TPS and the game runs smoothly but slower, like slow motion, without stuttering. Not available on Folia.

## Ping modes

A ping mode says how long the players' actions are delayed at each TPS in lag mode. Each mode is a file in the `ping-modes` folder next to the config (Fabric: `config/tpscontroller/ping-modes/`, Paper: `plugins/TpsController/ping-modes/`). The file name is the mode name.

Built-in modes (created in the folder on the first start):

| TPS | 20 | 15 | 10 | 5 | 2 | 1 |
|---|---|---|---|---|---|---|
| `default` | none | 100 ms | 200 ms | 500 ms | 800 ms | 1 s |
| `light` | none | 50 ms | 100 ms | 250 ms | 400 ms | 500 ms |
| `heavy` | none | 150 ms | 400 ms | 1 s | 1.6 s | 2 s |

A mode file is just "TPS: delay in milliseconds", one line each, for example `default.yml`:

```yaml
20: 0
10: 200
5: 500
2: 800
1: 1000
```

Between the lines the delay changes smoothly (7.5 TPS gives 350 ms here). Above the highest TPS in the file the delay of that line is used, below the lowest TPS the delay of the lowest line. Lines starting with `#` are comments.

**Your own mode:** copy `default.yml` in the same folder, e.g. to `my-mode.yml`, change the numbers and select it with `/tps ping my-mode` (or `ping-mode` in the config). After editing a mode file, run `/tps reload`. A wrong line is skipped with a warning in the console.

## Config

All settings are stored in the config and kept across restarts. You can edit the config by hand and apply it with `/tps reload`, or change settings with commands.

When you update the mod/plugin, new options are added to your config and new texts to your language files automatically (at server start and on `/tps reload`). What you already changed stays as it is. Your own languages get the new texts in English, so you can see what to translate.

| | Fabric | Paper |
|---|---|---|
| Config | `config/tpscontroller/config.properties` | `plugins/TpsController/config.yml` |
| Languages | `config/tpscontroller/lang/*.json` | `plugins/TpsController/lang/*.yml` |
| Ping modes | `config/tpscontroller/ping-modes/*.yml` | `plugins/TpsController/ping-modes/*.yml` |

Config options:
- `language` – message language (Fabric: `auto` by default, i.e. the game language; Paper: `en` by default)
- `tps` – target TPS, from 1 to 20
- `mode` – `lag` or `slow`
- `player-lag` – `true` (default) or `false`: in lag mode, also delay the players' actions (see [Modes](#modes))
- `ping-mode` – which [ping mode](#ping-modes) file to use (default `default`)
- `jitter` – how much the TPS jumps around the target, in percent (default `10`, `0` = off, up to `50`). Every second the server picks a new TPS near the target: with `jitter=10`, 10 TPS jumps between 9 and 11, 5 TPS between 4.5 and 5.5. Never above 20 or below 1; at 20 TPS the server runs at a steady 20.
- `update-check` – `true` (default) or `false`: check [Modrinth](https://modrinth.com/plugin/tps-controller) for a new version (see [Update check](#update-check))

On Fabric, the old `config/tpscontroller.properties` from versions before 1.5.0 is migrated automatically, and the old language values `en` and `ru` become `auto`.

## Update check

On a server (the plugin, or the Fabric mod on a dedicated server) TPS Controller asks [Modrinth](https://modrinth.com/plugin/tps-controller) for a newer version on startup, after `/tps reload` and then every 12 hours. Beta versions count too. When one is found:
- the server log shows the new version, your version and a download link;
- admins (operators, or players with `tpscontroller.update`) get a chat message with a clickable download link when they join (and right away if they are online).

The check runs in the background and never slows the server down. If Modrinth can't be reached, one warning is written to the log. Turn it off with `update-check=false` (Fabric) / `update-check: false` (Paper).

On a Fabric client (singleplayer) the mod does not check by itself: [Mod Menu](https://modrinth.com/mod/modmenu) shows the update in its mod list.

## Mod Menu (Fabric)

The Fabric mod supports [Mod Menu](https://modrinth.com/mod/modmenu): TPS Controller has an icon, a description and a settings button in the mod list. The settings screen lets you pick the TPS (a slider from 1 to 20), the mode and the language. Press "Done" to save the settings to the config. If a singleplayer world is open, they apply right away.

Mod Menu is optional: without it the mod works as before. On a server, use the `/tps` commands.

## Languages

**Fabric.** The config has `language=auto` by default: every player who has the mod installed sees messages in the language selected in their Minecraft. Players without the mod and the server console see English. English (`en_us`) and Russian (`ru_ru`) are built in. To show one language to everyone, set its code: `language=ru_ru` or `/tps lang ru_ru`. To go back to automatic: `/tps lang auto`.

Custom language on Fabric: copy `config/tpscontroller/lang/en_us.json` to a file named after the language code, e.g. `de_de.json`, translate the texts and run `/tps lang de_de`. A custom language is shown to all players (only the built-in languages follow each player's game language).

**Paper.** All messages are in English by default. English (`en`) and Russian (`ru`) are built in. Choose the language in the config (`language: ru`) or with `/tps lang ru`. Custom language: copy `lang/en.yml` to e.g. `lang/de.yml`, translate it and run `/tps lang de`.

Colors use the `&a`, `&c`, `&f`, `&7`, ... codes. Lines missing from a translation file are shown in English.

## Installation

**Fabric:** install [Fabric Loader](https://fabricmc.net/use/) for your version and put the mod jar for that version and [Fabric API](https://modrinth.com/mod/fabric-api) into the `mods` folder. The mod is only needed on the server (it also works in singleplayer, with cheats enabled).

**Paper / Purpur / Folia / Spigot / Bukkit:** put `tpscontroller-plugin-<version>.jar` into the `plugins` folder and restart the server.

## Building

Requires Java 25.

```bash
./gradlew build collectJars
```

All jar files end up in `build/libs/`.

Project layout:
- `fabric-26.4/` – Fabric mod for 26.3 – 26.4.1, compiled against 26.3 (no mappings: the game is not obfuscated since 26.x); `src/client` – the Mod Menu settings screen
- `paper/` – the plugin (compiled against the Paper 1.21 API for Java 21, so one jar runs on 1.21 – 26.x). Paper-only and Folia-only code is in separate classes that are only loaded on those servers, so the same jar runs on Spigot

### Building with GitHub Actions

A build runs automatically on every push and pull request (`.github/workflows/build.yml`). To run it manually: **Actions** tab → **Build** → **Run workflow**.

Download the jar files from the run page, under **Artifacts**: each jar is a separate artifact (e.g. `tpscontroller-plugin-<version>.jar`) and downloads as a plain `.jar`, not a zip.

### Releases

Releases are made by the **Release** workflow (`.github/workflows/release.yml`). It builds the jars with the version you give and publishes a GitHub release with them, tagged `v<version>`.

From the GitHub website: **Actions** tab → **Release** → **Run workflow**, then fill in:
- **version** – e.g. `1.0.1` or `1.1.0-beta.1`. Leave it empty to use `mod_version` from `gradle.properties`.
- **prerelease** – tick it for a beta.
- **notes** – the release description. Leave it empty and the list of changes since the last release is generated automatically (it is added below your text anyway).

Or push a tag, and the version is taken from the tag:

```bash
git tag v1.0.1
```

```bash
git push origin v1.0.1
```

The jar files get the release version in their names and inside them, whatever `mod_version` says. If the tag already exists, the workflow stops with an error.

## License

[MIT](LICENSE). You can use the mod and the plugin, put them in modpacks, change the code and share it, as long as you keep the copyright notice and the license text.
