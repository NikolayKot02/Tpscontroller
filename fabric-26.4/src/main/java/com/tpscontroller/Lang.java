package com.tpscontroller;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Translatable messages.
 *
 * Language files live in config/tpscontroller/lang/<code>.properties (UTF-8).
 * Built-in languages (en, ru) are copied there on first start so they can be edited.
 * To add a language, copy en.properties to e.g. de.properties, translate it and run /tps lang de.
 * Missing keys fall back to English. Colors use & codes (&a, &f, &7, ...).
 */
final class Lang {
    static final String DEFAULT = "en";
    private static final String[] BUILTIN = {"en", "ru"};
    private static final Pattern COLOR = Pattern.compile("&([0-9a-fk-orA-FK-OR])");

    private final Path dir;
    private final Map<String, String> messages = new HashMap<>();
    private String current = DEFAULT;

    Lang(Path dir) {
        this.dir = dir;
    }

    /** Copies built-in language files to the config folder if they are missing. */
    void init() {
        try {
            Files.createDirectories(dir);
            for (String code : BUILTIN) {
                Path file = dir.resolve(code + ".properties");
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

    boolean exists(String code) {
        return isBuiltin(code) || Files.exists(dir.resolve(code + ".properties"));
    }

    /** Loads a language. Returns false if it does not exist. */
    boolean load(String code) {
        code = code.toLowerCase(Locale.ROOT);
        if (!code.matches("[a-z0-9_\\-]+") || !exists(code)) {
            return false;
        }
        Map<String, String> loaded = new HashMap<>();
        readResource(DEFAULT, loaded);
        if (!code.equals(DEFAULT)) {
            readResource(code, loaded);
        }
        readFile(dir.resolve(code + ".properties"), loaded);
        messages.clear();
        messages.putAll(loaded);
        current = code;
        return true;
    }

    String current() {
        return current;
    }

    /** All languages: built-in ones and any files in the lang folder. */
    String available() {
        TreeSet<String> codes = new TreeSet<>();
        for (String code : BUILTIN) {
            codes.add(code);
        }
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.properties")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    codes.add(name.substring(0, name.length() - ".properties".length()).toLowerCase(Locale.ROOT));
                }
            } catch (IOException ignored) {
                // fall back to the built-in list
            }
        }
        return String.join(", ", codes);
    }

    Iterable<String> availableList() {
        return java.util.Arrays.asList(available().split(", "));
    }

    /** Message by key; placeholders are given as pairs: "tps", 20, "mode", "lag". */
    String get(String key, Object... placeholders) {
        String text = messages.getOrDefault(key, key);
        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            text = text.replace("{" + placeholders[i] + "}", String.valueOf(placeholders[i + 1]));
        }
        return COLOR.matcher(text).replaceAll("§$1");
    }

    /** Same as {@link #get} but without color codes, for the server log. */
    String plain(String key, Object... placeholders) {
        return get(key, placeholders).replaceAll("§.", "");
    }

    private static boolean isBuiltin(String code) {
        for (String builtin : BUILTIN) {
            if (builtin.equals(code)) {
                return true;
            }
        }
        return false;
    }

    private static InputStream resource(String code) {
        return Lang.class.getResourceAsStream("/assets/tpscontroller/lang/" + code + ".properties");
    }

    private static void readResource(String code, Map<String, String> into) {
        try (InputStream in = resource(code)) {
            if (in != null) {
                read(new InputStreamReader(in, StandardCharsets.UTF_8), into);
            }
        } catch (IOException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not read built-in language {}: {}", code, e.getMessage());
        }
    }

    private static void readFile(Path file, Map<String, String> into) {
        if (Files.notExists(file)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            read(reader, into);
        } catch (IOException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not read {}: {}", file, e.getMessage());
        }
    }

    private static void read(Reader reader, Map<String, String> into) throws IOException {
        Properties props = new Properties();
        props.load(reader);
        for (String name : props.stringPropertyNames()) {
            into.put(name, props.getProperty(name));
        }
    }
}
