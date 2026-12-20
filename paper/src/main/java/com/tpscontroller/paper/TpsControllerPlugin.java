package com.tpscontroller.paper;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;

/**
 * TPS Controller for Paper.
 *
 * /tps                  - show the current TPS (everyone)
 * /tps info             - target and actual TPS, mode and language
 * /tps set <tps>        - set TPS (1..20)
 * /tps reset            - back to the default 20 TPS
 * /tps mode lag|slow    - lag (like an overloaded server) or smooth slow motion
 * /tps lang <language>  - change the message language
 * /tps reload           - reload config.yml and language files
 *
 * /tps is available to everyone (tpscontroller.command.tps); every other command needs
 * tpscontroller.command.<name> (operators by default; manage with LuckPerms or any permissions plugin).
 *
 * Settings: plugins/TpsController/config.yml, languages: plugins/TpsController/lang/
 */
public final class TpsControllerPlugin extends JavaPlugin implements TabExecutor, Listener {
    private static final float DEFAULT_TPS = 20.0f;
    private static final float MIN_TPS = 1.0f;
    private static final float MAX_TPS = 20.0f;
    private static final int DEFAULT_JITTER = 10;
    private static final int MAX_JITTER = 50;
    private static final long JITTER_PERIOD_NANOS = 1_000_000_000L;
    /** Written above jitter when an old config.yml gets the new option. */
    private static final List<String> JITTER_COMMENT = List.of(
            "Jitter: the TPS jumps around the target, a new value every second, in percent of the target.",
            "10 means 10 TPS jumps between 9 and 11, 5 TPS between 4.5 and 5.5 (never above 20 or below 1).",
            "0 turns it off. At 20 TPS the server always runs at a steady 20. From 0 to 50.");
    private static final String DEFAULT_LANGUAGE = "en";
    /** Written above player-lag when an old config.yml gets the new option. */
    private static final List<String> PLAYER_LAG_COMMENT = List.of(
            "Player lag (lag mode only): players' actions reach the server late, like a high ping,",
            "so chests open, hits land and blocks break with a delay:",
            "10 TPS - 200 ms, 5 TPS - 500 ms, 2 TPS - 800 ms, 1 TPS - 1 s, 20 TPS - none.",
            "  true  - players lag too",
            "  false - only the world lags (mobs, redstone, plants), players act at once");
    private static final String[] BUILTIN_LANGUAGES = {"en", "ru"};
    /** Subcommands; each needs tpscontroller.command.<name> (operators by default, LuckPerms-friendly). */
    private static final List<String> SUBCOMMANDS = List.of("info", "set", "reset", "mode", "lang", "reload");

    private volatile float targetTps = DEFAULT_TPS;
    private volatile Mode mode = Mode.LAG;
    /** In lag mode, also hold back the players' packets (like a high ping). */
    private volatile boolean playerLag = true;
    private volatile int jitter = DEFAULT_JITTER;
    private volatile float currentTps = DEFAULT_TPS;
    private long lastJitterNanos;
    private Map<String, String> messages = new HashMap<>();
    private String language = DEFAULT_LANGUAGE;

    private final long[] tickEnds = new long[20];
    private int tickCount;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (String code : BUILTIN_LANGUAGES) {
            if (!new File(getDataFolder(), "lang/" + code + ".yml").exists()) {
                saveResource("lang/" + code + ".yml", false);
            }
        }
        loadSettings();

        if (!isSupported()) {
            getLogger().severe(plain("log-unsupported", "version", Bukkit.getMinecraftVersion()));
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        PluginCommand command = getCommand("tps");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
            // Paper has a built-in /tps (display only). Replace it with ours,
            // otherwise our command is only available as /tpscontroller:tps.
            // Done after the server has fully started.
            Bukkit.getScheduler().runTask(this, () -> overrideBuiltinTps(command));
        }

        getServer().getPluginManager().registerEvents(this, this);
        for (Player player : Bukkit.getOnlinePlayers()) {
            installPlayerLag(player);
        }

        Bukkit.getScheduler().runTask(this, () -> {
            apply();
            if (targetTps != DEFAULT_TPS) {
                getLogger().info(plain("log-restored", "tps", format(targetTps), "mode", modeName()));
            }
        });
    }

    @Override
    public void onDisable() {
        if (isSupported()) {
            Bukkit.getServerTickManager().setTickRate(DEFAULT_TPS);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                PlayerLag.uninstall(packetListener(player));
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // nothing was installed
            }
        }
    }

    /** Supported versions: 26.3 - 26.4.1. */
    private static boolean isSupported() {
        String version = Bukkit.getMinecraftVersion();
        return version.equals("26.3") || version.equals("26.4") || version.equals("26.4.1");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        installPlayerLag(event.getPlayer());
    }

    /**
     * How long the players' packets are held back now, in milliseconds.
     * Fixed points: 20 TPS - none, 10 TPS - 200 ms, 5 TPS - 500 ms, 2 TPS - 800 ms, 1 TPS - 1 s;
     * between them the delay changes smoothly.
     */
    private long playerDelayMillis() {
        if (mode != Mode.LAG || !playerLag || targetTps >= DEFAULT_TPS) {
            return 0;
        }
        return delayForTps(targetTps);
    }

    /** TPS and player delay (ms) at the fixed points, from high TPS to low. */
    private static final float[][] DELAY_POINTS = {{20, 0}, {10, 200}, {5, 500}, {2, 800}, {1, 1000}};

    static long delayForTps(float tps) {
        for (int i = 1; i < DELAY_POINTS.length; i++) {
            float[] high = DELAY_POINTS[i - 1];
            float[] low = DELAY_POINTS[i];
            if (tps >= low[0]) {
                float part = (high[0] - tps) / (high[0] - low[0]);
                return Math.round(high[1] + part * (low[1] - high[1]));
            }
        }
        return Math.round(DELAY_POINTS[DELAY_POINTS.length - 1][1]);
    }

    /** The player's packet listener (ServerGamePacketListenerImpl); Paper 26.x runs with Mojang names. */
    private static Object packetListener(Player player) throws ReflectiveOperationException {
        Object handle = player.getClass().getMethod("getHandle").invoke(player);
        return handle.getClass().getField("connection").get(handle);
    }

    private void installPlayerLag(Player player) {
        try {
            if (PlayerLag.install(packetListener(player), this::playerDelayMillis)) {
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // reported below
        }
        getLogger().warning("Could not find the network connection of " + player.getName() + ", player lag is off for them");
    }

    /**
     * In lag mode the tick is made artificially longer while clients don't know about it:
     * this gives real lag (rubber-banding, teleporting mobs, blocks coming back).
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        updateJitter();
        if (mode == Mode.LAG && currentTps < DEFAULT_TPS) {
            double remainingMs = 1000.0 / currentTps - event.getTickDuration();
            if (remainingMs > 0) {
                long nanos = (long) (remainingMs * 1_000_000.0);
                try {
                    Thread.sleep(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        tickEnds[tickCount % tickEnds.length] = System.nanoTime();
        tickCount++;
    }

    /** In lag mode the game speed stays at 20 and the server itself is slow; in slow mode it is the other way round. */
    private void apply() {
        currentTps = targetTps;
        lastJitterNanos = System.nanoTime();
        Bukkit.getServerTickManager().setTickRate(mode == Mode.SLOW ? currentTps : DEFAULT_TPS);
    }

    private boolean jitterActive() {
        return jitter > 0 && targetTps < DEFAULT_TPS;
    }

    private float jitterLow() {
        return round1(Math.max(MIN_TPS, targetTps * (1 - jitter / 100f)));
    }

    private float jitterHigh() {
        return round1(Math.min(MAX_TPS, targetTps * (1 + jitter / 100f)));
    }

    private static float round1(float value) {
        return Math.round(value * 10f) / 10f;
    }

    /** Once a second picks a new TPS around the target (jitter). */
    private void updateJitter() {
        long now = System.nanoTime();
        if (now - lastJitterNanos < JITTER_PERIOD_NANOS) {
            return;
        }
        lastJitterNanos = now;
        float next = targetTps;
        if (jitterActive()) {
            float low = jitterLow();
            float high = jitterHigh();
            next = round1(low + ThreadLocalRandom.current().nextFloat() * (high - low));
        }
        if (next != currentTps) {
            currentTps = next;
            if (mode == Mode.SLOW) {
                Bukkit.getServerTickManager().setTickRate(next);
            }
        }
    }

    private double actualTps() {
        int n = Math.min(tickCount, tickEnds.length);
        if (n < 2) {
            return DEFAULT_TPS;
        }
        long newest = tickEnds[(tickCount - 1) % tickEnds.length];
        long oldest = tickEnds[(tickCount - n) % tickEnds.length];
        return Math.min(DEFAULT_TPS, (n - 1) * 1_000_000_000.0 / (newest - oldest));
    }

    private void overrideBuiltinTps(PluginCommand command) {
        try {
            Map<String, Command> known = Bukkit.getCommandMap().getKnownCommands();
            if (known.get("tps") != command) {
                known.remove("tps");
                known.put("tps", command);
                Bukkit.getOnlinePlayers().forEach(Player::updateCommands);
            }
        } catch (Throwable t) {
            getLogger().warning(plain("log-override-failed", "error", t));
        }
    }

    // ---------------------------------------------------------------- settings

    private void loadSettings() {
        reloadConfig();
        float saved = (float) getConfig().getDouble("tps", DEFAULT_TPS);
        targetTps = Float.isNaN(saved) ? DEFAULT_TPS : Math.max(MIN_TPS, Math.min(MAX_TPS, saved));
        mode = Mode.parse(getConfig().getString("mode"));
        playerLag = getConfig().getBoolean("player-lag", true);
        jitter = Math.max(0, Math.min(MAX_JITTER, getConfig().getInt("jitter", DEFAULT_JITTER)));
        String code = getConfig().getString("language", DEFAULT_LANGUAGE);
        if (!loadLanguage(code)) {
            getLogger().warning("Unknown language '" + code + "', using English");
            loadLanguage(DEFAULT_LANGUAGE);
        }
    }

    private void save() {
        getConfig().set("tps", (double) targetTps);
        getConfig().set("mode", mode.id);
        getConfig().set("language", language);
        if (!getConfig().contains("player-lag", true)) {
            getConfig().set("player-lag", playerLag);
            getConfig().setComments("player-lag", PLAYER_LAG_COMMENT);
        }
        if (!getConfig().contains("jitter", true)) {
            getConfig().set("jitter", jitter);
            getConfig().setComments("jitter", JITTER_COMMENT);
        }
        saveConfig();
    }

    /** Loads lang/<code>.yml; missing keys fall back to the built-in text, then to English. */
    private boolean loadLanguage(String code) {
        if (code == null) {
            return false;
        }
        code = code.toLowerCase(Locale.ROOT).trim();
        File file = new File(getDataFolder(), "lang/" + code + ".yml");
        YamlConfiguration builtin = builtinLanguage(code);
        if (!code.matches("[a-z0-9_\\-]+") || (!file.exists() && builtin == null)) {
            return false;
        }
        Map<String, String> loaded = new HashMap<>();
        putAll(builtinLanguage(DEFAULT_LANGUAGE), loaded);
        putAll(builtin, loaded);
        if (file.exists()) {
            putAll(YamlConfiguration.loadConfiguration(file), loaded);
        }
        messages = loaded;
        language = code;
        return true;
    }

    private static void putAll(YamlConfiguration source, Map<String, String> into) {
        if (source == null) {
            return;
        }
        for (String key : source.getKeys(false)) {
            String value = source.getString(key);
            if (value != null) {
                into.put(key, value);
            }
        }
    }

    private YamlConfiguration builtinLanguage(String code) {
        try (InputStream in = getResource("lang/" + code + ".yml")) {
            return in == null ? null : YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private List<String> availableLanguages() {
        TreeSet<String> codes = new TreeSet<>(List.of(BUILTIN_LANGUAGES));
        File[] files = new File(getDataFolder(), "lang").listFiles((dir, name) -> name.endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                codes.add(file.getName().substring(0, file.getName().length() - 4).toLowerCase(Locale.ROOT));
            }
        }
        return new ArrayList<>(codes);
    }

    /** Message by key; placeholders are given as pairs: "tps", 20, "mode", "lag". */
    private String msg(String key, Object... placeholders) {
        String text = messages.getOrDefault(key, key);
        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            text = text.replace("{" + placeholders[i] + "}", String.valueOf(placeholders[i + 1]));
        }
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    /** Same as {@link #msg} but without colors, for the server log. */
    private String plain(String key, Object... placeholders) {
        return ChatColor.stripColor(msg(key, placeholders));
    }

    private String modeName() {
        return msg("mode-" + mode.id + "-name");
    }

    private String modeDescription() {
        return msg("mode-" + mode.id + "-description");
    }

    // ---------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            // /tps - just the current TPS, for everyone
            sender.sendMessage(msg("status-simple", "tps", String.format(Locale.ROOT, "%.1f", actualTps())));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("language")) {
            sub = "lang";
        }
        if (SUBCOMMANDS.contains(sub) && !sender.hasPermission("tpscontroller.command." + sub)) {
            sender.sendMessage(msg("no-permission"));
            return true;
        }
        switch (sub) {
            case "info" -> {
                sender.sendMessage(msg("status", "target", format(targetTps),
                        "actual", String.format(Locale.ROOT, "%.1f", actualTps()), "mode", modeName()));
                long delay = playerDelayMillis();
                sender.sendMessage(delay > 0 ? msg("status-player-lag", "delay", String.valueOf(delay)) : msg("status-player-lag-off"));
                sender.sendMessage(jitterActive()
                        ? msg("status-jitter", "jitter", String.valueOf(jitter), "low", format(jitterLow()), "high", format(jitterHigh()))
                        : msg("status-jitter-off"));
                sender.sendMessage(msg("status-language", "language", language));
            }
            case "set" -> {
                if (args.length < 2) {
                    sender.sendMessage(msg("usage-set", "label", label, "min", format(MIN_TPS), "max", format(MAX_TPS)));
                    return true;
                }
                float tps;
                try {
                    tps = Float.parseFloat(args[1].replace(',', '.'));
                } catch (NumberFormatException e) {
                    sender.sendMessage(msg("not-a-number", "value", args[1]));
                    return true;
                }
                if (Float.isNaN(tps) || tps < MIN_TPS || tps > MAX_TPS) {
                    sender.sendMessage(msg("out-of-range", "min", format(MIN_TPS), "max", format(MAX_TPS)));
                    return true;
                }
                setTps(sender, tps);
            }
            case "reset" -> setTps(sender, DEFAULT_TPS);
            case "mode" -> {
                if (args.length < 2) {
                    sender.sendMessage(msg("mode-current", "mode", modeName(), "description", modeDescription()));
                    sender.sendMessage(msg("mode-hint", "label", label));
                    return true;
                }
                Mode newMode = switch (args[1].toLowerCase(Locale.ROOT)) {
                    case "lag" -> Mode.LAG;
                    case "slow" -> Mode.SLOW;
                    default -> null;
                };
                if (newMode == null) {
                    sender.sendMessage(msg("mode-unknown"));
                    return true;
                }
                mode = newMode;
                apply();
                save();
                sender.sendMessage(msg("mode-current", "mode", modeName(), "description", modeDescription()));
                getLogger().info(plain("log-mode-set", "sender", sender.getName(), "mode", modeName()));
            }
            case "lang" -> {
                if (args.length < 2) {
                    sender.sendMessage(msg("language-current", "language", language,
                            "available", String.join(", ", availableLanguages())));
                    return true;
                }
                if (!loadLanguage(args[1])) {
                    sender.sendMessage(msg("language-unknown", "language", args[1],
                            "available", String.join(", ", availableLanguages())));
                    return true;
                }
                save();
                sender.sendMessage(msg("language-changed", "language", language));
            }
            case "reload" -> {
                loadSettings();
                apply();
                sender.sendMessage(msg("reload-done", "tps", format(targetTps), "mode", modeName(), "language", language));
            }
            default -> sender.sendMessage(msg("usage", "label", label));
        }
        return true;
    }

    private void setTps(CommandSender sender, float tps) {
        targetTps = tps;
        apply();
        save();
        sender.sendMessage(msg("tps-set", "tps", format(tps), "mode", modeName()));
        getLogger().info(plain("log-tps-set", "sender", sender.getName(), "tps", format(tps)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = List.of();
        if (args.length == 1) {
            options = SUBCOMMANDS.stream()
                    .filter(sub -> sender.hasPermission("tpscontroller.command." + sub))
                    .toList();
        } else if (args.length == 2 && sender.hasPermission("tpscontroller.command." + args[0].toLowerCase(Locale.ROOT))) {
            options = switch (args[0].toLowerCase(Locale.ROOT)) {
                case "set" -> List.of("1", "5", "10", "15", "20");
                case "mode" -> List.of("lag", "slow");
                case "lang", "language" -> availableLanguages();
                default -> List.of();
            };
        }
        List<String> result = new ArrayList<>();
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        for (String option : options) {
            if (option.startsWith(prefix)) {
                result.add(option);
            }
        }
        return result;
    }

    private static String format(float tps) {
        return tps == Math.floor(tps) ? String.valueOf((int) tps) : String.valueOf(tps);
    }

    private enum Mode {
        LAG("lag"),
        SLOW("slow");

        final String id;

        Mode(String id) {
            this.id = id;
        }

        static Mode parse(String value) {
            return value != null && "slow".equalsIgnoreCase(value.trim()) ? SLOW : LAG;
        }
    }
}
