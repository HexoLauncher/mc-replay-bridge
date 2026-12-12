package dev.mcreplay.bridge.replaymod;

import com.google.gson.JsonObject;
import com.replaymod.replay.FullReplaySender;
import com.replaymod.replay.QuickReplaySender;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.ReplaySender;
import com.replaymod.replay.camera.CameraEntity;
import dev.mcreplay.bridge.BridgeMod;
import dev.mcreplay.bridge.Export;
import dev.mcreplay.bridge.ReplayBackend;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/** Replay Mod (.mcpr). */
public final class ReplayModBackend implements ReplayBackend {
    private Method skipInterpolation;
    private Field quickSenderField;
    /** Quick-mode indexing in progress, and the replay it belongs to. */
    private CompletableFuture<Void> pendingQuick;
    private ReplayHandler pendingQuickHandler;
    private long pendingQuickSince;
    /** True while VideoRenderer is actively rendering in full mode. */
    private boolean exportInProgress;
    /** Quick mode finished indexing during export; activate once export ends. */
    private ReplayHandler deferredQuickHandler;
    private CompletableFuture<Void> deferredQuickFuture;

    @Override
    public String id() {
        return "replaymod";
    }

    @Override
    public boolean loaded() {
        return ReplayModReplay.instance != null;
    }

    @Override
    public boolean isOpen() {
        return handler() != null;
    }

    @Override
    public void open(Path file) throws Exception {
        ReplayModReplay replay = ReplayModReplay.instance;
        close();
        // checkModCompat=false: no one is there to click the "Incompatibility detected"
        // dialog, which appears whenever the recording had extra client mods installed.
        replay.startReplay(replay.getCore().files.open(file), false, true);
    }

    @Override
    public void close() throws Exception {
        ReplayHandler handler = handler();
        if (handler == null) return;
        // endReplay terminates playback and closes the ReplayFile's ZIP handle synchronously
        // without waiting for any background QuickReplaySender indexing thread.
        handler.endReplay();
        if (pendingQuickHandler == handler) {
            pendingQuick.completeExceptionally(new IllegalStateException("replay closed while indexing"));
            pendingQuick = null;
            pendingQuickHandler = null;
        }
        if (deferredQuickHandler == handler) {
            deferredQuickHandler = null;
            deferredQuickFuture = null;
        }
        exportInProgress = false;
    }

    @Override
    public boolean worldReady() {
        ReplayHandler handler = handler();
        if (handler == null || Minecraft.getInstance().level == null || handler.getCameraEntity() == null) return false;
        handler.getReplaySender().setReplaySpeed(0);
        return true;
    }

    @Override
    public int timeMs() {
        ReplayHandler handler = handler();
        return handler == null ? -1 : handler.getReplaySender().currentTimeStamp();
    }

    @Override
    public int durationMs() {
        ReplayHandler handler = handler();
        return handler == null ? 0 : handler.getReplayDuration();
    }

    @Override
    public Export.Plan prepareExport(Export.Request request) {
        return ReplayModExport.prepare(handler(), request, this);
    }

    /**
     * Prepares Replay Mod for native {@code VideoRenderer} export in full mode.
     * Returns whether quick mode was active beforehand so {@link #endExport} can restore it.
     */
    boolean beginExport(ReplayHandler handler) {
        exportInProgress = true;
        boolean wasQuick = handler.isQuickMode();
        if (wasQuick) {
            // Reset QuickReplaySender to 0 before leaving quick mode so ReplayHandler.setQuickMode(false)
            // does not replay the full stream up to a late preview timestamp before VideoRenderer rewinds.
            handler.getReplaySender().sendPacketsTill(0);
            handler.setQuickMode(false);
        }
        return wasQuick;
    }

    /** Restores quick mode (or activates quick mode if indexing finished during export). */
    void endExport(ReplayHandler handler, boolean wasQuick) {
        exportInProgress = false;
        if (handler() != handler) {
            if (deferredQuickHandler == handler) {
                deferredQuickHandler = null;
                deferredQuickFuture = null;
            }
            return;
        }
        boolean activateDeferred = deferredQuickHandler == handler;
        CompletableFuture<Void> deferred = activateDeferred ? deferredQuickFuture : null;
        if (activateDeferred) {
            deferredQuickHandler = null;
            deferredQuickFuture = null;
        }
        if (wasQuick || activateDeferred) {
            try {
                handler.getReplaySender().setSyncModeAndWait();
                handler.setQuickMode(true);
                if (deferred != null) deferred.complete(null);
            } catch (Throwable t) {
                if (deferred != null) deferred.completeExceptionally(t);
                else BridgeMod.LOG.warn("Could not restore quick mode after export", t);
            }
        } else {
            // Keep full mode paused and async so preview seeks / subsequent operations stay responsive.
            ReplaySender sender = handler.getReplaySender();
            sender.setAsyncMode(true);
            sender.setReplaySpeed(0);
        }
    }

    @Override
    public void seek(int ms) {
        ReplayHandler handler = handler();
        ReplaySender sender = handler.getReplaySender();
        sender.setReplaySpeed(0);
        if (ms == sender.currentTimeStamp()) return;
        if (handler.isQuickMode()) {
            // doJump() returns early unless the sender is async, which the quick
            // sender never is. Its seek works in both directions.
            sender.sendPacketsTill(ms);
            skipTeleportInterpolation(handler);
        } else {
            handler.doJump(ms, true);
        }
    }

    @Override
    public boolean seekDone() {
        ReplayHandler handler = handler();
        return handler == null || !(handler.getReplaySender() instanceof FullReplaySender full) || !full.isHurrying();
    }

    @Override
    public int framesAfterSeek() {
        return 4;
    }

    @Override
    public void placeCamera(double x, double y, double z, float yaw, float pitch, float roll) {
        ReplayHandler handler = handler();
        if (!handler.isCameraView()) handler.spectateCamera();
        CameraEntity camera = handler.getCameraEntity();
        if (camera == null) return;
        // The entity sits below its eye.
        camera.setCameraPosition(x, y, z);
        double eye = camera.getEyeY() - camera.getY();
        if (eye != 0) camera.setCameraPosition(x, y - eye, z);
        camera.setCameraRotation(yaw, pitch, roll);
    }

    @Override
    public void addStatus(JsonObject json) {
        ReplayHandler handler = handler();
        if (handler == null) return;
        json.addProperty("quick_mode", handler.isQuickMode());
        json.addProperty("quick_mode_pending", indexing(handler));
    }

    @Override
    public String busyReason() {
        ReplayHandler handler = handler();
        if (handler == null || !indexing(handler)) return null;
        long seconds = (System.nanoTime() - pendingQuickSince) / 1_000_000_000L;
        return "Replay Mod 正在建立快速跳轉索引（已 " + seconds + " 秒，長的多人錄影需要數分鐘），完成後即可預覽";
    }

    private boolean indexing(ReplayHandler handler) {
        if (handler.isQuickMode()) return false;
        if (pendingQuickHandler != handler || pendingQuick == null || pendingQuick.isDone()) return false;
        syncQuickInitFailure(handler);
        return pendingQuickHandler == handler && pendingQuick != null && !pendingQuick.isDone();
    }

    /**
     * ReplayHandler.ensureQuickModeInitialized only invokes its Runnable on success; if the
     * underlying QuickReplaySender initPromise fails, surface that failure so quick_mode_pending
     * does not remain stuck true forever.
     */
    private void syncQuickInitFailure(ReplayHandler handler) {
        if (deferredQuickHandler == handler) return;
        try {
            if (quickSenderField == null) {
                quickSenderField = ReplayHandler.class.getDeclaredField("quickReplaySender");
                quickSenderField.setAccessible(true);
            }
            Object sender = quickSenderField.get(handler);
            if (!(sender instanceof QuickReplaySender quick)) return;
            Future<Void> promise = quick.getInitializationPromise();
            if (promise == null || !promise.isDone()) return;
            try {
                promise.get();
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                pendingQuick.completeExceptionally(cause);
                pendingQuick = null;
                pendingQuickHandler = null;
            } catch (Exception e) {
                pendingQuick.completeExceptionally(e);
                pendingQuick = null;
                pendingQuickHandler = null;
            }
        } catch (ReflectiveOperationException ignored) {
            // Different Replay Mod layout: rely on normal completion/close handling.
        }
    }

    @Override
    public boolean quickMode() {
        ReplayHandler handler = handler();
        return handler != null && handler.isQuickMode();
    }

    @Override
    public boolean supportsQuickMode() {
        return true;
    }

    /**
     * Quick mode indexes the replay once, then seeks both ways in milliseconds; full
     * mode must re-send every packet up to the target.
     */
    @Override
    public CompletableFuture<Void> setQuickMode(boolean enabled) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        ReplayHandler handler = handler();
        if (handler == null) throw new IllegalStateException("no replay open; POST /open first");
        if (!enabled) {
            handler.setQuickMode(false);
            // Full-mode doJump() only works while the full sender is async.
            handler.getReplaySender().setAsyncMode(true);
            done.complete(null);
            return done;
        }
        // Indexing a long multiplayer recording takes minutes: join the run in progress.
        if (pendingQuickHandler == handler && pendingQuick != null && !pendingQuick.isDone()) return pendingQuick;
        pendingQuick = done;
        pendingQuickHandler = handler;
        pendingQuickSince = System.nanoTime();
        // The callback may arrive off-thread; Replay Mod refuses quick mode while
        // the full sender is in async (playback) mode. It never arrives if indexing
        // fails (Replay Mod reports that in chat), e.g. when the replay is closed first.
        handler.ensureQuickModeInitialized(() -> Minecraft.getInstance().execute(() -> {
            try {
                if (handler() != handler) {
                    done.completeExceptionally(new IllegalStateException("replay closed while indexing"));
                    return;
                }
                if (exportInProgress) {
                    // Never switch ReplaySender mid-render; endExport will activate quick mode once done.
                    deferredQuickHandler = handler;
                    deferredQuickFuture = done;
                    return;
                }
                handler.getReplaySender().setSyncModeAndWait();
                handler.setQuickMode(true);
                done.complete(null);
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        }));
        return done;
    }

    private static ReplayHandler handler() {
        return ReplayModReplay.instance == null ? null : ReplayModReplay.instance.getReplayHandler();
    }

    /** Same as the end of Replay Mod's doJump: entities snap to their seeked position. */
    private void skipTeleportInterpolation(ReplayHandler handler) {
        try {
            if (skipInterpolation == null) {
                skipInterpolation = ReplayHandler.class.getDeclaredMethod("skipTeleportInterpolation", Entity.class);
                skipInterpolation.setAccessible(true);
            }
            for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
                skipInterpolation.invoke(handler, entity);
            }
        } catch (ReflectiveOperationException e) {
            BridgeMod.LOG.warn("Could not skip entity interpolation after a quick seek", e);
        }
    }
}
