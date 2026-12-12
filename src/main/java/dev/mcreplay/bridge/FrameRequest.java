package dev.mcreplay.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * One editor preview request: replay time plus a world-space camera, and optional
 * view settings ({@code render_distance} in chunks, {@code fog} false to remove distance fog,
 * {@code shaders} to switch Iris on or off, {@code shader_pack} to select a pack).
 */
record FrameRequest(
        int replayMs,
        double x, double y, double z,
        float yaw, float pitch, float roll,
        double fov,
        int width, int height,
        boolean interactive,
        boolean depth,
        boolean waitTerrain,
        int maxWaitFrames,
        int renderDistance,
        Boolean fog,
        Boolean shaders,
        String shaderPack) {

    static FrameRequest parse(JsonObject json) {
        JsonArray position = json.getAsJsonArray("position");
        double[] forward = {0, 0, -1};
        if (json.has("forward")) {
            JsonArray f = json.getAsJsonArray("forward");
            for (int i = 0; i < 3; i++) forward[i] = f.get(i).getAsDouble();
        }
        double length = Math.sqrt(forward[0] * forward[0] + forward[1] * forward[1] + forward[2] * forward[2]);
        if (length < 1e-6) {
            forward = new double[]{0, 0, -1};
            length = 1;
        }
        // Minecraft: yaw 0 looks toward +Z, yaw 90 toward -X; positive pitch looks down.
        float yaw = json.has("yaw_deg") ? json.get("yaw_deg").getAsFloat()
                : (float) Math.toDegrees(Math.atan2(-forward[0], forward[2]));
        float pitch = json.has("pitch_deg") ? json.get("pitch_deg").getAsFloat()
                : (float) Math.toDegrees(Math.asin(-forward[1] / length));
        return new FrameRequest(
                integer(json, "replay_ms", -1),
                position.get(0).getAsDouble(), position.get(1).getAsDouble(), position.get(2).getAsDouble(),
                yaw, pitch, (float) number(json, "roll_deg", 0),
                Math.max(5, Math.min(170, number(json, "fov_deg", 70))),
                Math.max(0, integer(json, "width", 0)), Math.max(0, integer(json, "height", 0)),
                Boolean.TRUE.equals(flag(json, "interactive")),
                Boolean.TRUE.equals(flag(json, "depth")),
                !json.has("wait_terrain") || json.get("wait_terrain").getAsBoolean(),
                Math.max(1, integer(json, "max_wait_frames", 120)),
                // Chunks; 0 keeps the client's current render distance.
                Math.max(0, integer(json, "render_distance", 0)),
                flag(json, "fog"),
                flag(json, "shaders"),
                shaderPack(json));
    }

    static String shaderPack(JsonObject json) {
        JsonElement value = json.get("shader_pack");
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("shader_pack must be a string");
        }
        return value.getAsString();
    }

    private static Boolean flag(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsBoolean();
    }

    private static double number(JsonObject json, String key, double fallback) {
        JsonElement value = json.get(key);
        return value == null || value.isJsonNull() ? fallback : value.getAsDouble();
    }

    private static int integer(JsonObject json, String key, int fallback) {
        JsonElement value = json.get(key);
        return value == null || value.isJsonNull() ? fallback : (int) Math.round(value.getAsDouble());
    }
}
