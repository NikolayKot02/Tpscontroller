package com.tpscontroller;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;

final class CommandCompat {
    private static final String FLOAT_ARGUMENT = "net.minecraft.commands.arguments.FloatArgument";
    private static final String STRING_ARGUMENT = "net.minecraft.commands.arguments.StringArgument";
    private static final String SUGGESTION_PROVIDERS = "net.minecraft.commands.suggestions.SuggestionProviders";
    private static final String SERVER_ONLY_SUGGESTION = "net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion";

    private CommandCompat() {
    }

    @FunctionalInterface
    interface Suggester {
        CompletableFuture<Suggestions> suggest(CommandContext<?> ctx, SuggestionsBuilder builder);
    }

    @SuppressWarnings("unchecked")
    static ArgumentType<Float> floatArg(float min, float max) {
        Class<?> wrapper = find(FLOAT_ARGUMENT);
        if (wrapper == null) {
            return FloatArgumentType.floatArg(min, max);
        }
        try {
            return (ArgumentType<Float>) wrapper.getMethod("floatArg", float.class, float.class).invoke(null, min, max);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create a float argument", e);
        }
    }

    @SuppressWarnings("unchecked")
    static ArgumentType<String> word() {
        Class<?> wrapper = find(STRING_ARGUMENT);
        if (wrapper == null) {
            return StringArgumentType.word();
        }
        try {
            return (ArgumentType<String>) wrapper.getMethod("word").invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create a word argument", e);
        }
    }

    @SuppressWarnings("unchecked")
    static SuggestionProvider<CommandSourceStack> suggestions(Suggester suggester) {
        Class<?> providers = find(SUGGESTION_PROVIDERS);
        Class<?> serverOnly = find(SERVER_ONLY_SUGGESTION);
        if (providers == null || serverOnly == null) {
            return suggester::suggest;
        }
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.isDefault()) {
                return InvocationHandler.invokeDefault(proxy, method, args);
            }
            switch (method.getName()) {
                case "generate":
                    return suggester.suggest((CommandContext<?>) args[1], (SuggestionsBuilder) args[2]);
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "TpsController suggestions";
                default:
                    throw new UnsupportedOperationException(method.toString());
            }
        };
        try {
            Object custom = Proxy.newProxyInstance(CommandCompat.class.getClassLoader(), new Class<?>[]{serverOnly}, handler);
            Method wrap = providers.getMethod("serverOnly", serverOnly);
            return (SuggestionProvider<CommandSourceStack>) wrap.invoke(null, custom);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create suggestions", e);
        }
    }

    private static Class<?> find(String name) {
        try {
            return Class.forName(name, false, CommandCompat.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            return null;
        }
    }
}
