package com.tpscontroller.paper;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;

/** A clickable link in chat on Paper, Purpur and Folia (Adventure). Not loaded on Spigot. */
final class AdventureLinks {
    private AdventureLinks() {
    }

    static void send(Player player, String text, String url) {
        player.sendMessage(LegacyComponentSerializer.legacySection().deserialize(text)
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(Component.text(url))));
    }
}
