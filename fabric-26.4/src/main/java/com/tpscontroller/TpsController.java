package com.tpscontroller;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

public class TpsController implements ModInitializer {
    public static final String MOD_ID = "tpscontroller";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final float DEFAULT_TPS = 20.0f;
    public static final float MIN_TPS = 1.0f;
    public static final float MAX_TPS = 20.0f;
    public static final int DEFAULT_JITTER = 10;
    public static final int MAX_JITTER = 50;
    private static final long JITTER_PERIOD_NANOS = 1_000_000_000L;

    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);
    private static final Path CONFIG = DIR.resolve("config.properties");
    private static final Path OLD_CONFIG = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID + ".properties");

    private static final String[] CONFIG_KEYS = {"language", "tps", "mode", "player-lag", "ping-mode", "jitter", "update-check"};

    private static final Lang LANG = new Lang(DIR.resolve("lang"));
    private static final PingModes PING = new PingModes(DIR.resolve("ping-modes"), text -> LOGGER.warn("[TPS Controller] {}", text));

    private static volatile float targetTps = DEFAULT_TPS;
    private static volatile Mode mode = Mode.LAG;
    private static volatile boolean playerLag = true;
    private static volatile boolean updateCheck = true;
    private static UpdateChecker updates;
    private static ScheduledExecutorService updateTimer;
    private static volatile String announcedVersion;
    private static final long UPDATE_PERIOD_HOURS = 12;
    private static volatile int jitter = DEFAULT_JITTER;
    private static volatile float currentTps = DEFAULT_TPS;
    private static long lastJitterNanos;

    private static long tickStartNanos;
    private static final TickMeter METER = new TickMeter();

    @Override
    public void onInitialize() {
        LANG.init();
        PING.init();
        loadConfig();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));

        ServerTickEvents.START_SERVER_TICK.register(server -> tickStartNanos = System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            updateJitter(server);
            if (mode == Mode.LAG) {
                sleepRestOfTick(tickStartNanos, currentTps);
            }
            METER.onTick();
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            notifyUpdate(handler.player);
            if (!PlayerLag.install(handler, TpsController::playerDelayMillis)) {
                LOGGER.warn("[TPS Controller] Could not find the network connection of a player, player lag is off for them");
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> stopUpdateChecks());

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            apply(server);
            startUpdateChecks(server);
            if (targetTps != DEFAULT_TPS) {
                LOGGER.info("[TPS Controller] {}", plain(message("log.restored", format(targetTps), modeName())));
            }
        });
    }

    public static final String PERM_SHOW = "tpscontroller.command.tps";
    public static final String PERM_INFO = "tpscontroller.command.info";
    public static final String PERM_SET = "tpscontroller.command.set";
    public static final String PERM_RESET = "tpscontroller.command.reset";
    public static final String PERM_MODE = "tpscontroller.command.mode";
    public static final String PERM_LANG = "tpscontroller.command.lang";
    public static final String PERM_PING = "tpscontroller.command.ping";
    public static final String PERM_RELOAD = "tpscontroller.command.reload";
    public static final String PERM_UPDATE = "tpscontroller.update";
    private static final PermissionLevel ADMIN_LEVEL = PermissionLevel.GAMEMASTERS;

    private static Identifier id(String node) {
        return Identifier.fromNamespaceAndPath(MOD_ID, node.substring(MOD_ID.length() + 1).replace('.', '/'));
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tps")
                .requires(PermissionPredicates.require(id(PERM_SHOW), true))
                .executes(TpsController::show)
                .then(Commands.literal("info")
                        .requires(PermissionPredicates.require(id(PERM_INFO), ADMIN_LEVEL))
                        .executes(TpsController::info))
                .then(Commands.literal("set")
                        .requires(PermissionPredicates.require(id(PERM_SET), ADMIN_LEVEL))
                        .then(Commands.argument("tps", CommandCompat.floatArg(MIN_TPS, MAX_TPS))
                                .executes(ctx -> setTps(ctx, FloatArgumentType.getFloat(ctx, "tps")))))
                .then(Commands.literal("reset")
                        .requires(PermissionPredicates.require(id(PERM_RESET), ADMIN_LEVEL))
                        .executes(ctx -> setTps(ctx, DEFAULT_TPS)))
                .then(Commands.literal("mode")
                        .requires(PermissionPredicates.require(id(PERM_MODE), ADMIN_LEVEL))
                        .executes(TpsController::showMode)
                        .then(Commands.literal("lag").executes(ctx -> setMode(ctx, Mode.LAG)))
                        .then(Commands.literal("slow").executes(ctx -> setMode(ctx, Mode.SLOW))))
                .then(Commands.literal("lang")
                        .requires(PermissionPredicates.require(id(PERM_LANG), ADMIN_LEVEL))
                        .executes(TpsController::showLanguage)
                        .then(Commands.argument("language", CommandCompat.word())
                                .suggests(CommandCompat.suggestions((ctx, builder) -> {
                                    String typed = builder.getRemainingLowerCase();
                                    for (String code : LANG.available()) {
                                        if (code.startsWith(typed)) {
                                            builder.suggest(code);
                                        }
                                    }
                                    return builder.buildFuture();
                                }))
                                .executes(ctx -> setLanguage(ctx, StringArgumentType.getString(ctx, "language")))))
                .then(Commands.literal("ping")
                        .requires(PermissionPredicates.require(id(PERM_PING), ADMIN_LEVEL))
                        .executes(TpsController::showPingMode)
                        .then(Commands.argument("ping_mode", CommandCompat.word())
                                .suggests(CommandCompat.suggestions((ctx, builder) -> {
                                    String typed = builder.getRemainingLowerCase();
                                    for (String name : PING.available()) {
                                        if (name.startsWith(typed)) {
                                            builder.suggest(name);
                                        }
                                    }
                                    return builder.buildFuture();
                                }))
                                .executes(ctx -> setPingMode(ctx, StringArgumentType.getString(ctx, "ping_mode")))))
                .then(Commands.literal("reload")
                        .requires(PermissionPredicates.require(id(PERM_RELOAD), ADMIN_LEVEL))
                        .executes(TpsController::reload)));
    }

    private static void reply(CommandContext<CommandSourceStack> ctx, Component message, boolean broadcast) {
        ctx.getSource().sendSuccess(() -> message, broadcast);
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, message("status.simple", String.format(Locale.ROOT, "%.1f", METER.tps())), false);
        return (int) Math.round(METER.tps());
    }

    private static int info(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, message("status", format(targetTps), String.format(Locale.ROOT, "%.1f", METER.tps()), modeName()), false);
        long delay = playerDelayMillis();
        reply(ctx, delay > 0 ? message("status.player_lag", String.valueOf(delay), PING.current()) : message("status.player_lag.off"), false);
        reply(ctx, jitterActive() ? message("status.jitter", String.valueOf(jitter), format(jitterLow()), format(jitterHigh())) : message("status.jitter.off"), false);
        reply(ctx, message("status.language", languageName()), false);
        return (int) targetTps;
    }

    private static int showMode(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, message("mode.current", modeName(), modeDescription()), false);
        reply(ctx, message("mode.hint"), false);
        return 1;
    }

    private static int setTps(CommandContext<CommandSourceStack> ctx, float tps) {
        targetTps = tps;
        apply(ctx.getSource().getServer());
        saveConfig();
        reply(ctx, message("tps.set", format(tps), modeName()), true);
        return (int) tps;
    }

    private static int setMode(CommandContext<CommandSourceStack> ctx, Mode newMode) {
        mode = newMode;
        apply(ctx.getSource().getServer());
        saveConfig();
        reply(ctx, message("mode.current", modeName(), modeDescription()), true);
        return 1;
    }

    private static int showLanguage(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, message("language.current", languageName(), String.join(", ", LANG.available())), false);
        return 1;
    }

    private static int setLanguage(CommandContext<CommandSourceStack> ctx, String code) {
        if (!LANG.load(code)) {
            reply(ctx, message("language.unknown", code, String.join(", ", LANG.available())), false);
            return 0;
        }
        saveConfig();
        reply(ctx, message("language.changed", languageName()), true);
        return 1;
    }

    private static int showPingMode(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, message("ping.current", PING.current(), String.join(", ", PING.available())), false);
        return 1;
    }

    private static int setPingMode(CommandContext<CommandSourceStack> ctx, String name) {
        if (!PING.load(name)) {
            reply(ctx, message("ping.unknown", name, String.join(", ", PING.available())), false);
            return 0;
        }
        saveConfig();
        reply(ctx, message("ping.changed", PING.current()), true);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        LANG.init();
        PING.init();
        loadConfig();
        apply(ctx.getSource().getServer());
        startUpdateChecks(ctx.getSource().getServer());
        reply(ctx, message("reload.done", format(targetTps), modeName(), languageName()), true);
        return 1;
    }

    private static synchronized void startUpdateChecks(MinecraftServer server) {
        stopUpdateChecks();
        if (!updateCheck || !server.isDedicatedServer()) {
            return;
        }
        if (updates == null) {
            String version = FabricLoader.getInstance().getModContainer(MOD_ID)
                    .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("0");
            String game = FabricLoader.getInstance().getModContainer("minecraft")
                    .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
            updates = new UpdateChecker(List.of("fabric"), game, version, text -> LOGGER.warn("[TPS Controller] {}", text));
        }
        updateTimer = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "TPS Controller update check");
            thread.setDaemon(true);
            return thread;
        });
        updateTimer.scheduleAtFixedRate(() -> updates.check().thenAccept(update -> {
            if (update == null || update.version().equals(announcedVersion)) {
                return;
            }
            announcedVersion = update.version();
            LOGGER.info("[TPS Controller] {}", plain(message("update.log", update.version(), updates.currentVersion(), update.url())));
            server.execute(() -> {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    notifyUpdate(player);
                }
            });
        }), 5, UPDATE_PERIOD_HOURS * 3600, TimeUnit.SECONDS);
    }

    private static synchronized void stopUpdateChecks() {
        if (updateTimer != null) {
            updateTimer.shutdownNow();
            updateTimer = null;
        }
    }

    private static void notifyUpdate(ServerPlayer player) {
        UpdateChecker.Update update = updates == null || !updateCheck ? null : updates.latest();
        if (update == null || !player.checkPermission(id(PERM_UPDATE), ADMIN_LEVEL)) {
            return;
        }
        player.sendSystemMessage(message("update.available", update.version(), updates.currentVersion()));
        player.sendSystemMessage(message("update.download").withStyle(style -> style
                .withClickEvent(new ClickEvent.OpenUrl(URI.create(update.url())))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(update.url())))));
    }

    public static MutableComponent message(String key, Object... args) {
        String fullKey = "tpscontroller." + key;
        if (LANG.isAuto()) {
            return Component.translatableWithFallback(fullKey, LANG.pattern(fullKey), args);
        }
        Object[] plainArgs = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            plainArgs[i] = args[i] instanceof Component text ? text.getString() : args[i];
        }
        return Component.literal(LANG.format(fullKey, plainArgs));
    }

    private static String plain(Component text) {
        return text.getString().replaceAll("§.", "");
    }

    private static Component modeName() {
        return message("mode." + mode.id + ".name");
    }

    private static Component modeDescription() {
        return message("mode." + mode.id + ".description");
    }

    private static Object languageName() {
        return LANG.isAuto() ? message("language.auto") : LANG.setting();
    }

    public static float targetTps() {
        return targetTps;
    }

    public static boolean slowMode() {
        return mode == Mode.SLOW;
    }

    public static String language() {
        return LANG.setting();
    }

    public static java.util.List<String> languages() {
        return LANG.available();
    }

    public static void update(float tps, boolean slow, String language, MinecraftServer server) {
        targetTps = Math.max(MIN_TPS, Math.min(MAX_TPS, tps));
        mode = slow ? Mode.SLOW : Mode.LAG;
        if (!LANG.load(language)) {
            LANG.load(Lang.AUTO);
        }
        saveConfig();
        if (server != null) {
            server.execute(() -> apply(server));
        }
    }

    private static void apply(MinecraftServer server) {
        currentTps = targetTps;
        lastJitterNanos = System.nanoTime();
        server.tickRateManager().setTickRate(mode == Mode.SLOW ? currentTps : DEFAULT_TPS);
    }

    private static boolean jitterActive() {
        return jitter > 0 && targetTps < DEFAULT_TPS;
    }

    private static float jitterLow() {
        return round1(Math.max(MIN_TPS, targetTps * (1 - jitter / 100f)));
    }

    private static float jitterHigh() {
        return round1(Math.min(MAX_TPS, targetTps * (1 + jitter / 100f)));
    }

    private static float round1(float value) {
        return Math.round(value * 10f) / 10f;
    }

    private static void updateJitter(MinecraftServer server) {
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
                server.tickRateManager().setTickRate(next);
            }
        }
    }

    private static String format(float tps) {
        return tps == Math.floor(tps) ? String.valueOf((int) tps) : String.valueOf(tps);
    }

    private static void loadConfig() {
        Path file = Files.exists(CONFIG) ? CONFIG : OLD_CONFIG;
        Properties props = new Properties();
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                props.load(reader);
            } catch (IOException e) {
                LOGGER.warn("[TPS Controller] Could not read {}: {}", file, e.getMessage());
            }
        }
        try {
            float tps = Float.parseFloat(props.getProperty("tps", String.valueOf(DEFAULT_TPS)).trim());
            targetTps = Float.isNaN(tps) ? DEFAULT_TPS : Math.max(MIN_TPS, Math.min(MAX_TPS, tps));
        } catch (NumberFormatException e) {
            targetTps = DEFAULT_TPS;
        }
        mode = Mode.parse(props.getProperty("mode"));
        playerLag = !"false".equalsIgnoreCase(props.getProperty("player-lag", "true").trim());
        updateCheck = !"false".equalsIgnoreCase(props.getProperty("update-check", "true").trim());
        String pingMode = props.getProperty("ping-mode", PingModes.DEFAULT);
        if (!PING.load(pingMode)) {
            LOGGER.warn("[TPS Controller] Unknown ping mode '{}', using {}", pingMode, PingModes.DEFAULT);
            PING.load(PingModes.DEFAULT);
        }
        try {
            int value = Integer.parseInt(props.getProperty("jitter", String.valueOf(DEFAULT_JITTER)).trim().replace("%", ""));
            jitter = Math.max(0, Math.min(MAX_JITTER, value));
        } catch (NumberFormatException e) {
            jitter = DEFAULT_JITTER;
        }
        String language = props.getProperty("language", Lang.AUTO);
        if (!LANG.load(language)) {
            LOGGER.warn("[TPS Controller] Unknown language '{}', using auto", language);
            LANG.load(Lang.AUTO);
        }
        boolean missing = false;
        for (String key : CONFIG_KEYS) {
            missing |= !props.containsKey(key);
        }
        if (Files.notExists(CONFIG) || missing) {
            if (Files.exists(CONFIG)) {
                LOGGER.info("[TPS Controller] Added the new options to {}", CONFIG.getFileName());
            }
            saveConfig();
        }
    }

    private static void saveConfig() {
        String text = """
                # TPS Controller configuration
                # You can edit this file and run /tps reload, or use the /tps commands.

                # Message language:
                #   auto  - every player who has the mod sees messages in their own Minecraft language
                #           (players without the mod and the console see English)
                #   en_us, ru_ru, ... - everyone sees this language
                #   your own: copy lang/en_us.json to e.g. lang/de_de.json, translate it and set de_de
                language=%s

                # Target TPS, from %s to %s
                tps=%s

                # Mode:
                #   lag  - the server stutters like an overloaded one (rubber-banding, teleporting mobs)
                #   slow - the game runs smoothly but slower, like slow motion
                mode=%s

                # Player lag (lag mode only): players' actions reach the server late, like a high ping,
                # so chests open, hits land and blocks break with a delay. How long: see ping-mode below.
                #   true  - players lag too
                #   false - only the world lags (mobs, redstone, plants), players act at once
                player-lag=%s

                # Ping mode: how long the players' actions are delayed at each TPS, from a file in the
                # ping-modes folder. Built in: default, light (half the lag), heavy (twice the lag).
                # Your own: copy ping-modes/default.yml to e.g. ping-modes/my-mode.yml, change the
                # numbers and set my-mode here or with /tps ping my-mode.
                ping-mode=%s

                # Jitter: the TPS jumps around the target, a new value every second, in percent of the target.
                # 10 means 10 TPS jumps between 9 and 11, 5 TPS between 4.5 and 5.5 (never above 20 or below 1).
                # 0 turns it off. At 20 TPS the server always runs at a steady 20. From 0 to %s.
                jitter=%s

                # Update check: once every 12 hours ask Modrinth whether a newer version is out.
                # If so, it is written to the server log, and admins (operators or the permission
                # tpscontroller.update) get a message with a download link when they join.
                #   true  - check for updates
                #   false - never check
                update-check=%s
                """.formatted(LANG.setting(), format(MIN_TPS), format(MAX_TPS), format(targetTps), mode.id, playerLag, PING.current(), MAX_JITTER, jitter, updateCheck);
        try {
            Files.createDirectories(DIR);
            Files.writeString(CONFIG, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[TPS Controller] Could not save {}: {}", CONFIG, e.getMessage());
        }
    }

    static long playerDelayMillis() {
        if (mode != Mode.LAG || !playerLag) {
            return 0;
        }
        return PING.delayFor(targetTps);
    }

    private static void sleepRestOfTick(long tickStartNanos, float tps) {
        if (tps >= DEFAULT_TPS) {
            return;
        }
        long remaining = (long) (1_000_000_000.0 / tps) - (System.nanoTime() - tickStartNanos);
        if (remaining <= 0) {
            return;
        }
        try {
            Thread.sleep(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    enum Mode {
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

    static final class TickMeter {
        private final long[] ends = new long[20];
        private int count;

        synchronized void onTick() {
            ends[count % ends.length] = System.nanoTime();
            count++;
        }

        synchronized double tps() {
            int n = Math.min(count, ends.length);
            if (n < 2) {
                return DEFAULT_TPS;
            }
            long newest = ends[(count - 1) % ends.length];
            long oldest = ends[(count - n) % ends.length];
            return Math.min(DEFAULT_TPS, (n - 1) * 1_000_000_000.0 / (newest - oldest));
        }
    }
}
