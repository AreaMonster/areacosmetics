package dev.areasurvival.coins;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;

import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asks the website every few seconds whether there is something to do (a bought rank, coins for a vote) and tells it who is
 * online. The server only ever calls out, so no port has to be open. The website can't run commands: only the two kinds
 * of job below exist, within the limits in config.yml.
 */
final class Link {
    private static final Duration WAIT = Duration.ofSeconds(8);

    private final AreaCoins plugin;
    private final String id = UUID.randomUUID().toString();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, String> done = new LinkedHashMap<>();
    private final Set<String> working = new HashSet<>(), told = new HashSet<>();
    private String url, key, problem = "it hasn't answered yet";
    private long answered;
    private boolean asking;

    Link(AreaCoins plugin) { this.plugin = plugin; }

    /** The key is only ever sent encrypted, except to this machine itself. */
    static String check(String url) {
        URI u;
        try { u = URI.create(url); } catch (IllegalArgumentException e) { return "that isn't an address"; }
        if (u.getHost() == null || u.getScheme() == null) return "the address has to look like https://example.com";
        if (!u.getScheme().equals("https") && !(u.getScheme().equals("http") && Set.of("127.0.0.1", "localhost").contains(u.getHost()))) return "the address has to start with https://";
        return null;
    }

    /** "address key" from the shared database, or null. */
    void set(String both) {
        String[] p = both == null ? new String[0] : both.split(" ", 2);
        String u = p.length == 2 ? p[0] : null, k = p.length == 2 ? p[1] : null;
        if (java.util.Objects.equals(u, url) && java.util.Objects.equals(k, key)) return;
        url = u;
        key = k;
        answered = 0;
        problem = "it hasn't answered yet";
        if (u != null) ask();
    }

    String describe() {
        if (url == null) return "not connected";
        return url + ", " + (answered > 0 && System.currentTimeMillis() - answered < 20_000 ? "connected" : "not answering: " + problem);
    }

    private static boolean vanished(Player p) { return p.getMetadata("vanished").stream().anyMatch(MetadataValue::asBoolean); }

    /** Main thread, every five seconds and after a job. */
    void ask() {
        if (url == null || asking) return;
        asking = true;
        Map<String, String> sent = Map.copyOf(done);
        JsonObject o = body();
        JsonObject d = new JsonObject();
        sent.forEach(d::addProperty);
        o.add("done", d);
        JsonArray can = new JsonArray();
        can.add("coins");
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) can.add("rank");
        o.add("can", can);
        send(o).whenComplete((r, e) -> plugin.main(() -> {
            asking = false;
            if (e != null || r.statusCode() != 200) {
                failed(e != null ? reason(e) : r.statusCode() == 401 ? "it says the key is wrong" : "it answered with error " + r.statusCode());
                return;
            }
            sent.keySet().forEach(k -> { done.remove(k); working.remove(k); });
            try {
                JsonArray jobs = JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonArray("jobs");
                if (answered == 0) plugin.getLogger().info("Connected to the website " + url + ".");
                answered = System.currentTimeMillis();
                for (JsonElement j : jobs) work(j.getAsJsonObject());
            } catch (RuntimeException x) {
                failed("its answer makes no sense");
            }
        }));
    }

    /** Java skins can be looked up by name, Bedrock ones often can't. Floodgate makes the UUID out of the Xbox ID. */
    private static JsonObject look(Player p) {
        JsonObject o = new JsonObject();
        o.addProperty("xuid", Long.toUnsignedString(p.getUniqueId().getLeastSignificantBits()));
        URL skin = p.getPlayerProfile().getTextures().getSkin();
        if (skin != null) o.addProperty("skin", skin.getPath().substring(skin.getPath().lastIndexOf('/') + 1));
        return o;
    }

    private JsonObject body() {
        JsonObject o = new JsonObject();
        o.addProperty("server", id);
        JsonArray names = new JsonArray();
        JsonObject bedrock = new JsonObject();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (vanished(p)) continue;
            names.add(p.getName());
            if (p.getUniqueId().getMostSignificantBits() == 0) bedrock.add(p.getName(), look(p));
        }
        o.add("players", names);
        o.add("bedrock", bedrock);
        return o;
    }

    private CompletableFuture<HttpResponse<String>> send(JsonObject o) {
        return http.sendAsync(HttpRequest.newBuilder(URI.create(url + "/api/link")).timeout(WAIT).header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json").header("User-Agent", "AreaCoins").POST(HttpRequest.BodyPublishers.ofString(o.toString())).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String reason(Throwable e) {
        Throwable c = e.getCause() == null ? e : e.getCause();
        return c instanceof java.net.http.HttpTimeoutException ? "it took too long" : c instanceof java.net.ConnectException ? "it can't be reached" : String.valueOf(c.getMessage());
    }

    private void failed(String why) {
        if (!why.equals(problem) || answered > 0) plugin.getLogger().warning("The website " + url + " isn't answering: " + why + ". Trying again.");
        problem = why;
        answered = 0;
    }

    private void work(JsonObject j) {
        String job = j.get("id").getAsString(), player = j.get("player").getAsString();
        if (!working.add(job)) return; // still at it, or not confirmed yet
        if (!player.matches("\\.?[A-Za-z0-9_]{1,16}")) { finish(job, "that isn't a player name"); return; }
        switch (j.get("type").getAsString()) {
            case "coins" -> {
                long n = j.get("amount").getAsLong();
                String ref = j.has("ref") ? j.get("ref").getAsString() : "";
                if (n < 1 || n > plugin.getConfig().getLong("website.max-coins")) { finish(job, "more coins than website.max-coins allows"); return; }
                if (ref.isBlank()) { finish(job, "it has no ref"); return; }
                plugin.giveOnce(player, n, j.has("reason") ? j.get("reason").getAsString() : "", ref).whenComplete((r, e) -> finish(job, e == null ? "ok" : "the coin database: " + e.getMessage()));
            }
            case "rank" -> {
                String group = j.get("group").getAsString();
                boolean add = j.get("add").getAsBoolean();
                if (!plugin.getConfig().getStringList("website.ranks").contains(group)) { finish(job, "the group " + group + " isn't under website.ranks"); return; }
                Ranks.change(player, group, add).whenComplete((r, e) -> plugin.main(() -> {
                    if (e != null || r.problem() != null) { finish(job, e != null ? "LuckPerms: " + e.getMessage() : r.problem()); return; }
                    plugin.getLogger().info("Website: " + (add ? "gave " : "took ") + group + (add ? " to " : " from ") + player + ".");
                    // The rank is there, so a message that can't be stored doesn't hold anything up
                    plugin.rankChanged(r.player(), group, add, job).whenComplete((x, bad) -> finish(job, "ok"));
                }));
            }
            default -> finish(job, "this version of AreaCoins doesn't know that kind of job");
        }
    }

    private void finish(String job, String result) {
        done.put(job, result);
        if (!result.equals("ok") && told.add(job + result)) plugin.getLogger().warning("Website: " + job + " didn't work, it will ask again: " + result);
        if (working.size() == done.size()) ask();
    }

    /** So the website doesn't show the players for another few seconds. */
    void close() {
        if (url == null) return;
        JsonObject o = body();
        o.addProperty("bye", true);
        try { send(o).get(2, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception e) { if (e instanceof InterruptedException) Thread.currentThread().interrupt(); }
        http.shutdownNow();
    }
}
