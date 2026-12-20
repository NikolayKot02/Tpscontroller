package com.tpscontroller;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Message language.
 *
 * Translations use Minecraft's own format: assets/tpscontroller/lang/<code>.json (en_us, ru_ru, ...),
 * with %1$s, %2$s placeholders.
 *
 * "auto" (the default): messages are sent as translatable text, so every player who has the mod
 * sees them in their own Minecraft language. Players without the mod and the server console
 * see English.
 *
 * A fixed code (e.g. "ru_ru"): everyone sees that language. Custom languages can be added as
 * config/tpscontroller/lang/<code>.json; & color codes are allowed there.
 */
final class Lang {
    static final String AUTO = "auto";
    static final String FALLBACK = "en_us";
    private static final String[] BUILTIN = {"en_us", "ru_ru"};
    private static final Pattern COLOR = Pattern.compile("&([0-9a-fk-orA-FK-OR])");

    private final Path dir;
    private final Map<String, String> patterns = new HashMap<>();
    private String setting = AUTO;

    Lang(Path dir) {
        this.dir = dir;
    }

    /** Copies the built-in language files to the config folder as examples for custom translations. */
    void init() {
        try {
            Files.createDirectories(dir);
            for (String code : BUILTIN) {
                Path file = dir.resolve(code + ".json");
                if (Files.notExists(file)) {
                    try (InputStream in = resource(code)) {
                        if (in != null) {
                            Files.copy(in, file);
                        }
                    }
                }
            }
        } catch (IOException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not create language files in {}: {}", dir, e.getMessage());
        }
    }

    /** Old values "en" and "ru" (before 1.7.0) mean "auto". */
    static String normalize(String code) {
        if (code == null) {
            return AUTO;
        }
        code = code.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return code.isEmpty() || code.equals("en") || code.equals("ru") ? AUTO : code;
    }

    /** Selects a language ("auto" or a code). Returns false if it does not exist. */
    boolean load(String code) {
        code = normalize(code);
        boolean auto = code.equals(AUTO);
        if (!auto && (!code.matches("[a-z0-9_]+") || !exists(code))) {
            return false;
        }
        String patternsCode = auto ? FALLBACK : code;
        Map<String, String> loaded = new HashMap<>();
        readResource(FALLBACK, loaded);
        if (!patternsCode.equals(FALLBACK)) {
            readResource(patternsCode, loaded);
        }
        if (!auto) {
            readFile(dir.resolve(code + ".json"), loaded);
        }
        patterns.clear();
        patterns.putAll(loaded);
        setting = code;
        return true;
    }

    boolean isAuto() {
        return AUTO.equals(setting);
    }

    String setting() {
        return setting;
    }

    /** "auto", the built-in languages and any files in the lang folder. */
    List<String> available() {
        TreeSet<String> codes = new TreeSet<>(List.of(BUILTIN));
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    codes.add(name.substring(0, name.length() - ".json".length()).toLowerCase(Locale.ROOT));
                }
            } catch (IOException ignored) {
                // fall back to the built-in list
            }
        }
        List<String> list = new ArrayList<>();
        list.add(AUTO);
        list.addAll(codes);
        return list;
    }

    /** The pattern of a key (with %1$s placeholders) in the selected language. */
    String pattern(String key) {
        return patterns.getOrDefault(key, key);
    }

    /** The message with arguments filled in. */
    String format(String key, Object... args) {
        String pattern = pattern(key);
        try {
            return String.format(Locale.ROOT, pattern, args);
        } catch (IllegalFormatException e) {
            return pattern;
        }
    }

    private boolean exists(String code) {
        for (String builtin : BUILTIN) {
            if (builtin.equals(code)) {
                return true;
            }
        }
        return Files.exists(dir.resolve(code + ".json"));
    }

    private static InputStream resource(String code) {
        return Lang.class.getResourceAsStream("/assets/tpscontroller/lang/" + code + ".json");
    }

    private static void readResource(String code, Map<String, String> into) {
        try (InputStream in = resource(code)) {
            if (in != null) {
                read(new InputStreamReader(in, StandardCharsets.UTF_8), into);
            }
        } catch (IOException | RuntimeException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not read built-in language {}: {}", code, e.getMessage());
        }
    }

    private static void readFile(Path file, Map<String, String> into) {
        if (Files.notExists(file)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            read(reader, into);
        } catch (IOException | RuntimeException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not read {}: {}", file, e.getMessage());
        }
    }

    private static void read(Reader reader, Map<String, String> into) {
        JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            if (entry.getValue().isJsonPrimitive()) {
                into.put(entry.getKey(), COLOR.matcher(entry.getValue().getAsString()).replaceAll("§$1"));
            }
        }
    }
}
