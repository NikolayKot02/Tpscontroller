package com.tpscontroller.paper;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Locale;

/**
 * The server software the plugin runs on. Bukkit/Spigot, Paper (and its forks like Purpur) and Folia
 * differ in how ticks and tasks work; everything that only exists on one of them is in its own class
 * ({@link PaperTicks}, {@link FoliaScheduling}, {@link AdventureLinks}, {@link BungeeLinks}) so that it
 * is only loaded on the server that has it.
 */
public enum Platform {
    /** Folia: every region of the world ticks on its own thread, no Bukkit scheduler. */
    FOLIA("Folia"),
    /** Paper and its forks (Purpur, Pufferfish, ...): ServerTickEndEvent and Adventure texts. */
    PAPER("Paper"),
    /** Plain Bukkit/Spigot (CraftBukkit). */
    SPIGOT("Spigot");

    public final String displayName;

    Platform(String displayName) {
        this.displayName = displayName;
    }

    public static Platform detect() {
        if (classExists("io.papermc.paper.threadedregions.RegionizedServer")) {
            return FOLIA;
        }
        if (classExists("com.destroystokyo.paper.event.server.ServerTickEndEvent")) {
            return PAPER;
        }
        return SPIGOT;
    }

    private static boolean classExists(String name) {
        try {
            Class.forName(name, false, Platform.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /** Server name for the log, e.g. "Purpur" or "Spigot" (Bukkit.getName()), falling back to the platform name. */
    public String serverName() {
        String name = Bukkit.getName();
        return name == null || name.isBlank() ? displayName : name;
    }

    /** Runs the task on the main thread (Folia: the global region thread). */
    public void runGlobal(Plugin plugin, Runnable task) {
        if (this == FOLIA) {
            FoliaScheduling.runGlobal(plugin, task);
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    /** Runs the task on the thread that owns the player (Folia), or on the main thread. */
    public void runForPlayer(Plugin plugin, Player player, Runnable task) {
        if (this == FOLIA) {
            FoliaScheduling.runForPlayer(plugin, player, task);
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    /** The Minecraft version, e.g. "1.21.4" or "26.4.1". */
    public static String minecraftVersion() {
        try {
            Object version = Bukkit.getServer().getClass().getMethod("getMinecraftVersion").invoke(Bukkit.getServer());
            if (version instanceof String text && !text.isBlank()) {
                return text;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // not Paper: use the Bukkit version below
        }
        String version = Bukkit.getBukkitVersion();
        int dash = version.indexOf('-');
        return (dash > 0 ? version.substring(0, dash) : version).toLowerCase(Locale.ROOT);
    }
}
