package com.tpscontroller.paper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public final class UpdateChecker {
    public static final String PROJECT = "tps-controller";
    public static final String PAGE = "https://modrinth.com/plugin/" + PROJECT;
    private static final String API = "https://api.modrinth.com/v2/project/" + PROJECT + "/version";

    public record Update(String version, String url) {
    }

    private final List<String> loaders;
    private final String gameVersion;
    private final String currentVersion;
    private final Consumer<String> warn;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private volatile Update latest;
    private volatile boolean warned;

    public UpdateChecker(List<String> loaders, String gameVersion, String currentVersion, Consumer<String> warn) {
        this.loaders = List.copyOf(loaders);
        this.gameVersion = gameVersion;
        this.currentVersion = currentVersion;
        this.warn = warn;
    }

    public Update latest() {
        return latest;
    }

    public String currentVersion() {
        return currentVersion;
    }

    public CompletableFuture<Update> check() {
        String query = "?loaders=" + encode("[\"" + String.join("\",\"", loaders) + "\"]") + "&game_versions=" + encode("[\"" + gameVersion + "\"]");
        HttpRequest request = HttpRequest.newBuilder(URI.create(System.getProperty("tpscontroller.updateApi", API) + query))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "NikolayKot02/Tpscontroller/" + currentVersion + " (" + PAGE + ")")
                .header("Accept", "application/json")
                .GET()
                .build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> {
                    if (response.statusCode() == 404) {
                        return null;
                    }
                    if (response.statusCode() != 200) {
                        throw new IllegalStateException("HTTP " + response.statusCode());
                    }
                    Update found = newest(JsonParser.parseString(response.body()).getAsJsonArray());
                    latest = found;
                    warned = false;
                    return found;
                })
                .exceptionally(error -> {
                    if (!warned) {
                        warned = true;
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        warn.accept("Could not check for updates on Modrinth: " + cause.getClass().getSimpleName()
                                + (cause.getMessage() != null ? ": " + cause.getMessage() : ""));
                    }
                    return latest;
                });
    }

    private Update newest(JsonArray versions) {
        Update best = null;
        String bestVersion = currentVersion;
        for (JsonElement element : versions) {
            JsonObject version = element.getAsJsonObject();
            String type = string(version, "version_type");
            if (!"release".equals(type) && !"beta".equals(type)) {
                continue;
            }
            String number = string(version, "version_number");
            if (number == null || compare(number, bestVersion) <= 0) {
                continue;
            }
            String id = string(version, "id");
            best = new Update(stripV(number), id != null ? PAGE + "/version/" + id : PAGE + "/versions");
            bestVersion = number;
        }
        return best;
    }

    public static int compare(String a, String b) {
        a = stripV(a);
        b = stripV(b);
        String[] mainA = a.split("[-+]", 2);
        String[] mainB = b.split("[-+]", 2);
        List<Integer> partsA = numbers(mainA[0]);
        List<Integer> partsB = numbers(mainB[0]);
        for (int i = 0; i < Math.max(partsA.size(), partsB.size()); i++) {
            int x = i < partsA.size() ? partsA.get(i) : 0;
            int y = i < partsB.size() ? partsB.get(i) : 0;
            if (x != y) {
                return Integer.compare(x, y);
            }
        }
        boolean preA = a.contains("-");
        boolean preB = b.contains("-");
        if (preA != preB) {
            return preA ? -1 : 1;
        }
        return preA ? a.compareTo(b) : 0;
    }

    private static List<Integer> numbers(String version) {
        List<Integer> list = new ArrayList<>();
        for (String part : version.split("\\.")) {
            String digits = part.replaceAll("\\D.*$", "");
            try {
                list.add(digits.isEmpty() ? 0 : Integer.parseInt(digits));
            } catch (NumberFormatException e) {
                list.add(0);
            }
        }
        return list;
    }

    private static String stripV(String version) {
        version = version.trim();
        return version.toLowerCase(Locale.ROOT).startsWith("v") ? version.substring(1) : version;
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
