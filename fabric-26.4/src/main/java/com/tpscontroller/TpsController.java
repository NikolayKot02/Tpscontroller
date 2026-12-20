package com.tpscontroller;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.FloatArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.commands.CommandPermissionLevels;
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
 * /tps                  - show TPS and mode
 * /tps set <tps>        - set TPS (1..20)
 * /tps reset            - back to the default 20 TPS
 * /tps mode lag|slow    - lag (like an overloaded server) or smooth slow motion
 * /tps lang <language>  - change the message language
 * /tps reload           - reload the config and language files
 *
 * Settings: config/tpscontroller/config.properties, languages: config/tpscontroller/lang/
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

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            apply(server);
            if (targetTps != DEFAULT_TPS) {
                LOGGER.info("[TPS Controller] {}", LANG.plain("log.restored", "tps", format(targetTps), "mode", modeName()));
            }
        });
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tps")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .executes(TpsController::show)
                .then(Commands.literal("set")
                        .then(Commands.argument("tps", FloatArgument.floatArg(MIN_TPS, MAX_TPS))
                                .executes(ctx -> setTps(ctx, FloatArgument.getFloat(ctx, "tps")))))
                .then(Commands.literal("reset")
                        .executes(ctx -> setTps(ctx, DEFAULT_TPS)))
                .then(Commands.literal("mode")
                        .executes(TpsController::showMode)
                        .then(Commands.literal("lag").executes(ctx -> setMode(ctx, Mode.LAG)))
                        .then(Commands.literal("slow").executes(ctx -> setMode(ctx, Mode.SLOW))))
                .then(Commands.literal("lang")
                        .executes(TpsController::showLanguage)
                        .then(Commands.argument("language", StringArgument.word())
                                .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                                    String typed = builder.getRemainingLowerCase();
                                    for (String code : LANG.availableList()) {
                                        if (code.startsWith(typed)) {
                                            builder.suggest(code);
                                        }
                                    }
                                    return builder.buildFuture();
                                }))
                                .executes(ctx -> setLanguage(ctx, StringArgument.getString(ctx, "language")))))
                .then(Commands.literal("reload")
                        .executes(TpsController::reload)));
    }

    private static void reply(CommandContext<CommandSourceStack> ctx, String message, boolean broadcast) {
        ctx.getSource().sendSuccess(() -> Component.literal(message), broadcast);
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, LANG.get("status", "target", format(targetTps),
                "actual", String.format(Locale.ROOT, "%.1f", METER.tps()), "mode", modeName()), false);
        return (int) targetTps;
    }

    private static int showMode(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, LANG.get("mode.current", "mode", modeName(), "description", modeDescription())
                + "\n" + LANG.get("mode.hint"), false);
        return 1;
    }

    private static int setTps(CommandContext<CommandSourceStack> ctx, float tps) {
        targetTps = tps;
        apply(ctx.getSource().getServer());
        saveConfig();
        reply(ctx, LANG.get("tps.set", "tps", format(tps), "mode", modeName()), true);
        return (int) tps;
    }

    private static int setMode(CommandContext<CommandSourceStack> ctx, Mode newMode) {
        mode = newMode;
        apply(ctx.getSource().getServer());
        saveConfig();
        reply(ctx, LANG.get("mode.current", "mode", modeName(), "description", modeDescription()), true);
        return 1;
    }

    private static int showLanguage(CommandContext<CommandSourceStack> ctx) {
        reply(ctx, LANG.get("language.current", "language", LANG.current(), "available", LANG.available()), false);
        return 1;
    }

    private static int setLanguage(CommandContext<CommandSourceStack> ctx, String code) {
        if (!LANG.load(code)) {
            reply(ctx, LANG.get("language.unknown", "language", code, "available", LANG.available()), false);
            return 0;
        }
        saveConfig();
        reply(ctx, LANG.get("language.changed", "language", LANG.current()), true);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        LANG.init();
        loadConfig();
        apply(ctx.getSource().getServer());
        reply(ctx, LANG.get("reload.done", "tps", format(targetTps), "mode", modeName(), "language", LANG.current()), true);
        return 1;
    }

    // ---------------------------------------------------------------- API for the settings screen

    public static float targetTps() {
        return targetTps;
    }

    public static boolean slowMode() {
        return mode == Mode.SLOW;
    }

    public static String language() {
        return LANG.current();
    }

    public static java.util.List<String> languages() {
        java.util.List<String> list = new java.util.ArrayList<>();
        LANG.availableList().forEach(list::add);
        return list;
    }

    /** Translated text for the settings screen, without colors. */
    public static String text(String key, Object... placeholders) {
        return LANG.plain(key, placeholders);
    }

    /**
     * Saves new settings to the config and applies them to the running server, if any
     * (in singleplayer: the integrated server).
     */
    public static void update(float tps, boolean slow, String language, MinecraftServer server) {
        targetTps = Math.max(MIN_TPS, Math.min(MAX_TPS, tps));
        mode = slow ? Mode.SLOW : Mode.LAG;
        if (!LANG.load(language)) {
            LANG.load(Lang.DEFAULT);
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

    private static String modeName() {
        return LANG.get("mode." + mode.id + ".name");
    }

    private static String modeDescription() {
        return LANG.get("mode." + mode.id + ".description");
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
        String language = props.getProperty("language", Lang.DEFAULT).trim();
        if (!LANG.load(language)) {
            LOGGER.warn("[TPS Controller] Unknown language '{}', using English", language);
            LANG.load(Lang.DEFAULT);
        }
        if (Files.notExists(CONFIG)) {
            saveConfig();
        }
    }

    private static void saveConfig() {
        String text = """
                # TPS Controller configuration
                # You can edit this file and run /tps reload, or use the /tps commands.

                # Message language: a file name from the lang folder (en, ru, or your own, e.g. de -> lang/de.properties)
                language=%s

                # Target TPS, from %s to %s
                tps=%s

                # Mode:
                #   lag  - the server stutters like an overloaded one (rubber-banding, teleporting mobs)
                #   slow - the game runs smoothly but slower, like slow motion
                mode=%s
                """.formatted(LANG.current(), format(MIN_TPS), format(MAX_TPS), format(targetTps), mode.id);
        try {
            Files.createDirectories(DIR);
            Files.writeString(CONFIG, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[TPS Controller] Could not save {}: {}", CONFIG, e.getMessage());
        }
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
