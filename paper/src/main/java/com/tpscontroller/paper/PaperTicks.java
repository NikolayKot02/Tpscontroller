package com.tpscontroller.paper;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Paper (and forks): the end of every server tick, with how long the tick took. Not loaded on Spigot. */
final class PaperTicks implements Listener {
    private final TpsControllerPlugin plugin;

    PaperTicks(TpsControllerPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        plugin.onTickEnd(event.getTickDuration());
    }
}
