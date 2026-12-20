package com.tpscontroller.paper;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.util.ReferenceCountUtil;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

public final class PlayerLag {
    private static final String NAME = "tpscontroller_lag";
    private static final String GAME_HANDLER = "packet_handler";

    private PlayerLag() {
    }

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

    private static final class Delay extends ChannelInboundHandlerAdapter {
        private final LongSupplier delayMillis;
        private final ArrayDeque<Held> queue = new ArrayDeque<>();
        private ScheduledFuture<?> drain;

        Delay(LongSupplier delayMillis) {
            this.delayMillis = delayMillis;
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            long delay = Math.max(0L, delayMillis.getAsLong()) * 1_000_000L;
            if (delay == 0 && queue.isEmpty()) {
                ctx.fireChannelRead(msg);
                return;
            }
            long due = System.nanoTime() + delay;
            Held last = queue.peekLast();
            if (last != null && last.due > due) {
                due = last.due;
            }
            queue.addLast(new Held(msg, due));
            if (drain == null) {
                schedule(ctx);
            }
        }

        private void schedule(ChannelHandlerContext ctx) {
            Held first = queue.peekFirst();
            if (first == null) {
                drain = null;
                return;
            }
            long wait = Math.max(0L, first.due - System.nanoTime());
            drain = ctx.executor().schedule(() -> release(ctx), wait, TimeUnit.NANOSECONDS);
        }

        private void release(ChannelHandlerContext ctx) {
            long now = System.nanoTime();
            while (!queue.isEmpty() && queue.peekFirst().due <= now) {
                Object msg = queue.pollFirst().msg;
                if (ctx.channel().isActive()) {
                    ctx.fireChannelRead(msg);
                } else {
                    ReferenceCountUtil.release(msg);
                }
            }
            schedule(ctx);
        }

        @Override
        public void handlerRemoved(ChannelHandlerContext ctx) {
            if (drain != null) {
                drain.cancel(false);
                drain = null;
            }
            while (!queue.isEmpty()) {
                Object msg = queue.pollFirst().msg;
                if (ctx.channel().isActive()) {
                    ctx.fireChannelRead(msg);
                } else {
                    ReferenceCountUtil.release(msg);
                }
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            if (drain != null) {
                drain.cancel(false);
                drain = null;
            }
            while (!queue.isEmpty()) {
                ReferenceCountUtil.release(queue.pollFirst().msg);
            }
            super.channelInactive(ctx);
        }

        private record Held(Object msg, long due) {
        }
    }
}
