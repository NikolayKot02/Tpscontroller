package com.tpscontroller.paper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.function.Consumer;

public final class PingModes {
    public static final String DEFAULT = "default";
    public static final String[] BUILTIN = {"default", "light", "heavy"};
    private static final String EXTENSION = ".yml";
    private static final float[][] FALLBACK = {{20, 0}, {10, 200}, {5, 500}, {2, 800}, {1, 1000}};

    private final Path dir;
    private final Consumer<String> warn;
    private volatile float[][] points = FALLBACK;
    private volatile String current = DEFAULT;

    public PingModes(Path dir, Consumer<String> warn) {
        this.dir = dir;
        this.warn = warn;
    }

    public void init() {
        try {
            Files.createDirectories(dir);
            for (String name : BUILTIN) {
                Path file = dir.resolve(name + EXTENSION);
                if (Files.notExists(file)) {
                    try (InputStream in = resource(name)) {
                        if (in != null) {
                            Files.copy(in, file);
                        }
                    }
                }
            }
        } catch (IOException e) {
            warn.accept("Could not create the ping mode files in " + dir + ": " + e.getMessage());
        }
    }

    public static String normalize(String name) {
        return name == null ? DEFAULT : name.trim().toLowerCase(Locale.ROOT);
    }

    public boolean load(String name) {
        name = normalize(name);
        if (!name.matches("[a-z0-9_\\-]+")) {
            return false;
        }
        float[][] loaded = null;
        Path file = dir.resolve(name + EXTENSION);
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                loaded = parse(reader, "ping-modes/" + name + EXTENSION);
            } catch (IOException e) {
                warn.accept("Could not read " + file + ": " + e.getMessage());
                return false;
            }
        } else {
            try (InputStream in = resource(name)) {
                if (in == null) {
                    return false;
                }
                loaded = parse(new InputStreamReader(in, StandardCharsets.UTF_8), name + EXTENSION);
            } catch (IOException e) {
                return false;
            }
        }
        if (loaded.length == 0) {
            warn.accept("Ping mode " + name + " has no lines like \"10: 200\", not using it");
            return false;
        }
        points = loaded;
        current = name;
        return true;
    }

    public String current() {
        return current;
    }

    public List<String> available() {
        TreeSet<String> names = new TreeSet<>(List.of(BUILTIN));
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*" + EXTENSION)) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    names.add(name.substring(0, name.length() - EXTENSION.length()).toLowerCase(Locale.ROOT));
                }
            } catch (IOException ignored) {
            }
        }
        return new ArrayList<>(names);
    }

    public long delayFor(float tps) {
        float[][] p = points;
        if (tps >= p[0][0]) {
            return Math.round(p[0][1]);
        }
        for (int i = 1; i < p.length; i++) {
            float[] high = p[i - 1];
            float[] low = p[i];
            if (tps >= low[0]) {
                float part = (high[0] - tps) / (high[0] - low[0]);
                return Math.round(high[1] + part * (low[1] - high[1]));
            }
        }
        return Math.round(p[p.length - 1][1]);
    }

    private float[][] parse(Reader reader, String source) throws IOException {
        List<float[]> list = new ArrayList<>();
        BufferedReader lines = new BufferedReader(reader);
        String line;
        int number = 0;
        while ((line = lines.readLine()) != null) {
            number++;
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash);
            }
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("[:=]", 2);
            try {
                float tps = Float.parseFloat(clean(parts[0]));
                float delay = Float.parseFloat(clean(parts.length > 1 ? parts[1] : ""));
                if (!(tps > 0) || !(delay >= 0) || Float.isInfinite(tps) || Float.isInfinite(delay)) {
                    throw new NumberFormatException();
                }
                list.removeIf(point -> point[0] == tps);
                list.add(new float[]{tps, delay});
            } catch (NumberFormatException e) {
                warn.accept(source + " line " + number + ": expected \"TPS: delay in ms\", like \"10: 200\", got \"" + line + "\"");
            }
        }
        list.sort(Comparator.comparingDouble((float[] point) -> point[0]).reversed());
        return list.toArray(new float[0][]);
    }

    private static String clean(String value) {
        value = value.trim().toLowerCase(Locale.ROOT);
        if (value.endsWith("ms")) {
            value = value.substring(0, value.length() - 2).trim();
        }
        if (value.length() >= 2 && (value.startsWith("'") || value.startsWith("\""))) {
            value = value.substring(1, value.length() - 1).trim();
        }
        return value;
    }

    private static InputStream resource(String name) {
        return PingModes.class.getResourceAsStream("/tpscontroller/ping-modes/" + name + EXTENSION);
    }
}
