package com.tpscontroller;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.FloatArgument;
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
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * TPS Controller: команда /tps позволяет задать TPS сервера.
 *
 * /tps                — показать TPS и режим
 * /tps set <tps>      — установить TPS (1..20)
 * /tps reset          — вернуть стандартные 20 TPS
 * /tps mode lag|slow  — режим: лаги (как перегруженный сервер) или плавное замедление
 *
 * Настройки сохраняются между перезапусками.
 */
public class TpsController implements ModInitializer {
    public static final String MOD_ID = "tpscontroller";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final float DEFAULT_TPS = 20.0f;
    public static final float MIN_TPS = 1.0f;
    public static final float MAX_TPS = 20.0f;

    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID + ".properties");

    private static volatile float targetTps = DEFAULT_TPS;
    private static volatile Mode mode = Mode.LAG;

    private static long tickStartNanos;
    private static final TickMeter METER = new TickMeter();

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));

        ServerTickEvents.START_SERVER_TICK.register(server -> tickStartNanos = System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (mode == Mode.LAG) {
                // Тик искусственно длится дольше, а клиенты об этом не знают:
                // получаются настоящие лаги (откаты, телепорты мобов, задержка блоков).
                Lag.sleepRestOfTick(tickStartNanos, targetTps);
            }
            METER.onTick();
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            loadConfig();
            apply(server);
            if (targetTps != DEFAULT_TPS) {
                LOGGER.info("[TPS Controller] Восстановлен TPS: {} (режим: {})", format(targetTps), mode.title);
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
                        .then(Commands.literal("slow").executes(ctx -> setMode(ctx, Mode.SLOW)))));
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendSuccess(() -> Component.literal(
                "§aЦелевой TPS: §f" + format(targetTps)
                        + " §7| §aФактический: §f" + String.format(Locale.ROOT, "%.1f", METER.tps())
                        + " §7| §aРежим: §f" + mode.title), false);
        return (int) targetTps;
    }

    private static int showMode(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendSuccess(() -> Component.literal("§aРежим: §f" + mode.title + " §7— " + mode.description
                + "\n§7Переключить: /tps mode lag | /tps mode slow"), false);
        return 1;
    }

    private static int setTps(CommandContext<CommandSourceStack> ctx, float tps) {
        targetTps = tps;
        apply(ctx.getSource().getServer());
        saveConfig();
        ctx.getSource().sendSuccess(() -> Component.literal("§aTPS сервера установлен на §f" + format(tps)
                + " §7(режим: " + mode.title + ")"), true);
        return (int) tps;
    }

    private static int setMode(CommandContext<CommandSourceStack> ctx, Mode newMode) {
        mode = newMode;
        apply(ctx.getSource().getServer());
        saveConfig();
        ctx.getSource().sendSuccess(() -> Component.literal("§aРежим: §f" + newMode.title + " §7— " + newMode.description), true);
        return 1;
    }

    /** В режиме лагов скорость игры остаётся 20, а тормозит сам сервер; в режиме замедления — наоборот. */
    private static void apply(MinecraftServer server) {
        server.tickRateManager().setTickRate(mode == Mode.SLOW ? targetTps : DEFAULT_TPS);
    }

    private static String format(float tps) {
        return tps == Math.floor(tps) ? String.valueOf((int) tps) : String.valueOf(tps);
    }

    private static void loadConfig() {
        if (!Files.exists(CONFIG)) {
            return;
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(CONFIG)) {
            props.load(reader);
            float tps = Float.parseFloat(props.getProperty("tps", String.valueOf(DEFAULT_TPS)));
            targetTps = Float.isNaN(tps) ? DEFAULT_TPS : Math.max(MIN_TPS, Math.min(MAX_TPS, tps));
            mode = Mode.parse(props.getProperty("mode"));
        } catch (IOException | NumberFormatException e) {
            LOGGER.warn("[TPS Controller] Не удалось прочитать {}: {}", CONFIG, e.getMessage());
        }
    }

    private static void saveConfig() {
        Properties props = new Properties();
        props.setProperty("tps", String.valueOf(targetTps));
        props.setProperty("mode", mode.name().toLowerCase(Locale.ROOT));
        try {
            Files.createDirectories(CONFIG.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG)) {
                props.store(writer, "TPS Controller (mode: lag | slow)");
            }
        } catch (IOException e) {
            LOGGER.warn("[TPS Controller] Не удалось сохранить {}: {}", CONFIG, e.getMessage());
        }
    }

    enum Mode {
        LAG("лаги", "сервер тормозит как перегруженный: откаты, телепорты мобов, задержка блоков"),
        SLOW("замедление", "игра плавно идёт медленнее, как замедленная съёмка");

        final String title;
        final String description;

        Mode(String title, String description) {
            this.title = title;
            this.description = description;
        }

        static Mode parse(String value) {
            return "slow".equalsIgnoreCase(value) ? SLOW : LAG;
        }
    }

    static final class Lag {
        /** Досыпает остаток тика, чтобы весь тик длился 1/tps секунды. */
        static void sleepRestOfTick(long tickStartNanos, float tps) {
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
    }

    /** Реальный TPS по времени последних тиков. */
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
