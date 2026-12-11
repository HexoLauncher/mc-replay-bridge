package dev.mcreplay.bridge.flashback;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.keyframe.handler.MinecraftKeyframeHandler;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.state.EditorState;
import com.moulberry.flashback.state.EditorStateManager;
import dev.mcreplay.bridge.ReplayBackend;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;

import java.lang.reflect.Field;
import java.nio.file.Path;

/**
 * Flashback (.zip recordings). A Flashback replay runs as an integrated server
 * ({@link ReplayServer}) that streams the recording to the client like a world; the
 * camera is the local spectator player.
 *
 * <p>Seeking is asynchronous: {@code goToReplayTick} is picked up by the server thread
 * on its next tick, which then plays the recording forward from the nearest snapshot
 * until its current tick reaches the target. Replay time is ticks at the nominal 20 per
 * second, the same clock the editor uses for Flashback recordings.
 */
public final class FlashbackBackend implements ReplayBackend {
    private static final int MS_PER_TICK = 50;

    private Field currentTick;

    @Override
    public String id() {
        return "flashback";
    }

    @Override
    public boolean loaded() {
        return Flashback.getConfig() != null;
    }

    @Override
    public boolean isOpen() {
        return Flashback.getReplayServer() != null;
    }

    @Override
    public void open(Path file) {
        // Leaves the current world (another replay included) and starts the replay server.
        Flashback.openReplayWorld(file);
    }

    @Override
    public boolean worldReady() {
        Minecraft mc = Minecraft.getInstance();
        ReplayServer server = Flashback.getReplayServer();
        //? if >=26.2 {
        /*if (server == null || mc.level == null || mc.player == null || mc.gui.screen() != null) return false;
        *///?} else {
        if (server == null || mc.level == null || mc.player == null || mc.screen != null) return false;
        //?}
        server.replayPaused = true;
        return true;
    }

    @Override
    public int timeMs() {
        ReplayServer server = Flashback.getReplayServer();
        return server == null ? -1 : server.getReplayTick() * MS_PER_TICK;
    }

    @Override
    public int durationMs() {
        ReplayServer server = Flashback.getReplayServer();
        return server == null ? 0 : server.getTotalReplayTicks() * MS_PER_TICK;
    }

    @Override
    public void seek(int ms) {
        ReplayServer server = Flashback.getReplayServer();
        server.replayPaused = true;
        int tick = Math.max(0, Math.min(server.getTotalReplayTicks(), Math.round(ms / (float) MS_PER_TICK)));
        if (tick != server.getReplayTick() || pendingJump(server) >= 0) server.goToReplayTick(tick);
    }

    @Override
    public boolean seekDone() {
        ReplayServer server = Flashback.getReplayServer();
        if (server == null) return true;
        return pendingJump(server) < 0 && !server.fastForwarding && currentTick(server) == server.getReplayTick();
    }

    @Override
    public int framesAfterSeek() {
        // The server's packets reach the client's queue right away and are applied at the start of a frame.
        return 3;
    }

    @Override
    public void placeCamera(double x, double y, double z, float yaw, float pitch, float roll) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        // Flashback's own camera keyframes: stops spectating an entity, moves the spectator
        // (feet position) and sets its roll override.
        double eye = mc.player.getEyeY() - mc.player.getY();
        new MinecraftKeyframeHandler(mc).applyCameraPosition(new Vector3d(x, y - eye, z), yaw, pitch, roll);
    }

    @Override
    public void setFov(Double fov) {
        // Flashback answers the FOV query itself during replays, ahead of FovMixin; use its
        // own FOV override instead (the one in its Visuals menu).
        EditorState state = EditorStateManager.getCurrent();
        if (state == null) return;
        if (fov != null) state.replayVisuals.setFov(fov.floatValue());
        else state.replayVisuals.overrideFov = false;
    }

    @Override
    public String editorStateJson() throws Exception {
        // Flashback's EditorState.save writes exactly what it would autosave.
        EditorState state = EditorStateManager.getCurrent();
        if (state == null) return null;
        Path temp = java.nio.file.Files.createTempFile("mc-replay-editor-state", ".json");
        try {
            state.save(temp);
            return java.nio.file.Files.readString(temp);
        } finally {
            java.nio.file.Files.deleteIfExists(temp);
        }
    }

    /** The tick a requested jump is heading to, or -1. */
    private static int pendingJump(ReplayServer server) {
        //? if >=26.1 {
        /*return server.jumpToTick;
        *///?} else {
        return server.jumpToTick();
        //?}
    }

    /** The tick the server has played up to; {@code getReplayTick()} is where it is heading. */
    private int currentTick(ReplayServer server) {
        try {
            if (currentTick == null) {
                currentTick = ReplayServer.class.getDeclaredField("currentTick");
                currentTick.setAccessible(true);
            }
            return currentTick.getInt(server);
        } catch (ReflectiveOperationException e) {
            // Unknown Flashback version: fall back to the pending-jump check alone.
            return server.getReplayTick();
        }
    }
}
