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
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * TPS Controller: the /tps command sets the server TPS.
 *
 * /tps                  - show the current TPS (everyone)
 * /tps info             - target and actual TPS, mode and language
 * /tps set <tps>        - set TPS (1..20)
 * /tps reset            - back to the default 20 TPS
 * /tps mode lag|slow    - lag (like an overloaded server) or smooth slow motion
 * /tps lang <language>  - change the message language
 * /tps reload           - reload the config and language files
 *
 * All commands except /tps need operator rights or the matching permission node (LuckPerms).
 *
 * Settings: config/tpscontroller/config.properties, custom languages: config/tpscontroller/lang/
 */
public class TpsController implements ModInitializer {
    public static final String MOD_ID = "tpscontroller";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final float DEFAULT_TPS = 20.0f;
    public static final float MIN_TPS = 1.0f;
    public static final float MAX_TPS = 20.0f;

    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);
    private static final Path CONFIG = DIR.resolve("config.properties");
    /** Config file of versions before 1.5.0, migrated on first start. */
    private static final Path OLD_CONFIG = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID + ".properties");

    private static final Lang LANG = new Lang(DIR.resolve("lang"));

    private static volatile float targetTps = DEFAULT_TPS;
    private static volatile Mode mode = Mode.LAG;
    /** In lag mode, also hold back the players' packets (like a high ping). */
    private static volatile boolean playerLag = true;

    private static long tickStartNanos;
    private static final TickMeter METER = new TickMeter();

    @Override
    public void onInitialize() {
        LANG.init();
        loadConfig();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));

        ServerTickEvents.START_SERVER_TICK.register(server -> tickStartNanos = System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (mode == Mode.LAG) {
                // The tick is made artificially longer while clients don't know about it:
                // this gives real lag (rubber-banding, teleporting mobs, blocks coming back).
                sleepRestOfTick(tickStartNanos, targetTps);
            }
            METER.onTick();
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (!PlayerLag.install(handler, TpsController::playerDelayMillis)) {
                LOGGER.warn("[TPS Controller] Could not find the network connection of a player, player lag is off for them");
            }
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            apply(server);
            if (targetTps != DEFAULT_TPS) {
                LOGGER.info("[TPS Controller] {}", plain(message("log.restored", format(targetTps), modeName())));
            }
        });
    }

    /**
     * Permission nodes (work with LuckPerms and any other permissions mod via Fabric API's permission API).
     * Without a permissions mod: /tps is available to everyone, everything else to operators.
     */
    public static final String PERM_SHOW = "tpscontroller.command.tps";
    public static final String PERM_INFO = "tpscontroller.command.info";
    public static final String PERM_SET = "tpscontroller.command.set";
    public static final String PERM_RESET = "tpscontroller.command.reset";
    public static final String PERM_MODE = "tpscontroller.command.mode";
    public static final String PERM_LANG = "tpscontroller.command.lang";
    public static final String PERM_RELOAD = "tpscontroller.command.reload";
    /** Operator level needed for admin commands when no permissions mod is installed. */
    private static final PermissionLevel ADMIN_LEVEL = PermissionLevel.GAMEMASTERS;

    /** "tpscontroller.command.set" -> tpscontroller:command/set (LuckPerms turns it back into the same node). */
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
                .then(Commands.literal("reload")
                        .requires(PermissionPredicates.require(id(PERM_RELOAD), ADMIN_LEVEL))
                        .executes(TpsController::reload)));
    }

    private static void reply(CommandContext<CommandSourceStack> ctx, Component message, boolean broadcast) {
        ctx.getSource().sendSuccess(() -> message, broadcast);
    }

    /** /tps - just the current TPS, for everyone. */
    private static int show(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, message("status.simple", String.format(Locale.ROOT, "%.1f", METER.tps())), false);
        return (int) Math.round(METER.tps());
    }

    /** /tps info - target and actual TPS, mode, language (admins). */
    private static int info(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, message("status", format(targetTps), String.format(Locale.ROOT, "%.1f", METER.tps()), modeName()), false);
        long delay = playerDelayMillis();
        reply(ctx, delay > 0 ? message("status.player_lag", String.valueOf(delay)) : message("status.player_lag.off"), false);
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

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        LANG.init();
        loadConfig();
        apply(ctx.getSource().getServer());
        reply(ctx, message("reload.done", format(targetTps), modeName(), languageName()), true);
        return 1;
    }

    // ---------------------------------------------------------------- messages

    /**
     * A message by key (without the "tpscontroller." prefix).
     * In "auto" mode it is translatable: every player who has the mod sees it in their own Minecraft
     * language, everyone else (and the console) sees English. With a fixed language it is plain text.
     */
    public static Component message(String key, Object... args) {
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

    // ---------------------------------------------------------------- API for the settings screen

    public static float targetTps() {
        return targetTps;
    }

    public static boolean slowMode() {
        return mode == Mode.SLOW;
    }

    /** "auto" or a language code. */
    public static String language() {
        return LANG.setting();
    }

    public static java.util.List<String> languages() {
        return LANG.available();
    }

    /**
     * Saves new settings to the config and applies them to the running server, if any
     * (in singleplayer: the integrated server).
     */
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

    /** In lag mode the game speed stays at 20 and the server itself is slow; in slow mode it is the other way round. */
    private static void apply(MinecraftServer server) {
        server.tickRateManager().setTickRate(mode == Mode.SLOW ? targetTps : DEFAULT_TPS);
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
        String language = props.getProperty("language", Lang.AUTO);
        if (!LANG.load(language)) {
            LOGGER.warn("[TPS Controller] Unknown language '{}', using auto", language);
            LANG.load(Lang.AUTO);
        }
        if (Files.notExists(CONFIG)) {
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
                # so chests open, hits land and blocks break with a delay:
                # 10 TPS - 200 ms, 5 TPS - 500 ms, 2 TPS - 800 ms, 1 TPS - 1 s, 20 TPS - none.
                #   true  - players lag too
                #   false - only the world lags (mobs, redstone, plants), players act at once
                player-lag=%s
                """.formatted(LANG.setting(), format(MIN_TPS), format(MAX_TPS), format(targetTps), mode.id, playerLag);
        try {
            Files.createDirectories(DIR);
            Files.writeString(CONFIG, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[TPS Controller] Could not save {}: {}", CONFIG, e.getMessage());
        }
    }

    /**
     * How long the players' packets are held back now, in milliseconds.
     * Fixed points: 20 TPS - none, 10 TPS - 200 ms, 5 TPS - 500 ms, 2 TPS - 800 ms, 1 TPS - 1 s;
     * between them the delay changes smoothly.
     */
    static long playerDelayMillis() {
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

    /** Sleeps for the rest of the tick so that the whole tick lasts 1/tps seconds. */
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

    /** Real TPS measured from the time of the last ticks. */
    static final class TickMeter {
        private final long[] ends = new long[100];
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
