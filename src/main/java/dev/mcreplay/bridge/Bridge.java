package dev.mcreplay.bridge;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
//? if >=26.3 {
/*import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
*///?} else {
import org.lwjgl.glfw.GLFW;
//?}
import org.lwjgl.system.MemoryUtil;
//? if >=1.21.5 {
/*import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Screenshot;
*///?} else {
import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
//?}

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Replay control and frame capture. The replay mod itself is behind {@link ReplayBackend}.
 * Every method touching Minecraft or replay state runs on the client (render) thread;
 * HTTP threads only wait on futures.
 */
public final class Bridge {
    /** Bridge<->host HTTP contract version; bump only on incompatible API changes. */
    public static final int API_VERSION = 1;
    public static org.joml.Matrix4f depthProjection;
    public static boolean depthPending() { return pending != null && pending.request.depth(); }

    public static void onLevelRendered() {
        if (!depthPending()) return;
        //? if <1.21.6 {
        depthProjection = new org.joml.Matrix4f(com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix());
        //?}
        //? if >=26.2 {
        /*if (depthProjection != null) DepthCapture.copy(Minecraft.getInstance().gameRenderer.mainRenderTarget(), depthProjection);
        *///?} else {
        if (depthProjection != null) DepthCapture.copy(Minecraft.getInstance().getMainRenderTarget(), depthProjection);
        //?}
    }
    /** Read by {@link dev.mcreplay.bridge.mixin.FovMixin}; null keeps the player's FOV. */
    public static volatile Double fovOverride;
    /** Read by {@link dev.mcreplay.bridge.mixin.FogRendererMixin}; false pushes terrain fog out of sight. */
    public static volatile boolean fogEnabled = true;

    /** Frames rendered at a new camera before capture while a shader pack is in use. */
    static final int SHADER_SETTLE_FRAMES = 12;

    private static ReplayBackend backend;
    private static Capture pending;
    /** Set when a replay world was just loaded; its first capture waits for chunk builds. */
    private static boolean freshWorld;
    private static String openPath;
    private static FileTime openModified;
    private static long openSize;
    private static boolean configured;
    private static int requestedGlfwWidth;
    private static int requestedGlfwHeight;

    private Bridge() {}

    record Frame(int width, int height, byte[] rgba, int replayMs, double jumpMs, int waitedFrames,
                 double totalMs, boolean terrainComplete, double readbackMs, double scaleMs, DepthCapture.Result depth) {}

    private static final class Capture {
        final FrameRequest request;
        final CompletableFuture<Frame> future = new CompletableFuture<>();
        final long started = System.nanoTime();
        /** Set while an asynchronous seek is under way; frames are only counted after it. */
        long seekStarted;
        double jumpMs;
        int frames;
        /** Frames to render before capturing; raised while chunks rebuild. */
        int minFrames = 2;
        int maxFrames;
        boolean resizeLogged;
        String busyReason;
        CompletableFuture<DepthCapture.Result> depth;

        Capture(FrameRequest request) {
            this.request = request;
            this.maxFrames = request.maxWaitFrames();
        }
    }

    /** Client thread; the replay mods are initialised by the time the server takes requests. */
    private static ReplayBackend backend() {
        if (backend == null) backend = ReplayBackend.detect();
        return backend;
    }

    static Integer maskTime() {
        ReplayBackend replay = backend();
        return replay.isOpen() ? replay.timeMs() : null;
    }

    static Export.Plan prepareExport(Export.Request request) {
        ReplayBackend replay = backend();
        if (!replay.isOpen() || Minecraft.getInstance().level == null) {
            throw new IllegalArgumentException("open a replay with a camera path before exporting");
        }
        if (request.endMs() > replay.durationMs()) {
            throw new IllegalArgumentException("end_ms exceeds the open replay duration");
        }
        Shaders.validatePack(request.shaderPack());
        Export.Plan plan = replay.prepareExport(request);
        if (request.shaderPack() == null) return plan;
        return (output, job) -> {
            Shaders.applySettings(request.shaderPack(), null, request.shaders());
            return plan.render(output, job);
        };
    }

    // ---------------------------------------------------------------- HTTP side

    /** The replay mod's editor state for the open replay, as it would save it. */
    static JsonObject editorState() throws Exception {
        return onClient(() -> {
            String saved;
            try {
                saved = backend().editorStateJson();
            } catch (Exception e) {
                throw new IllegalStateException("reading the editor state failed: " + e, e);
            }
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            json.add("state", saved == null ? com.google.gson.JsonNull.INSTANCE : com.google.gson.JsonParser.parseString(saved));
            return json;
        }, 10);
    }

    static JsonObject status() throws Exception {
        return onClient(() -> {
            Minecraft mc = Minecraft.getInstance();
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            json.addProperty("api_version", API_VERSION);
            json.addProperty("minecraft", FabricLoader.getInstance().getModContainer("minecraft")
                    .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse(null));
            // Lets the editor check which recordings this client can play.
            json.addProperty("protocol", net.minecraft.SharedConstants.getProtocolVersion());
            ReplayBackend replay = backend();
            json.addProperty("backend", replay.id());
            json.addProperty("ready", clientReady());
            boolean open = replay.isOpen();
            json.addProperty("replay_open", open);
            json.addProperty("world_loaded", mc.level != null);
            json.addProperty("path", openPath);
            if (open) {
                json.addProperty("replay_ms", replay.timeMs());
                json.addProperty("duration_ms", replay.durationMs());
                replay.addStatus(json);
            }
            //? if >=26.2 {
            /*if (mc.gui.screen() != null) {
                json.addProperty("screen", mc.gui.screen().getClass().getName());
                json.addProperty("screen_title", mc.gui.screen().getTitle().getString());
            }
            *///?} else {
            if (mc.screen != null) {
                json.addProperty("screen", mc.screen.getClass().getName());
                json.addProperty("screen_title", mc.screen.getTitle().getString());
            }
            //?}
            //? if >=26.2 {
            /*RenderTarget target = mc.gameRenderer.mainRenderTarget();
            *///?} else {
            RenderTarget target = mc.getMainRenderTarget();
            //?}
            json.addProperty("width", target.width);
            json.addProperty("height", target.height);
            //? if >=1.21.9 {
            /*json.addProperty("fps", mc.getFps() + " fps");
            *///?} else {
            json.addProperty("fps", mc.fpsString);
            //?}
            json.addProperty("render_distance", mc.options.renderDistance().get());
            json.addProperty("fog", fogEnabled);
            json.add("shaders", Shaders.status());
            return json;
        }, 5);
    }

    /** Opens the replay and, by default, switches to quick mode for instant seeking. */
    static synchronized JsonObject open(String path, boolean quick) throws Exception {
        JsonObject json = open(path);
        if (!quick) return json;
        // Replay Mod's quick mode indexes the whole recording first, which takes minutes
        // for long multiplayer ones. Do not wait: frames seek in full mode until the
        // index is ready, then the replay switches over by itself.
        boolean started = onClient(() -> {
            ReplayBackend replay = backend();
            if (!replay.supportsQuickMode() || replay.quickMode()) return false;
            long since = System.nanoTime();
            replay.setQuickMode(true).whenComplete((ok, error) -> {
                if (error != null) BridgeMod.LOG.warn("Quick mode unavailable: {}", error.toString());
                else BridgeMod.LOG.info("Quick mode ready after {} ms", (System.nanoTime() - since) / 1_000_000);
            });
            return true;
        }, 30);
        if (!started) return json;
        JsonObject updated = status();
        updated.add("reused", json.get("reused"));
        updated.add("open_ms", json.get("open_ms"));
        return updated;
    }

    private static JsonObject open(String path) throws Exception {
        File file = new File(path).getAbsoluteFile();
        if (!file.isFile()) throw new IllegalArgumentException("recording not found: " + file);
        BasicFileAttributes attributes = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
        long started = System.nanoTime();
        // The server starts before resource loading ends; opening a replay under the
        // loading overlay fails halfway (and leaves Replay Mod's in-memory file lock held).
        long readyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
        while (!onClient(Bridge::clientReady, 10)) {
            if (System.nanoTime() > readyDeadline) throw new IllegalStateException("Minecraft did not finish loading within 180 s");
            Thread.sleep(100);
        }
        boolean reused = onClient(() -> {
            configure();
            ReplayBackend replay = backend();
            if (replay.isOpen() && file.getPath().equals(openPath)
                    && attributes.lastModifiedTime().equals(openModified) && attributes.size() == openSize) return true;
            try {
                openPath = null;
                replay.open(file.toPath());
                openPath = file.getPath();
                openModified = attributes.lastModifiedTime();
                openSize = attributes.size();
                freshWorld = true;
            } catch (Exception e) {
                throw new IllegalStateException(replay.id() + " could not open " + file + ": " + e, e);
            }
            return false;
        }, 60);
        // The replay world arrives over the following ticks.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        while (true) {
            boolean ready = onClient(() -> {
                if (!backend().worldReady()) return false;
                //? if >=26.2 {
                /*var hud = Minecraft.getInstance().gui.hud;
                if (!hud.isHidden()) hud.toggle();
                *///?} else {
                Minecraft.getInstance().options.hideGui = true;
                //?}
                return true;
            }, 10);
            if (ready) break;
            if (System.nanoTime() > deadline) throw new IllegalStateException("replay world did not load within 120 s");
            Thread.sleep(50);
        }
        JsonObject json = status();
        json.addProperty("reused", reused);
        json.addProperty("open_ms", (System.nanoTime() - started) / 1e6);
        return json;
    }

    // Serialize replay open and close across their client-thread handoffs.
    static synchronized JsonObject close() throws Exception {
        return onClient(() -> {
            ReplayBackend replay = backend();
            boolean closed = replay.isOpen();
            if (closed) {
                // Flashback renders a saving screen during disconnect. A pending capture must
                // stop before those frames can be mistaken for replay footage.
                if (pending != null) {
                    pending.future.completeExceptionally(new IllegalStateException("replay closed during capture"));
                    pending = null;
                    DepthCapture.reset();
                }
                try {
                    replay.close();
                } catch (Exception e) {
                    throw new IllegalStateException(replay.id() + " could not close the replay: " + e, e);
                }
                Minecraft mc = Minecraft.getInstance();
                if (replay.isOpen() || mc.level != null) {
                    throw new IllegalStateException("replay world did not close");
                }
                var title = new net.minecraft.client.gui.screens.TitleScreen();
                //? if >=26.2 {
                /*mc.gui.setScreen(title);
                *///?} else {
                mc.setScreen(title);
                //?}
                Mask.setLevel(null);
            }
            openPath = null;
            openModified = null;
            openSize = 0;
            freshWorld = false;
            JsonObject result = new JsonObject();
            result.addProperty("ok", true);
            result.addProperty("closed", closed);
            return result;
        }, 60);
    }

    static JsonObject quickMode(boolean enabled) throws Exception {
        long started = System.nanoTime();
        CompletableFuture<Void> done = onClient(() -> {
            if (!backend().isOpen()) throw new IllegalStateException("no replay open; POST /open first");
            return backend().setQuickMode(enabled);
        }, 30);
        try {
            done.get(900, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
        JsonObject json = status();
        json.addProperty("switch_ms", (System.nanoTime() - started) / 1e6);
        return json;
    }

    /** The replay cannot render frames yet; answered with 503 and the reason. */
    static final class Busy extends RuntimeException {
        Busy(String reason) {
            super(reason);
        }
    }

    static Frame frame(FrameRequest request) throws Exception {
        Capture capture = onClient(() -> begin(request), 120);
        if (capture.busyReason != null) throw new Busy(capture.busyReason);
        Frame frame = capture.future.get(120, TimeUnit.SECONDS);
        if (capture.depth != null) {
            DepthCapture.Result depth = capture.depth.get(120, TimeUnit.SECONDS);
            frame = new Frame(frame.width(), frame.height(), frame.rgba(), frame.replayMs(), frame.jumpMs(),
                    frame.waitedFrames(), frame.totalMs(), frame.terrainComplete(), frame.readbackMs(), frame.scaleMs(), depth);
        }
        if (request.width() > 0 && request.height() > 0
                && (frame.width() != request.width() || frame.height() != request.height())) {
            frame = scaled(frame, request.width(), request.height());
        }
        return frame;
    }

    // ---------------------------------------------------------- client thread

    private static Capture begin(FrameRequest request) {
        Minecraft mc = Minecraft.getInstance();
        Shaders.validatePack(request.shaderPack());
        configure();
        ReplayBackend replay = backend();
        if (!replay.isOpen() || mc.level == null) throw new IllegalStateException("no replay open; POST /open first");
        Capture capture = new Capture(request);
        capture.busyReason = replay.busyReason();
        if (capture.busyReason != null) return capture;
        if (freshWorld) {
            freshWorld = false;
            capture.minFrames = 30;
            capture.maxFrames = Math.max(capture.maxFrames, 600);
        }
        if (request.replayMs() >= 0) {
            int target = Math.max(0, Math.min(replay.durationMs(), request.replayMs()));
            if (target != replay.timeMs()) capture.minFrames = Math.max(capture.minFrames, replay.framesAfterSeek());
            long jumpStarted = System.nanoTime();
            replay.seek(target);
            capture.jumpMs = (System.nanoTime() - jumpStarted) / 1e6;
            if (!replay.seekDone()) capture.seekStarted = jumpStarted;
        }
        replay.placeCamera(request.x(), request.y(), request.z(), request.yaw(), request.pitch(), request.roll());
        fovOverride = request.fov();
        replay.setFov(request.fov());
        if (request.fog() != null) fogEnabled = request.fog();
        boolean reloaded = false;
        if (Shaders.available()) {
            reloaded = Shaders.applySettings(request.shaderPack(), request.fog(), request.shaders());
        }
        if (reloaded) {
            // A new pipeline: chunk meshes and shadow maps are rebuilt.
            capture.minFrames = Math.max(capture.minFrames, 30);
            capture.maxFrames = Math.max(capture.maxFrames, 600);
        }
        if (!request.interactive() && Shaders.available() && Shaders.inUse()) {
            // Temporal anti-aliasing blends in earlier frames; let it converge on the new view.
            capture.minFrames = Math.max(capture.minFrames, SHADER_SETTLE_FRAMES);
            capture.maxFrames = Math.max(capture.maxFrames, capture.minFrames);
        }
        if (request.renderDistance() > 0) {
            // Same range as the video settings slider; changing it rebuilds the chunk renderer once.
            int chunks = Math.max(2, Math.min(32, request.renderDistance()));
            if (mc.options.renderDistance().get() != chunks) {
                mc.options.renderDistance().set(chunks);
                // The renderer reloads on a later frame and reports "all chunks rendered"
                // before it has queued any rebuild, so give it time before trusting that.
                capture.minFrames = 30;
                capture.maxFrames = Math.max(capture.maxFrames, 600);
            }
        }
        //? if >=26.2 {
        /*if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
        *///?} else {
        mc.options.hideGui = true;
        //?}
        if (request.width() > 0 && request.height() > 0) {
            //? if >=26.2 {
            /*RenderTarget target = mc.gameRenderer.mainRenderTarget();
            *///?} else {
            RenderTarget target = mc.getMainRenderTarget();
            //?}
            if ((target.width != request.width() || target.height != request.height())
                    && !canDownscaleInteractive(request, target)) {
                requestedGlfwWidth = request.width();
                requestedGlfwHeight = request.height();
                //? if >=26.3 {
                /*SDLVideo.SDL_SetWindowSize(window(mc), request.width(), request.height());
                *///?} else {
                GLFW.glfwSetWindowSize(window(mc), request.width(), request.height());
                //?}
                repairFramebufferSize(mc, request.width(), request.height());
            }
        }
        capture.maxFrames = Math.max(capture.maxFrames, capture.minFrames);
        if (pending != null) pending.future.completeExceptionally(new IllegalStateException("superseded by a newer frame request"));
        pending = capture;
        DepthCapture.reset();
        return capture;
    }

    /** Called right before the frame is presented (see MinecraftMixin). */
    public static void onFrameRendered(Minecraft mc) {
        keepWindowHidden(mc);
        muteMusicOnce(mc);
        Capture capture = pending;
        Mask.updateTime(maskTime());
        boolean maskReady = Mask.frameReady(mc.level);
        if (capture == null) return;
        if (capture.seekStarted != 0) {
            // Frames before an asynchronous seek lands do not count toward settling.
            if (!backend.seekDone()) return;
            capture.jumpMs = (System.nanoTime() - capture.seekStarted) / 1e6;
            capture.seekStarted = 0;
            capture.frames = 0;
            capture.minFrames = Math.max(capture.minFrames, backend.framesAfterSeek());
            capture.maxFrames = Math.max(capture.maxFrames, capture.minFrames);
            // The seek may have moved or re-spawned the spectator camera.
            FrameRequest r = capture.request;
            backend.placeCamera(r.x(), r.y(), r.z(), r.yaw(), r.pitch(), r.roll());
        }
        capture.frames++;
        FrameRequest request = capture.request;
        //? if >=26.2 {
        /*RenderTarget target = mc.gameRenderer.mainRenderTarget();
        *///?} else {
        RenderTarget target = mc.getMainRenderTarget();
        //?}
        boolean exactOrInteractiveSize = request.width() <= 0 || request.height() <= 0
                || (target.width == request.width() && target.height == request.height())
                || canDownscaleInteractive(request, target);
        boolean fallbackSize = !exactOrInteractiveSize && capture.frames >= 30
                && sameAspect(target.width, target.height, request.width(), request.height());
        boolean sizeMatches = exactOrInteractiveSize || fallbackSize;
        //? if >=1.21 {
        /*boolean terrain = mc.level != null && mc.levelRenderer.hasRenderedAllSections();
        *///?} else {
        boolean terrain = mc.level != null && mc.levelRenderer.hasRenderedAllChunks();
        //?}
        // Two frames: the first one after a camera move may still use stale culling.
        if (!maskReady || Mask.waitingForTerrain(terrain)) return;
        boolean settled = capture.frames >= capture.minFrames && sizeMatches
                && (terrain || !request.waitTerrain() || request.interactive());
        if (!settled && capture.frames < capture.maxFrames) {
            if (!exactOrInteractiveSize && capture.frames % 8 == 0) {
                long win = window(mc);
                int reqW = request.width() > 0 ? request.width() : requestedGlfwWidth;
                int reqH = request.height() > 0 ? request.height() : requestedGlfwHeight;
                if (!capture.resizeLogged) {
                    capture.resizeLogged = true;
                    //? if >=26.3 {
                    /*int winW = 0, winH = 0;
                    try (MemoryStack stack = MemoryStack.stackPush()) {
                        var sw = stack.mallocInt(1);
                        var sh = stack.mallocInt(1);
                        if (SDLVideo.SDL_GetWindowSize(win, sw, sh)) { winW = sw.get(0); winH = sh.get(0); }
                    }
                    var fb = mc.getWindow().queryFramebufferSize();
                    BridgeMod.LOG.warn(
                            "Window resize pending at frame {}: sdlWindow={}x{}, sdlFramebuffer={}x{}, renderTarget={}x{}, requested={}x{} (lastRequested={}x{})",
                            capture.frames, winW, winH, fb.width(), fb.height(),
                            target.width, target.height, reqW, reqH, requestedGlfwWidth, requestedGlfwHeight);
                    *///?} else {
                    int[] winW = new int[1], winH = new int[1];
                    int[] fbW = new int[1], fbH = new int[1];
                    GLFW.glfwGetWindowSize(win, winW, winH);
                    GLFW.glfwGetFramebufferSize(win, fbW, fbH);
                    BridgeMod.LOG.warn(
                            "Window resize pending at frame {}: glfwWindow={}x{}, glfwFramebuffer={}x{}, renderTarget={}x{}, requested={}x{} (lastGlfw={}x{})",
                            capture.frames, winW[0], winH[0], fbW[0], fbH[0],
                            target.width, target.height, reqW, reqH, requestedGlfwWidth, requestedGlfwHeight);
                    //?}
                }
                if (reqW > 0 && reqH > 0) {
                    requestedGlfwWidth = reqW;
                    requestedGlfwHeight = reqH;
                    //? if >=26.3 {
                    /*SDLVideo.SDL_SetWindowSize(win, reqW, reqH);
                    *///?} else {
                    GLFW.glfwSetWindowSize(win, reqW, reqH);
                    //?}
                    repairFramebufferSize(mc, reqW, reqH);
                }
            }
            return;
        }
        pending = null;
        if (request.depth()) capture.depth = DepthCapture.read(
                request.width() > 0 ? request.width() : target.width,
                request.height() > 0 ? request.height() : target.height);
        int replayMs = backend.isOpen() ? backend.timeMs() : -1;
        long readbackStarted = System.nanoTime();
        //? if >=1.21.5 {
        /*// The renderer may not be OpenGL; read the frame back the way screenshots do. The
        // image arrives once the GPU copy finishes, top row first.
        try {
            Screenshot.takeScreenshot(target, image -> {
                try (NativeImage frame = image) {
                    int width = frame.getWidth();
                    int height = frame.getHeight();
                    int row = width * 4;
                    ByteBuffer pixels = MemoryUtil.memByteBuffer(frame.getPointer(), row * height);
                    byte[] rgba = new byte[row * height];
                    // Frames are bottom-up, like glReadPixels output.
                    for (int y = 0; y < height; y++) pixels.get(y * row, rgba, (height - 1 - y) * row, row);
                    capture.future.complete(new Frame(width, height, rgba, replayMs, capture.jumpMs, capture.frames,
                            (System.nanoTime() - capture.started) / 1e6, terrain,
                            (System.nanoTime() - readbackStarted) / 1e6, 0, null));
                } catch (Throwable t) {
                    capture.future.completeExceptionally(t);
                }
            });
        } catch (Throwable t) {
            capture.future.completeExceptionally(t);
        }
        *///?} else {
        try {
            int width = target.width;
            int height = target.height;
            ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4);
            try {
                GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
                GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                byte[] rgba = new byte[width * height * 4];
                pixels.get(rgba);
                capture.future.complete(new Frame(width, height, rgba, replayMs, capture.jumpMs, capture.frames,
                        (System.nanoTime() - capture.started) / 1e6, terrain,
                        (System.nanoTime() - readbackStarted) / 1e6, 0, null));
            } finally {
                MemoryUtil.memFree(pixels);
            }
        } catch (Throwable t) {
            capture.future.completeExceptionally(t);
        }
        //?}
    }

    private static void repairFramebufferSize(Minecraft mc, int width, int height) {
        //? if >=26.3 {
        /*var fb = mc.getWindow().queryFramebufferSize();
        int fbW = fb.width(), fbH = fb.height();
        RenderTarget target = mc.gameRenderer.mainRenderTarget();
        if (fbW == width && fbH == height
                && (target.width != width || target.height != height
                    || mc.getWindow().getWidth() != width || mc.getWindow().getHeight() != height)) {
            mc.getWindow().setWidth(width);
            mc.getWindow().setHeight(height);
            mc.gameRenderer.resize(width, height);
            mc.resizeGui();
        }
        *///?} else {
        int[] w = new int[1], h = new int[1];
        GLFW.glfwGetFramebufferSize(window(mc), w, h);
        //? if >=26.2 {
        /*RenderTarget target = mc.gameRenderer.mainRenderTarget();
        *///?} else {
        RenderTarget target = mc.getMainRenderTarget();
        //?}
        if (w[0] == width && h[0] == height
                && (target.width != width || target.height != height
                    || mc.getWindow().getWidth() != width || mc.getWindow().getHeight() != height)) {
            mc.getWindow().setWidth(width);
            mc.getWindow().setHeight(height);
            //? if >=26.1 {
            /*// glfwSetWindowSize fires the resize callback synchronously, but the Window's resize flag
            // is reset at the start of the next frame before GameRenderer reads it, so the main
            // target can stay at the old size. Resize it directly.
            mc.gameRenderer.resize(width, height);
            mc.resizeGui();
            *///?} else {
            mc.resizeDisplay();
            //?}
        }
        //?}
    }

    private static void configure() {
        if (configured) return;
        configured = true;
        Minecraft mc = Minecraft.getInstance();
        // Preview frames must keep coming while the window is unfocused or hidden.
        mc.options.pauseOnLostFocus = false;
        mc.options.enableVsync().set(false);
        // Unlimited FPS starves Replay Mod's background indexing; 120 keeps captures ~2 frames (~17 ms).
        mc.options.framerateLimit().set(120);
        // HTTP camera input does not count as native input. Otherwise 1.21.2+ drops to
        // 30 FPS after 60 seconds, then 10 FPS after ten minutes in the hidden window.
        //? if >=1.21.2 {
        /*mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
        *///?}
        //? if >=1.21.11 {
        /*// Rebuilt sections fade in over ~0.75 s. After a shader / render distance reload or a far
        // seek every section is rebuilt, so settled frames would catch half-transparent terrain.
        mc.options.chunkSectionFadeInTime().set(0.0);
        *///?}
    }

    private static boolean musicMuted;

    /**
     * A preview client has no use for background music: from the first frame (the title
     * screen), the music volume is 0 and stays saved that way.
     */
    private static void muteMusicOnce(Minecraft mc) {
        if (musicMuted) return;
        musicMuted = true;
        var music = mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MUSIC);
        if (music.get() > 0) {
            music.set(0.0);
            mc.options.save();
        }
        mc.getMusicManager().stopPlaying();
    }

    /** Re-hide a preview window if the renderer or another mod made it visible. */
    private static void keepWindowHidden(Minecraft mc) {
        if (!BridgeMod.hidden()) return;
        long handle = window(mc);
        //? if >=26.3 {
        /*if ((SDLVideo.SDL_GetWindowFlags(handle) & SDLVideo.SDL_WINDOW_HIDDEN) == 0) {
            SDLVideo.SDL_HideWindow(handle);
        }
        *///?} else {
        if (GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_VISIBLE) == GLFW.GLFW_TRUE) {
            GLFW.glfwHideWindow(handle);
        }
        //?}
    }

    /** The native window handle. */
    private static long window(Minecraft mc) {
        //? if >=1.21.9 {
        /*return mc.getWindow().handle();
        *///?} else {
        return mc.getWindow().getWindow();
        //?}
    }

    /** Resources loaded and either a replay is open or the title screen is up. */
    private static boolean clientReady() {
        Minecraft mc = Minecraft.getInstance();
        //? if >=26.2 {
        /*if (mc.gui.overlay() != null || !backend().loaded()) return false;
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.AccessibilityOnboardingScreen) {
            // A new instance's first start asks about the narrator; no one is there to answer.
            mc.options.onboardAccessibility = false;
            mc.options.save();
            mc.gui.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
            return false;
        }
        return backend().isOpen() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen;
        *///?} else {
        if (mc.getOverlay() != null || !backend().loaded()) return false;
        if (mc.screen instanceof net.minecraft.client.gui.screens.AccessibilityOnboardingScreen) {
            // A new instance's first start asks about the narrator; no one is there to answer.
            mc.options.onboardAccessibility = false;
            mc.options.save();
            mc.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
            return false;
        }
        return backend().isOpen() || mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen;
        //?}
    }

    static <T> T onClient(Supplier<T> task, int timeoutSeconds) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) return task.get();
        try {
            return mc.submit(task).get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception cause ? cause : e;
        }
    }

    private static boolean sameAspect(int w1, int h1, int w2, int h2) {
        if (w1 <= 0 || h1 <= 0 || w2 <= 0 || h2 <= 0) return false;
        double a1 = (double) w1 / h1;
        double a2 = (double) w2 / h2;
        return Math.abs(a1 - a2) <= 0.02 * a2;
    }

    private static boolean canDownscaleInteractive(FrameRequest request, RenderTarget target) {
        return request.interactive()
                && target.width >= request.width()
                && target.height >= request.height()
                && sameAspect(target.width, target.height, request.width(), request.height());
    }

    private static Frame scaled(Frame frame, int width, int height) {
        long started = System.nanoTime();
        byte[] src = frame.rgba();
        byte[] out = new byte[width * height * 4];
        if (frame.width() == width * 2 && frame.height() == height * 2) {
            int srcStride = frame.width() * 4;
            int dst = 0;
            for (int y = 0; y < height; y++) {
                int row0 = (y * 2) * srcStride;
                int row1 = row0 + srcStride;
                for (int x = 0; x < width; x++) {
                    int p0 = row0 + x * 8;
                    int p1 = row1 + x * 8;
                    out[dst]     = (byte) (((src[p0]     & 0xFF) + (src[p0 + 4] & 0xFF) + (src[p1]     & 0xFF) + (src[p1 + 4] & 0xFF) + 2) >>> 2);
                    out[dst + 1] = (byte) (((src[p0 + 1] & 0xFF) + (src[p0 + 5] & 0xFF) + (src[p1 + 1] & 0xFF) + (src[p1 + 5] & 0xFF) + 2) >>> 2);
                    out[dst + 2] = (byte) (((src[p0 + 2] & 0xFF) + (src[p0 + 6] & 0xFF) + (src[p1 + 2] & 0xFF) + (src[p1 + 6] & 0xFF) + 2) >>> 2);
                    out[dst + 3] = (byte) (((src[p0 + 3] & 0xFF) + (src[p0 + 7] & 0xFF) + (src[p1 + 3] & 0xFF) + (src[p1 + 7] & 0xFF) + 2) >>> 2);
                    dst += 4;
                }
            }
        } else {
            for (int y = 0; y < height; y++) {
                int sy = y * frame.height() / height;
                for (int x = 0; x < width; x++) {
                    int sx = x * frame.width() / width;
                    System.arraycopy(src, (sy * frame.width() + sx) * 4, out, (y * width + x) * 4, 4);
                }
            }
        }
        return new Frame(width, height, out, frame.replayMs(), frame.jumpMs(), frame.waitedFrames(),
                frame.totalMs(), frame.terrainComplete(), frame.readbackMs(), (System.nanoTime() - started) / 1e6, frame.depth());
    }
}
