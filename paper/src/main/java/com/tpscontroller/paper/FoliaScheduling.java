package com.tpscontroller.paper;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;

/**
 * Folia: there is no single main thread. The global region (time, weather, console commands) and every
 * region of the world tick on their own, so lag mode slows down the global region and each region that
 * has a player in it. Only loaded on Folia.
 */
final class FoliaScheduling {
    private static final Object GLOBAL = new Object();
    private static final Method CURRENT_REGION = currentRegionMethod();

    private FoliaScheduling() {
    }

    static void runGlobal(Plugin plugin, Runnable task) {
        Bukkit.getGlobalRegionScheduler().execute(plugin, task);
    }

    static void runForPlayer(Plugin plugin, Player player, Runnable task) {
        player.getScheduler().run(plugin, scheduled -> task.run(), null);
    }

    /** Every tick of the global region: the actual TPS shown by /tps is measured here. */
    static ScheduledTask startGlobal(Plugin plugin, TpsControllerPlugin controller) {
        return Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> controller.paceRegion(GLOBAL, true), 1, 1);
    }

    /** Every tick of the region the player is in; stops by itself when the player leaves. */
    static void startForPlayer(Plugin plugin, Player player, TpsControllerPlugin controller) {
        player.getScheduler().runAtFixedRate(plugin, task -> controller.paceRegion(currentRegion(), false), null, 1, 1);
    }

    /** The region being ticked on this thread, so that two players in one region slow it down only once. */
    private static Object currentRegion() {
        if (CURRENT_REGION != null) {
            try {
                Object region = CURRENT_REGION.invoke(null);
                if (region != null) {
                    return region;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // fall back to the thread below
            }
        }
        return Thread.currentThread();
    }

    private static Method currentRegionMethod() {
        try {
            return Class.forName("io.papermc.paper.threadedregions.TickRegionScheduler").getMethod("getCurrentRegion");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }
}
