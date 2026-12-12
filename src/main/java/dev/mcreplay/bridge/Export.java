package dev.mcreplay.bridge;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** One bridge export at a time. HTTP readers never call the rendering thread. */
public final class Export {
    private static volatile Export current;
    private final Request request;
    private final long started = System.nanoTime();
    private volatile Status status = new Status("preparing", 0, 0, null, 0);
    private volatile boolean cancelled;
    private Runnable beforeFrame;

    public record Request(Path output, int width, int height, int fps, int startMs, int endMs, boolean audio,
                          String shaderPack, Boolean shaders) {
        static Request parse(JsonObject json) {
            JsonElement output = json == null ? null : json.get("output");
            if (output == null || !output.isJsonPrimitive() || !output.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("output must be an absolute .mp4 path");
            }
            Path path = Path.of(output.getAsString()).normalize();
            if (!path.isAbsolute() || path.getFileName() == null
                    || !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp4")) {
                throw new IllegalArgumentException("output must be an absolute .mp4 path");
            }
            if (!Files.isDirectory(path.getParent()) || Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("output requires an existing parent directory and a new filename");
            }
            int width = integer(json, "width");
            int height = integer(json, "height");
            int fps = integer(json, "fps");
            int start = integer(json, "start_ms");
            int end = integer(json, "end_ms");
            if (width < 2 || height < 2 || width > 8192 || height > 8192 || ((width | height) & 1) != 0) {
                throw new IllegalArgumentException("width and height must be even and between 2 and 8192");
            }
            if (fps < 1 || fps > 240 || start < 0 || end <= start || (long) (end - start) * fps < 1000) {
                throw new IllegalArgumentException("fps must be 1–240 and the replay range must cover at least one frame");
            }
            JsonElement audio = json.get("audio");
            if (audio != null && (!audio.isJsonPrimitive() || !audio.getAsJsonPrimitive().isBoolean())) {
                throw new IllegalArgumentException("audio must be a boolean");
            }
            JsonElement shaders = json.get("shaders");
            if (shaders != null && (!shaders.isJsonPrimitive() || !shaders.getAsJsonPrimitive().isBoolean())) {
                throw new IllegalArgumentException("shaders must be a boolean");
            }
            return new Request(path, width, height, fps, start, end, audio != null && audio.getAsBoolean(),
                    FrameRequest.shaderPack(json), shaders == null ? null : shaders.getAsBoolean());
        }

        private static int integer(JsonObject json, String key) {
            JsonElement value = json.get(key);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                try {
                    return value.getAsBigDecimal().intValueExact();
                } catch (ArithmeticException | NumberFormatException ignored) {
                    // Fractional and out-of-range values are invalid.
                }
            }
            throw new IllegalArgumentException(key + " must be a 32-bit integer");
        }
    }

    /** Prepared on the client thread, then run there after POST has been accepted. */
    @FunctionalInterface
    public interface Plan {
        boolean render(Path staging, Export job) throws Throwable;
    }

    private record Status(String state, int frame, int frames, String error, long ended) {}

    private Export(Request request) {
        this.request = request;
    }

    static void start(Request request) throws Exception {
        Plan plan = Bridge.onClient(() -> Bridge.prepareExport(request), 10);
        Export job = new Export(request);
        current = job;
        try {
            // Queue the native call separately so preparing the POST response never waits for a render.
            Minecraft.getInstance().execute(() -> job.run(plan));
        } catch (RuntimeException e) {
            job.complete("failed", e.getMessage());
            throw e;
        }
    }

    static boolean running() {
        Export job = current;
        return job != null && job.status.ended == 0;
    }

    static JsonObject status() {
        Export job = current;
        Status snapshot = job == null ? new Status("idle", 0, 0, null, 0) : job.status;
        JsonObject json = new JsonObject();
        json.addProperty("state", snapshot.state);
        json.addProperty("frame", snapshot.frame);
        json.addProperty("frames", snapshot.frames);
        if (job == null) json.add("output", JsonNull.INSTANCE);
        else json.addProperty("output", job.request.output.toString());
        json.addProperty("error", snapshot.error);
        long now = snapshot.ended == 0 ? System.nanoTime() : snapshot.ended;
        json.addProperty("elapsed_ms", job == null ? 0 : TimeUnit.NANOSECONDS.toMillis(now - job.started));
        return json;
    }

    static void cancel() {
        Export job = current;
        if (job != null && job.status.ended == 0) job.cancelled = true;
    }

    public boolean cancelled() {
        return cancelled;
    }

    public void progress(int frame, int frames) {
        status = new Status("rendering", Math.max(status.frame, frame), Math.max(status.frames, frames), null, 0);
    }

    public void encoding() {
        status = new Status("encoding", status.frame, status.frames, null, 0);
    }

    public void onFrame(Runnable callback) {
        beforeFrame = callback;
    }

    public static void beforeFlashbackFrame() {
        Export job = current;
        if (job != null && job.beforeFrame != null) job.beforeFrame.run();
    }

    public static void updatePreviewMask() {
        if (!running() && Minecraft.getInstance().level != null) Mask.updateTime(Bridge.maskTime());
    }

    public static boolean finishFlashbackFrame(boolean nativeCancelled) {
        Export job = current;
        if (job == null || job.beforeFrame == null) return nativeCancelled;
        if (nativeCancelled) job.cancelled = true;
        return job.cancelled;
    }

    public static void nativeEncoding() {
        Export job = current;
        if (job != null && job.status.state.equals("rendering")) job.encoding();
    }

    public static void applyMask(int replayMs) {
        Mask.updateTime(replayMs);
        Mask.frameReady(Minecraft.getInstance().level);
    }

    private void run(Plan plan) {
        Path directory = null;
        Path staging = null;
        String result = "cancelled";
        String error = null;
        try {
            if (!cancelled) {
                directory = Files.createTempDirectory(request.output.getParent(), ".mc-replay-export-");
                staging = directory.resolve("video.mp4");
                if (plan.render(staging, this) && !cancelled) {
                    if (!Files.isRegularFile(staging) || Files.size(staging) == 0) {
                        throw new IllegalStateException("native exporter produced no video");
                    }
                    Files.move(staging, request.output);
                    result = "done";
                }
            }
        } catch (Throwable t) {
            if (!cancelled) {
                result = "failed";
                error = t.getMessage() == null ? t.toString() : t.getMessage();
                BridgeMod.LOG.warn("Native export failed", t);
            }
        } finally {
            beforeFrame = null;
            try {
                if (staging != null) Files.deleteIfExists(staging);
                if (directory != null) Files.deleteIfExists(directory);
            } catch (Exception e) {
                BridgeMod.LOG.warn("Could not remove export staging directory {}", directory, e);
            }
            complete(result, error);
        }
    }

    private void complete(String state, String error) {
        int frames = status.frames;
        status = new Status(state, state.equals("done") ? frames : status.frame, frames, error, System.nanoTime());
    }
}
