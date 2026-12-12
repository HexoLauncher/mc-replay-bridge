package dev.mcreplay.bridge.flashback;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.combo_options.AudioCodec;
import com.moulberry.flashback.combo_options.VideoCodec;
import com.moulberry.flashback.combo_options.VideoContainer;
import com.moulberry.flashback.exporting.ExportJob;
import com.moulberry.flashback.exporting.ExportSettings;
import com.moulberry.flashback.keyframe.impl.CameraKeyframe;
import com.moulberry.flashback.keyframe.handler.MinecraftKeyframeHandler;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.state.EditorState;
import com.moulberry.flashback.state.EditorStateManager;
import dev.mcreplay.bridge.BridgeMod;
import dev.mcreplay.bridge.Export;
import dev.mcreplay.bridge.ReplayBackend;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;

import java.lang.reflect.Field;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipFile;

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
    private Path recording;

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
        recording = file;
    }

    @Override
    public void close() {
        Minecraft mc = Minecraft.getInstance();
        // The native disconnect waits for the integrated replay server to close its ZIP file system.
        //? if >=1.21.6 {
        /*if (mc.level != null) mc.level.disconnect(net.minecraft.network.chat.Component.empty());
        mc.disconnectWithProgressScreen();
        *///?} else {
        if (mc.level != null) mc.level.disconnect();
        mc.disconnect();
        //?}
        recording = null;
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
    public Export.Plan prepareExport(Export.Request request) {
        if (Flashback.EXPORT_JOB != null) throw new IllegalArgumentException("Flashback already has an export job");
        ReplayServer server = Flashback.getReplayServer();
        EditorState embedded = embeddedState(server);
        EditorState live = embedded != null ? embedded : EditorStateManager.getCurrent();
        if (live == null) throw new IllegalArgumentException("the open replay has no camera path");
        EditorState state = live.copy();
        long stamp = state.acquireRead();
        try {
            boolean hasCamera = state.getCurrentScene(stamp).keyframeTracks.stream()
                    .anyMatch(track -> track.enabled && track.keyframesByTick.values().stream()
                            .anyMatch(CameraKeyframe.class::isInstance));
            if (!hasCamera) throw new IllegalArgumentException("the active Flashback scene has no camera path");
        } finally {
            state.release(stamp);
        }
        int start = (int) (((long) request.startMs() + MS_PER_TICK - 1) / MS_PER_TICK);
        int end = (int) (((long) request.endMs() + MS_PER_TICK - 1) / MS_PER_TICK);
        if (start >= end) throw new IllegalArgumentException("export range covers no Flashback ticks");
        var player = Minecraft.getInstance().player;
        if (player == null) throw new IllegalArgumentException("the replay world is still loading");
        var position = new net.minecraft.world.phys.Vec3(player.getX(), player.getY(), player.getZ());
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        return (output, job) -> {
            String[] encoders = VideoCodec.H264.getEncoders();
            if (encoders.length == 0) throw new IllegalStateException("Flashback found no usable H.264 encoder");
            String encoder = encoders[0];
            BridgeMod.LOG.info("Flashback export using {}", encoder);
            ExportSettings settings = new ExportSettings(request.output().getFileName().toString(), state,
                    position, yaw, pitch, request.width(), request.height(), start, end,
                    //? if >=26.1 {
                    /*com.moulberry.flashback.combo_options.ExportProjection.PERSPECTIVE, 1.0f,
                    *///?}
                    request.fps(), false,
                    //? if >=26.2 {
                    /*false,
                    *///?}
                    VideoContainer.MP4, VideoCodec.H264, encoder, 20_000_000, false, false, true,
                    //? if <26.2 {
                    request.audio(),
                    //?}
                    true, request.audio() ? AudioCodec.AAC : null, output, null);
            ExportJob nativeJob = new ExportJob(settings);
            job.onFrame(() -> {
                if (!nativeJob.isRunning()) return;
                job.progress(nativeJob.progressCount, nativeJob.progressOutOf);
                Export.applyMask((int) Math.floor((start + nativeJob.getCurrentTickDouble()) * MS_PER_TICK));
            });
            Flashback.EXPORT_JOB = nativeJob;
            try {
                nativeJob.run();
                return !job.cancelled();
            } finally {
                Flashback.EXPORT_JOB = null;
                job.onFrame(null);
            }
        };
    }

    private EditorState embeddedState(ReplayServer server) {
        if (recording == null) return null;
        try (ZipFile zip = new ZipFile(recording.toFile())) {
            var entry = zip.getEntry("editor_states/" + server.getMetadata().replayIdentifier + ".json");
            if (entry == null) return null;
            Path temp = Files.createTempFile("mc-replay-export-state", ".json");
            try (var input = zip.getInputStream(entry)) {
                Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING);
                EditorState state = EditorState.load(temp);
                if (state == null) throw new IllegalArgumentException("invalid Flashback editor state in recording");
                return state;
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("could not read Flashback editor state: " + e.getMessage(), e);
        }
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
