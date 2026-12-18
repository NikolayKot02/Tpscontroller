package com.tpscontroller;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.FloatArgument;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * TPS Controller: команда /tps позволяет задать скорость тиков сервера.
 *
 * /tps            — показать текущий TPS
 * /tps set <tps>  — установить TPS (1..10000), сохраняется между перезапусками
 * /tps reset      — вернуть стандартные 20 TPS
 */
public class TpsController implements ModInitializer {
    public static final String MOD_ID = "tpscontroller";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final float DEFAULT_TPS = 20.0f;
    public static final float MIN_TPS = 1.0f;
    public static final float MAX_TPS = 10000.0f;

    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID + ".properties");

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));

        // Восстанавливаем сохранённый TPS при запуске сервера (или мира в одиночной игре).
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            float tps = loadTps();
            if (tps != DEFAULT_TPS) {
                applyTps(server, tps);
                LOGGER.info("[TPS Controller] Восстановлен TPS: {}", format(tps));
            }
        });
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tps")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .executes(TpsController::showTps)
                .then(Commands.literal("set")
                        .then(Commands.argument("tps", FloatArgument.floatArg(MIN_TPS, MAX_TPS))
                                .executes(ctx -> setTps(ctx, FloatArgument.getFloat(ctx, "tps")))))
                .then(Commands.literal("reset")
                        .executes(ctx -> setTps(ctx, DEFAULT_TPS))));
    }

    private static int showTps(CommandContext<CommandSourceStack> ctx) {
        MinecraftServer server = ctx.getSource().getServer();
        ServerTickRateManager manager = server.tickRateManager();
        float target = manager.tickrate();
        // Реальный TPS по среднему времени тика (не может превышать целевой).
        double mspt = server.getAverageTickTimeNanos() / 1_000_000.0;
        double actual = mspt > 0 ? Math.min(target, 1000.0 / mspt) : target;
        ctx.getSource().sendSuccess(() -> Component.literal(
                "§aЦелевой TPS: §f" + format(target)
                        + " §7| §aФактический: §f" + String.format("%.1f", actual)
                        + " §7(" + String.format("%.2f", mspt) + " мс/тик)"), false);
        return (int) target;
    }

    private static int setTps(CommandContext<CommandSourceStack> ctx, float tps) {
        applyTps(ctx.getSource().getServer(), tps);
        saveTps(tps);
        ctx.getSource().sendSuccess(() -> Component.literal("§aTPS сервера установлен на §f" + format(tps)), true);
        return (int) tps;
    }

    private static void applyTps(MinecraftServer server, float tps) {
        server.tickRateManager().setTickRate(tps);
    }

    private static String format(float tps) {
        return tps == Math.floor(tps) ? String.valueOf((int) tps) : String.valueOf(tps);
    }

    private static float loadTps() {
        if (!Files.exists(CONFIG)) {
            return DEFAULT_TPS;
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(CONFIG)) {
            props.load(reader);
            float tps = Float.parseFloat(props.getProperty("tps", String.valueOf(DEFAULT_TPS)));
            return Math.max(MIN_TPS, Math.min(MAX_TPS, tps));
        } catch (IOException | NumberFormatException e) {
            LOGGER.warn("[TPS Controller] Не удалось прочитать {}: {}", CONFIG, e.getMessage());
            return DEFAULT_TPS;
        }
    }

    private static void saveTps(float tps) {
        Properties props = new Properties();
        props.setProperty("tps", String.valueOf(tps));
        try {
            Files.createDirectories(CONFIG.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG)) {
                props.store(writer, "TPS Controller");
            }
        } catch (IOException e) {
            LOGGER.warn("[TPS Controller] Не удалось сохранить {}: {}", CONFIG, e.getMessage());
        }
    }
}
