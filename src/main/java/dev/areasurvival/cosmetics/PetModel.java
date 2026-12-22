package dev.areasurvival.cosmetics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How a pet is put together. pets.json is written by tools/make_pack.py together with the models.
 *
 * @param hover height above the ground in blocks, 0 for pets that walk
 * @param swing how far the legs swing, in radians
 */
record PetModel(String id, double hover, float scale, double swing, List<Part> parts) {

    /** @param joint where the part turns, in blocks from the pet's feet, front towards +Z as displays show it */
    record Part(String id, String role, Vector3f joint) {}

    static Map<String, PetModel> load(InputStream in) throws IOException {
        Map<String, PetModel> out = new HashMap<>();
        try (var r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, JsonElement> e : JsonParser.parseReader(r).getAsJsonObject().entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                float scale = o.has("scale") ? o.get("scale").getAsFloat() : 1;
                List<Part> parts = new ArrayList<>();
                for (JsonElement pe : o.getAsJsonArray("parts")) {
                    JsonObject p = pe.getAsJsonObject();
                    var v = p.getAsJsonArray("pivot");
                    // The client turns item displays by 180 degrees, so x and z swap sign.
                    parts.add(new Part(p.get("id").getAsString(), p.get("role").getAsString(),
                            new Vector3f(-v.get(0).getAsFloat(), v.get(1).getAsFloat(), -v.get(2).getAsFloat()).mul(scale / 16)));
                }
                // The body carries the other parts, so it has to exist and come first.
                parts.sort(java.util.Comparator.comparing(p -> !p.role().equals("body")));
                out.put(e.getKey(), new PetModel(e.getKey(), o.has("hover") ? o.get("hover").getAsDouble() : 0, scale,
                        o.has("swing") ? o.get("swing").getAsDouble() : .6, List.copyOf(parts)));
            }
        }
        return out;
    }
}
