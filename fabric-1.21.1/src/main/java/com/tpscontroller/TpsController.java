package com.tpscontroller;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickManager;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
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

    private static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("tps")
                .requires(source -> source.hasPermissionLevel(2))
                .executes(TpsController::showTps)
                .then(CommandManager.literal("set")
                        .then(CommandManager.argument("tps", FloatArgumentType.floatArg(MIN_TPS, MAX_TPS))
                                .executes(ctx -> setTps(ctx, FloatArgumentType.getFloat(ctx, "tps")))))
                .then(CommandManager.literal("reset")
                        .executes(ctx -> setTps(ctx, DEFAULT_TPS))));
    }

    private static int showTps(CommandContext<ServerCommandSource> ctx) {
        ServerTickManager manager = ctx.getSource().getServer().getTickManager();
        float target = manager.getTickRate();
        // Реальный TPS по среднему времени тика (не может превышать целевой).
        double mspt = ctx.getSource().getServer().getAverageTickTime();
        double actual = mspt > 0 ? Math.min(target, 1000.0 / mspt) : target;
        ctx.getSource().sendFeedback(() -> Text.literal(
                "§aЦелевой TPS: §f" + format(target)
                        + " §7| §aФактический: §f" + String.format("%.1f", actual)
                        + " §7(" + String.format("%.2f", mspt) + " мс/тик)"), false);
        return (int) target;
    }

    private static int setTps(CommandContext<ServerCommandSource> ctx, float tps) {
        MinecraftServer server = ctx.getSource().getServer();
        applyTps(server, tps);
        saveTps(tps);
        ctx.getSource().sendFeedback(() -> Text.literal("§aTPS сервера установлен на §f" + format(tps)), true);
        return (int) tps;
    }

    private static void applyTps(MinecraftServer server, float tps) {
        server.getTickManager().setTickRate(tps);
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
