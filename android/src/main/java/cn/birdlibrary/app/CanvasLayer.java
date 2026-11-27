package cn.birdlibrary.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Arrays;

final class CanvasLayer {
    final String id;
    final JSONObject source;
    final String imported;
    final int[] tone = new int[ImageTone.COUNT];
    String expectedHash;
    float x, y, homeX, homeY, size, zoom = 1f, angle;
    int revision;

    CanvasLayer(JSONObject source, String imported) { this(Data.id(), source, imported); }
    private CanvasLayer(String id, JSONObject source, String imported) {
        this.id = id;
        this.source = source;
        this.imported = imported;
        expectedHash = source.optString("sha256");
    }
    String name() { return source.optString("name", "未命名"); }
    String sourceId() { return imported.isEmpty() ? source.optString("id") : ""; }
    void locate(float x, float y, float size) {
        this.x = homeX = x;
        this.y = homeY = y;
        this.size = size;
    }
    void reset() {
        x = homeX;
        y = homeY;
        zoom = 1f;
        angle = 0;
        Arrays.fill(tone, 0);
        revision++;
    }
    CanvasLayer copy(float dx, float dy) {
        CanvasLayer clone = read(json(), Data.id());
        clone.x += dx;
        clone.y += dy;
        clone.homeX = clone.x;
        clone.homeY = clone.y;
        return clone;
    }
    JSONObject json() {
        JSONArray adjustments = new JSONArray();
        for (int value : tone) adjustments.put(value);
        return Data.obj("id", id, "source", source, "imported", imported, "expectedHash", expectedHash,
                "x", x, "y", y, "homeX", homeX, "homeY", homeY, "size", size, "zoom", zoom,
                "angle", angle, "tone", adjustments);
    }
    static CanvasLayer read(JSONObject json) { return read(json, json.optString("id", Data.id())); }
    private static CanvasLayer read(JSONObject json, String id) {
        JSONObject source = json.optJSONObject("source");
        if (source == null) return null;
        CanvasLayer layer = new CanvasLayer(id, source, json.optString("imported"));
        layer.x = (float) json.optDouble("x", 0);
        layer.y = (float) json.optDouble("y", 0);
        layer.homeX = (float) json.optDouble("homeX", layer.x);
        layer.homeY = (float) json.optDouble("homeY", layer.y);
        layer.size = (float) json.optDouble("size", .42);
        layer.zoom = (float) json.optDouble("zoom", 1);
        layer.angle = (float) json.optDouble("angle", 0);
        layer.expectedHash = json.optString("expectedHash", layer.expectedHash);
        JSONArray adjustments = json.optJSONArray("tone");
        if (adjustments != null) for (int i = 0; i < layer.tone.length; i++)
            layer.tone[i] = Math.max(-100, Math.min(100, adjustments.optInt(i)));
        return layer;
    }
}
