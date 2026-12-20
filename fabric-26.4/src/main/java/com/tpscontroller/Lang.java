package com.tpscontroller;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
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

final class Lang {
    static final String AUTO = "auto";
    static final String FALLBACK = "en_us";
    private static final String[] BUILTIN = {"en_us", "ru_ru"};
    private static final Pattern COLOR = Pattern.compile("&([0-9a-fk-orA-FK-OR])");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path dir;
    private final Map<String, String> patterns = new HashMap<>();
    private String setting = AUTO;

    Lang(Path dir) {
        this.dir = dir;
    }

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
        update();
    }

    void update() {
        JsonObject english = resourceJson(FALLBACK);
        if (english == null || !Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                update(file, english, resourceJson(name.substring(0, name.length() - ".json".length()).toLowerCase(Locale.ROOT)));
            }
        } catch (IOException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not update language files in {}: {}", dir, e.getMessage());
        }
    }

    private void update(Path file, JsonObject english, JsonObject builtin) {
        JsonObject current;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            current = JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not read {}, not updating it: {}", file, e.getMessage());
            return;
        }
        int added = 0;
        JsonObject result = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : english.entrySet()) {
            String key = entry.getKey();
            if (current.has(key)) {
                result.add(key, current.get(key));
            } else {
                result.add(key, builtin != null && builtin.has(key) ? builtin.get(key) : entry.getValue());
                added++;
            }
        }
        if (added == 0) {
            return;
        }
        for (Map.Entry<String, JsonElement> entry : current.entrySet()) {
            if (!result.has(entry.getKey())) {
                result.add(entry.getKey(), entry.getValue());
            }
        }
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            GSON.toJson(result, writer);
            writer.write("\n");
        } catch (IOException e) {
            TpsController.LOGGER.warn("[TPS Controller] Could not update {}: {}", file, e.getMessage());
            return;
        }
        TpsController.LOGGER.info("[TPS Controller] Added {} new {} to {}", added, added == 1 ? "text" : "texts", "lang/" + file.getFileName());
    }

    private static JsonObject resourceJson(String code) {
        try (InputStream in = resource(code)) {
            return in == null ? null : JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static String normalize(String code) {
        if (code == null) {
            return AUTO;
        }
        code = code.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return code.isEmpty() || code.equals("en") || code.equals("ru") ? AUTO : code;
    }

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

    List<String> available() {
        TreeSet<String> codes = new TreeSet<>(List.of(BUILTIN));
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    codes.add(name.substring(0, name.length() - ".json".length()).toLowerCase(Locale.ROOT));
                }
            } catch (IOException ignored) {
            }
        }
        List<String> list = new ArrayList<>();
        list.add(AUTO);
        list.addAll(codes);
        return list;
    }

    String pattern(String key) {
        return patterns.getOrDefault(key, key);
    }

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
