package dev.mcreplay.bridge;

import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * The replay mod the bridge drives. Each one has an adapter in its own package
 * ({@code replaymod}, {@code flashback}) that is only compiled for the Minecraft versions
 * that mod exists in (see build.gradle.kts). Every method runs on the client thread.
 */
public interface ReplayBackend {
    /** Mod id of the replay mod, reported in {@code /status}. */
    String id();

    /** The replay mod has finished initialising. */
    boolean loaded();

    /** A replay is open (its world may still be loading). */
    boolean isOpen();

    /** Closes any open replay and starts opening this one; the world arrives over the following ticks. */
    void open(Path file) throws Exception;

    /** Leaves the current replay and releases the recording before returning. */
    void close() throws Exception;

    /** The open replay's world and camera are ready. Also keeps playback paused. */
    boolean worldReady();

    int timeMs();

    int durationMs();

    Export.Plan prepareExport(Export.Request request);

    /** Moves the replay to {@code ms}, already clamped to the duration. */
    void seek(int ms);

    /** The last seek has reached the client world. Seeks that finish inside {@link #seek} are always done. */
    default boolean seekDone() {
        return true;
    }

    /** Frames to render once a seek is done, so the packets it produced are applied. */
    default int framesAfterSeek() {
        return 2;
    }

    /** Puts the camera's eye at (x, y, z). */
    void placeCamera(double x, double y, double z, float yaw, float pitch, float roll);

    /**
     * For replay mods that set the FOV themselves and would override {@link dev.mcreplay.bridge.mixin.FovMixin}:
     * the FOV in degrees, or null to give it back.
     */
    default void setFov(Double fov) {}

    /**
     * The replay mod's own saved form of its editor state (camera keyframes and the like)
     * for the open replay, or null when it has none. Lets the editor check what a replay
     * mod actually loaded from files the editor wrote.
     */
    default String editorStateJson() throws Exception {
        return null;
    }

    /** Backend-specific fields for {@code /status}. */
    default void addStatus(JsonObject json) {}

    /** Seeking is indexed (Replay Mod's quick mode). Backends without such a mode are always quick. */
    default boolean quickMode() {
        return true;
    }

    default boolean supportsQuickMode() {
        return false;
    }

    /** Switches quick mode; completes when the switch is finished. */
    default CompletableFuture<Void> setQuickMode(boolean enabled) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Why frames cannot be rendered yet (shown to the user), or {@code null}. Replay Mod
     * reports its quick-mode indexing here: a full-mode seek meanwhile would replay every
     * packet up to the target on the client thread, which takes minutes on a busy server.
     */
    default String busyReason() {
        return null;
    }

    /** The adapter for the replay mod installed alongside the bridge. */
    static ReplayBackend detect() {
        FabricLoader loader = FabricLoader.getInstance();
        for (String[] candidate : new String[][]{
                {"flashback", "dev.mcreplay.bridge.flashback.FlashbackBackend"},
                {"replaymod", "dev.mcreplay.bridge.replaymod.ReplayModBackend"}}) {
            if (!loader.isModLoaded(candidate[0])) continue;
            try {
                return (ReplayBackend) Class.forName(candidate[1]).getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                // This bridge build has no adapter for that mod (wrong Minecraft version's jar).
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("could not start the " + candidate[0] + " adapter", e);
            }
        }
        throw new IllegalStateException("no supported replay mod (Replay Mod or Flashback) for this bridge build");
    }
}
