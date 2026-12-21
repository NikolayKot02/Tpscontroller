package com.tpscontroller.paper;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.entity.Player;

/** A clickable link in chat on Bukkit/Spigot (BungeeCord chat API). */
final class BungeeLinks {
    private BungeeLinks() {
    }

    static void send(Player player, String text, String url) {
        BaseComponent[] parts = TextComponent.fromLegacyText(text);
        for (BaseComponent part : parts) {
            part.setClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url));
            part.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text(url)));
        }
        player.spigot().sendMessage(parts);
    }
}
