package dev.areasurvival.cosmetics;

import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Sends the resource pack next to other packs, and remembers who really has it loaded. */
final class Pack implements Listener {
    private static final UUID ID = UUID.nameUUIDFromBytes("areacosmetics:pack".getBytes(StandardCharsets.UTF_8));
    private static final long MAX_BYTES = 100L * 1024 * 1024;

    private final AreaCosmetics plugin;
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    private volatile String sha1;
    private volatile String problem = "starting";
    private int generation;

    Pack(AreaCosmetics plugin) { this.plugin = plugin; }

    void reload() {
        int gen = ++generation;
        String before = sha1, url = plugin.getConfig().getString("pack.url", "").trim();
        sha1 = null;
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            problem = "no download link in config.yml, so everyone sees the vanilla look";
            return;
        }
        String given = plugin.getConfig().getString("pack.sha1", "").trim().toLowerCase(Locale.ROOT);
        if (given.matches("[0-9a-f]{40}")) { ready(given, before); return; }
        problem = "checking the download";
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String hash = null, error = null;
            try (HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()) {
                HttpResponse<java.io.InputStream> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofInputStream());
                try (var in = r.body()) {
                    if (r.statusCode() != 200) error = "the link answers with " + r.statusCode();
                    else hash = hash(in);
                }
            } catch (IOException | IllegalArgumentException e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            String h = hash, err = error;
            if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, () -> {
                if (gen != generation) return;
                if (h != null) ready(h, before);
                else { problem = err; plugin.getLogger().warning("Resource pack not available: " + err); }
            });
        });
    }

    private static String hash(java.io.InputStream in) throws IOException {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[65536];
            long total = 0;
            boolean zip = false;
            for (int n; (n = in.read(buf)) > 0; ) {
                if (total == 0) zip = buf[0] == 'P' && buf[1] == 'K';
                if ((total += n) > MAX_BYTES) throw new IOException("the file is bigger than 100 MB");
                d.update(buf, 0, n);
            }
            if (!zip) throw new IOException("the link isn't a zip file");
            return HexFormat.of().formatHex(d.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private void ready(String hash, String before) {
        sha1 = hash;
        problem = null;
        if (!hash.equals(before)) for (Player p : Bukkit.getOnlinePlayers()) send(p);
    }

    void send(Player p) {
        String hash = sha1;
        if (hash == null || AreaCosmetics.bedrock(p) || protocol(p) < plugin.getConfig().getInt("pack.min-client-protocol", 769)) return;
        p.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(ID, URI.create(plugin.getConfig().getString("pack.url", "").trim()), hash))
                .prompt(Text.mm(plugin.getConfig().getString("pack.prompt", "")))
                .required(plugin.getConfig().getBoolean("pack.required")).replace(false).build());
    }

    boolean has(Player p) { return loaded.contains(p.getUniqueId()); }

    void forget(Player p) { loaded.remove(p.getUniqueId()); }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent e) {
        if (!ID.equals(e.getID())) return;
        boolean change = switch (e.getStatus()) {
            case SUCCESSFULLY_LOADED -> loaded.add(e.getPlayer().getUniqueId());
            case ACCEPTED, DOWNLOADED -> false;
            default -> loaded.remove(e.getPlayer().getUniqueId());
        };
        if (change) Bukkit.getScheduler().runTask(plugin, () -> plugin.refreshViewer(e.getPlayer()));
    }

    String describe() {
        return (problem == null ? "ready" : problem) + ", loaded by " + loaded.size() + " of " + Bukkit.getOnlinePlayers().size() + " players";
    }

    /** The client's real version, also behind ViaVersion on this server. */
    private static int protocol(Player p) {
        var via = Bukkit.getPluginManager().getPlugin("ViaVersion");
        if (via != null && via.isEnabled()) try {
            Class<?> c = Class.forName("com.viaversion.viaversion.api.Via", true, via.getClass().getClassLoader());
            Object api = c.getMethod("getAPI").invoke(null);
            Object v = c.getMethod("getAPI").getReturnType().getMethod("getPlayerVersion", UUID.class).invoke(api, p.getUniqueId());
            if (v instanceof Integer i && i > 0) return i;
        } catch (ReflectiveOperationException | LinkageError ignored) { }
        return p.getProtocolVersion();
    }
}
