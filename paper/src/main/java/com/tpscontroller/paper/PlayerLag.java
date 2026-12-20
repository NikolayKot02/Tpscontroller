package com.tpscontroller.paper;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.util.ReferenceCountUtil;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Player lag: holds back the packets a player sends to the server, like a high ping.
 * <p>
 * Slowing down the server tick alone makes mobs and machines lag, but the server still answers players
 * within one tick, so chests open, hits land and chat arrives almost at once. This handler sits in the
 * player's network pipeline right before the game's packet handler and passes every packet on only after
 * the delay. The order of the packets is kept.
 * <p>
 * It uses only Netty and reflection by field type, so the same code works on every platform and version.
 */
public final class PlayerLag {
    private static final String NAME = "tpscontroller_lag";
    /** The game's own packet handler in the pipeline (the same name in every version). */
    private static final String GAME_HANDLER = "packet_handler";

    private PlayerLag() {
    }

    /**
     * Adds the delay to a player's connection.
     *
     * @param listener the player's packet listener (ServerGamePacketListenerImpl / ServerPlayNetworkHandler)
     * @param delayMillis the current delay, asked again for every packet
     * @return false if the connection could not be found
     */
    public static boolean install(Object listener, LongSupplier delayMillis) {
        Channel channel = findChannel(listener);
        if (channel == null) {
            return false;
        }
        channel.eventLoop().execute(() -> {
            ChannelPipeline pipeline = channel.pipeline();
            if (pipeline.get(NAME) == null && pipeline.get(GAME_HANDLER) != null) {
                pipeline.addBefore(GAME_HANDLER, NAME, new Delay(delayMillis));
            }
        });
        return true;
    }

    /** Takes the delay off a player's connection again (packets already held back still arrive). */
    public static void uninstall(Object listener) {
        Channel channel = findChannel(listener);
        if (channel != null) {
            channel.eventLoop().execute(() -> {
                if (channel.pipeline().get(NAME) != null) {
                    channel.pipeline().remove(NAME);
                }
            });
        }
    }

    /** Finds the Netty channel: listener -> connection -> channel, by field types only. */
    static Channel findChannel(Object listener) {
        for (Class<?> type = listener.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                try {
                    if (Channel.class.isAssignableFrom(field.getType())) {
                        field.setAccessible(true);
                        return (Channel) field.get(listener);
                    }
                    Field channelField = channelField(field.getType());
                    if (channelField != null) {
                        field.setAccessible(true);
                        Object connection = field.get(listener);
                        if (connection != null) {
                            channelField.setAccessible(true);
                            Object channel = channelField.get(connection);
                            if (channel != null) {
                                return (Channel) channel;
                            }
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // not this field
                }
            }
        }
        return null;
    }

    private static Field channelField(Class<?> type) {
        if (type.isArray() || type.getName().startsWith("java.")) {
            return null;
        }
        for (Class<?> t = type; t != null && t != Object.class; t = t.getSuperclass()) {
            for (Field field : t.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && Channel.class.isAssignableFrom(field.getType())) {
                    return field;
                }
            }
        }
        return null;
    }

    /** Passes incoming packets on after the delay, in the same order. One per connection. */
    private static final class Delay extends ChannelInboundHandlerAdapter {
        private final LongSupplier delayMillis;
        /** When the last held packet is due; only used on the channel's own thread. */
        private long lastDue;

        Delay(LongSupplier delayMillis) {
            this.delayMillis = delayMillis;
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            long now = System.nanoTime();
            long delay = Math.max(0L, delayMillis.getAsLong()) * 1_000_000L;
            if (delay == 0 && lastDue <= now) {
                ctx.fireChannelRead(msg);
                return;
            }
            // Never earlier than the packet before it, even if the delay just got shorter.
            long due = Math.max(now + delay, lastDue);
            lastDue = due;
            ctx.executor().schedule(() -> {
                if (ctx.channel().isActive()) {
                    ctx.fireChannelRead(msg);
                } else {
                    ReferenceCountUtil.release(msg);
                }
            }, due - now, TimeUnit.NANOSECONDS);
        }
    }
}
