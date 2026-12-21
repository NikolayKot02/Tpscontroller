package com.tpscontroller.paper;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.SimpleCommandMap;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * TPS Controller for Bukkit/Spigot, Paper (and forks like Purpur) and Folia, Minecraft 1.21 and newer.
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
    private static final String DEFAULT_LANGUAGE = "en";
    private static final String[] BUILTIN_LANGUAGES = {"en", "ru"};
    /** Subcommands; each needs tpscontroller.command.<name> (operators by default, LuckPerms-friendly). */
    private static final List<String> SUBCOMMANDS = List.of("info", "set", "reset", "mode", "lang", "ping", "reload");
    /** Modrinth loaders this one jar is published for. */
    private static final List<String> LOADERS = List.of("paper", "purpur", "folia", "spigot", "bukkit");
    /** Two calls closer than this are the same tick of a Folia region (another player in it). */
    private static final long SAME_TICK_NANOS = 20_000_000L;

    private final Platform platform = Platform.detect();
    /** When each region (Folia) or the server (Spigot) last finished a tick. */
    private final Map<Object, Long> tickMarks = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Object MAIN = new Object();

    private volatile float targetTps = DEFAULT_TPS;
    private volatile Mode mode = Mode.LAG;
    /** In lag mode, also hold back the players' packets (like a high ping). */
    private volatile boolean playerLag = true;
    private volatile boolean updateCheck = true;
    private UpdateChecker updates;
    private ScheduledExecutorService updateTimer;
    private volatile String announcedVersion;
    private static final long UPDATE_PERIOD_HOURS = 12;
    /** Ping modes: plugins/TpsController/ping-modes/*.yml, "TPS: delay in ms" per line. */
    private PingModes ping;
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
            getLogger().severe(plain("log-unsupported", "version", Platform.minecraftVersion()));
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        PluginCommand command = getCommand("tps");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
            // Paper, Spigot and Folia have a built-in /tps (display only). Replace it with ours,
            // otherwise our command is only available as /tpscontroller:tps.
            // Done after the server has fully started.
            platform.runGlobal(this, () -> overrideBuiltinTps(command));
        }

        getServer().getPluginManager().registerEvents(this, this);
        switch (platform) {
            // Paper: an event at the end of every tick
            case PAPER -> getServer().getPluginManager().registerEvents(new PaperTicks(this), this);
            // Spigot: a task that runs once every tick
            case SPIGOT -> Bukkit.getScheduler().runTaskTimer(this, this::paceMainTick, 1, 1);
            // Folia: the global region, plus every region that has a player (see onJoin)
            case FOLIA -> FoliaScheduling.startGlobal(this, this);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            installPlayerLag(player);
            if (platform == Platform.FOLIA) {
                FoliaScheduling.startForPlayer(this, player, this);
            }
        }
        getLogger().info("Running on " + platform.serverName() + " " + Platform.minecraftVersion());

        platform.runGlobal(this, () -> {
            apply();
            if (targetTps != DEFAULT_TPS) {
                getLogger().info(plain("log-restored", "tps", format(targetTps), "mode", modeName()));
            }
        });
        startUpdateChecks();
    }

    @Override
    public void onDisable() {
        stopUpdateChecks();
        if (isSupported()) {
            setTickRate(DEFAULT_TPS);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                PlayerLag.uninstall(packetListener(player));
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // nothing was installed
            }
        }
    }

    /** Supported versions: 1.21 and newer. */
    private static boolean isSupported() {
        return UpdateChecker.compare(Platform.minecraftVersion(), "1.21") >= 0;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        installPlayerLag(event.getPlayer());
        if (platform == Platform.FOLIA) {
            FoliaScheduling.startForPlayer(this, event.getPlayer(), this);
        }
        notifyUpdate(event.getPlayer());
    }

    /** Asks Modrinth for a newer version now and then every 12 hours (off the main thread). */
    private synchronized void startUpdateChecks() {
        stopUpdateChecks();
        if (!updateCheck) {
            return;
        }
        if (updates == null) {
            updates = new UpdateChecker(LOADERS, Platform.minecraftVersion(), getDescription().getVersion(), getLogger()::warning);
        }
        updateTimer = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "TPS Controller update check");
            thread.setDaemon(true);
            return thread;
        });
        updateTimer.scheduleAtFixedRate(() -> updates.check().thenAccept(update -> {
            if (update == null || update.version().equals(announcedVersion) || !isEnabled()) {
                return;
            }
            announcedVersion = update.version();
            getLogger().info(plain("update-log", "version", update.version(), "current", updates.currentVersion(), "url", update.url()));
            for (Player player : Bukkit.getOnlinePlayers()) {
                platform.runForPlayer(this, player, () -> notifyUpdate(player));
            }
        }), 5, UPDATE_PERIOD_HOURS * 3600, TimeUnit.SECONDS);
    }

    private synchronized void stopUpdateChecks() {
        if (updateTimer != null) {
            updateTimer.shutdownNow();
            updateTimer = null;
        }
    }

    /** Tells an admin (permission tpscontroller.update) that a newer version is out, with a link. */
    private void notifyUpdate(Player player) {
        UpdateChecker.Update update = updates == null || !updateCheck ? null : updates.latest();
        if (update == null || !player.hasPermission("tpscontroller.update")) {
            return;
        }
        player.sendMessage(msg("update-available", "version", update.version(), "current", updates.currentVersion()));
        if (platform == Platform.SPIGOT) {
            BungeeLinks.send(player, msg("update-download"), update.url());
        } else {
            AdventureLinks.send(player, msg("update-download"), update.url());
        }
    }

    /** How long the players' packets are held back now, in milliseconds, from the selected ping mode file. */
    private long playerDelayMillis() {
        if (mode != Mode.LAG || !playerLag) {
            return 0;
        }
        return ping.delayFor(targetTps);
    }

    /**
     * The player's packet listener (ServerGamePacketListenerImpl). Paper runs with Mojang names ("connection");
     * on Spigot the field names are obfuscated, so the field is found by its type: the one that leads to
     * the player's network channel.
     */
    private static Object packetListener(Player player) throws ReflectiveOperationException {
        Object handle = player.getClass().getMethod("getHandle").invoke(player);
        try {
            return handle.getClass().getField("connection").get(handle);
        } catch (NoSuchFieldException e) {
            for (Class<?> type = handle.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    String name = field.getType().getSimpleName();
                    if (Modifier.isStatic(field.getModifiers())
                            || !(name.contains("PacketListener") || name.contains("PlayerConnection"))) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object listener = field.get(handle);
                    if (listener != null && PlayerLag.findChannel(listener) != null) {
                        return listener;
                    }
                }
            }
            throw e;
        }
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
    void onTickEnd(double tickDurationMs) {
        updateJitter();
        if (mode == Mode.LAG && currentTps < DEFAULT_TPS) {
            double remainingMs = 1000.0 / currentTps - tickDurationMs;
            if (remainingMs > 0) {
                sleepNanos((long) (remainingMs * 1_000_000.0));
            }
        }
        recordTick();
    }

    /** Spigot: called once every tick; waits so that ticks are 1000 / TPS ms apart. */
    private void paceMainTick() {
        updateJitter();
        pace(MAIN);
        recordTick();
    }

    /**
     * Folia: called every tick of a region (once for every player in it) and of the global region.
     * The first call of a tick waits so that the region's ticks are 1000 / TPS ms apart; the others
     * in the same tick do nothing.
     */
    void paceRegion(Object region, boolean measure) {
        Long last = tickMarks.get(region);
        if (last != null && System.nanoTime() - last < SAME_TICK_NANOS) {
            return;
        }
        if (measure) {
            updateJitter();
        }
        pace(region);
        if (measure) {
            recordTick();
        }
    }

    private void pace(Object key) {
        Long last = tickMarks.get(key);
        if (last != null && mode == Mode.LAG && currentTps < DEFAULT_TPS) {
            long wait = (long) (1_000_000_000.0 / currentTps) - (System.nanoTime() - last);
            if (wait > 0) {
                sleepNanos(wait);
            }
        }
        tickMarks.put(key, System.nanoTime());
    }

    private static void sleepNanos(long nanos) {
        try {
            Thread.sleep(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void recordTick() {
        tickEnds[tickCount % tickEnds.length] = System.nanoTime();
        tickCount++;
    }

    /** In lag mode the game speed stays at 20 and the server itself is slow; in slow mode it is the other way round. */
    private void apply() {
        currentTps = targetTps;
        lastJitterNanos = System.nanoTime();
        setTickRate(mode == Mode.SLOW ? currentTps : DEFAULT_TPS);
    }

    /** Folia accepts a tick rate but ignores it (the regions tick on their own), so slow mode can't work there. */
    private boolean slowSupported() {
        return platform != Platform.FOLIA;
    }

    /** The game speed (slow mode). */
    private void setTickRate(float rate) {
        if (!slowSupported()) {
            return;
        }
        try {
            Bukkit.getServerTickManager().setTickRate(rate);
        } catch (UnsupportedOperationException | LinkageError e) {
            getLogger().warning("Could not change the game speed: " + e);
        }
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
    private synchronized void updateJitter() {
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
                setTickRate(next);
            }
        }
    }

    private synchronized double actualTps() {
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
            Map<String, Command> known = knownCommands();
            if (known.get("tps") != command) {
                known.remove("tps");
                known.put("tps", command);
                for (Player player : Bukkit.getOnlinePlayers()) {
                    platform.runForPlayer(this, player, player::updateCommands);
                }
            }
        } catch (Throwable t) {
            getLogger().warning(plain("log-override-failed", "error", t));
        }
    }

    /** The server's command map; Paper has a method for it, on Spigot it is a protected field. */
    @SuppressWarnings("unchecked")
    private static Map<String, Command> knownCommands() throws ReflectiveOperationException {
        Object map = Bukkit.getServer().getClass().getMethod("getCommandMap").invoke(Bukkit.getServer());
        try {
            return (Map<String, Command>) map.getClass().getMethod("getKnownCommands").invoke(map);
        } catch (NoSuchMethodException e) {
            Field field = SimpleCommandMap.class.getDeclaredField("knownCommands");
            field.setAccessible(true);
            return (Map<String, Command>) field.get(map);
        }
    }

    // ---------------------------------------------------------------- settings

    private void loadSettings() {
        if (ping == null) {
            ping = new PingModes(new File(getDataFolder(), "ping-modes").toPath(), getLogger()::warning);
        }
        ping.init();
        updateFiles();
        reloadConfig();
        float saved = (float) getConfig().getDouble("tps", DEFAULT_TPS);
        targetTps = Float.isNaN(saved) ? DEFAULT_TPS : Math.max(MIN_TPS, Math.min(MAX_TPS, saved));
        mode = Mode.parse(getConfig().getString("mode"));
        if (mode == Mode.SLOW && !slowSupported()) {
            getLogger().warning(plain("log-slow-unsupported", "server", platform.serverName()));
            mode = Mode.LAG;
        }
        playerLag = getConfig().getBoolean("player-lag", true);
        updateCheck = getConfig().getBoolean("update-check", true);
        String pingMode = getConfig().getString("ping-mode", PingModes.DEFAULT);
        if (!ping.load(pingMode)) {
            getLogger().warning("Unknown ping mode '" + pingMode + "', using " + PingModes.DEFAULT);
            ping.load(PingModes.DEFAULT);
        }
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
        getConfig().set("ping-mode", ping.current());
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

    /**
     * Adds what a newer version brought to config.yml and the language files: options and texts that
     * are missing get added with their comments, in the same order as in the plugin. Everything that is
     * already in the files stays as it is.
     */
    private void updateFiles() {
        YamlConfiguration builtinConfig = builtinYaml("config.yml");
        File configFile = new File(getDataFolder(), "config.yml");
        if (builtinConfig != null && configFile.exists()) {
            report(configFile, addMissing(configFile, builtinConfig, null));
        }
        YamlConfiguration english = builtinLanguage(DEFAULT_LANGUAGE);
        File[] files = new File(getDataFolder(), "lang").listFiles((dir, name) -> name.endsWith(".yml"));
        if (english == null || files == null) {
            return;
        }
        for (File file : files) {
            String code = file.getName().substring(0, file.getName().length() - 4).toLowerCase(Locale.ROOT);
            report(file, addMissing(file, english, builtinLanguage(code)));
        }
    }

    private void report(File file, int added) {
        if (added > 0) {
            getLogger().info("Added " + added + " new " + (added == 1 ? "entry" : "entries") + " to "
                    + getDataFolder().toPath().relativize(file.toPath()));
        }
    }

    /**
     * Adds the keys of {@code order} that the file does not have. The new values and comments come from
     * {@code values} if it has them (the built-in file of the same language), otherwise from {@code order}.
     *
     * @return how many keys were added
     */
    private int addMissing(File file, YamlConfiguration order, YamlConfiguration values) {
        YamlConfiguration current = new YamlConfiguration();
        try {
            current.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning("Could not read " + file + ", not updating it: " + e.getMessage());
            return 0;
        }
        int added = 0;
        for (String key : order.getKeys(false)) {
            if (!current.contains(key, true)) {
                added++;
            }
        }
        if (added == 0) {
            return 0;
        }
        YamlConfiguration result = new YamlConfiguration();
        result.options().setHeader(current.options().getHeader());
        result.options().setFooter(current.options().getFooter());
        for (String key : order.getKeys(false)) {
            if (current.contains(key, true)) {
                copy(current, result, key);
            } else if (values != null && values.contains(key, true)) {
                copy(values, result, key);
            } else {
                copy(order, result, key);
            }
        }
        for (String key : current.getKeys(false)) {
            if (!result.contains(key, true)) {
                copy(current, result, key);
            }
        }
        try {
            result.save(file);
        } catch (IOException e) {
            getLogger().warning("Could not update " + file + ": " + e.getMessage());
            return 0;
        }
        return added;
    }

    private static void copy(YamlConfiguration from, YamlConfiguration to, String key) {
        to.set(key, from.get(key));
        to.setComments(key, from.getComments(key));
        to.setInlineComments(key, from.getInlineComments(key));
    }

    private YamlConfiguration builtinYaml(String path) {
        try (InputStream in = getResource(path)) {
            return in == null ? null : YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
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
                sender.sendMessage(delay > 0 ? msg("status-player-lag", "delay", String.valueOf(delay), "ping-mode", ping.current()) : msg("status-player-lag-off"));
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
                if (newMode == Mode.SLOW && !slowSupported()) {
                    sender.sendMessage(msg("mode-slow-unsupported", "server", platform.serverName()));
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
            case "ping" -> {
                if (args.length < 2) {
                    sender.sendMessage(msg("ping-current", "ping-mode", ping.current(),
                            "available", String.join(", ", ping.available())));
                    return true;
                }
                if (!ping.load(args[1])) {
                    sender.sendMessage(msg("ping-unknown", "ping-mode", args[1],
                            "available", String.join(", ", ping.available())));
                    return true;
                }
                save();
                sender.sendMessage(msg("ping-changed", "ping-mode", ping.current()));
            }
            case "reload" -> {
                loadSettings();
                apply();
                startUpdateChecks();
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
                case "ping" -> ping.available();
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
