package dev.mcreplay.bridge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import org.joml.Matrix4f;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CompletableFuture;
//? if >=26.3 {
/*import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
*///?} else if >=26.2 {
/*import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.textures.GpuTexture;
*///?} else if >=1.21.6 {
/*import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
*///?} else if >=1.21.5 {
/*import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.buffers.BufferType;
import com.mojang.blaze3d.buffers.BufferUsage;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
*///?} else {
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
//?}

/** A GPU-only snapshot before the hand/GUI clears depth. Owned by the render thread. */
final class DepthCapture {
    record Result(int width, int height, float[] values, String status, double ms) {
        byte[] container(byte[] bmp) {
            ByteBuffer out = ByteBuffer.allocate(20 + bmp.length + values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            out.put(new byte[]{'M','C','R','F'}).putInt(1).putInt(bmp.length).put(bmp);
            out.putInt(width).putInt(height);
            for (float value : values) out.putFloat(value);
            return out.array();
        }
    }
    private static int width, height;
    private static Matrix4f projection;
    private static boolean valid;
    private static double copyMs;
    //? if >=1.21.5 {
    /*private static GpuTexture texture;
    *///?} else {
    private static int fbo, texture;
    //?}

    static void reset() { valid = false; copyMs = 0; }

    static void copy(RenderTarget target, Matrix4f matrix) {
        long started = System.nanoTime();
        valid = false;
        try {
            //? if >=26.2 {
            /*var source = target.getDepthTexture();
            if (source == null || source.getFormat() != GpuFormat.D32_FLOAT) return;
            var device = RenderSystem.getDevice();
            if (texture == null || width != target.width || height != target.height) {
                if (texture != null) texture.close();
                width = target.width; height = target.height;
                texture = device.createTexture("bridge depth", GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST,
                        GpuFormat.D32_FLOAT, width, height, 1, 1);
            }
            device.createCommandEncoder().copyTextureToTexture(source, texture, 0, 0, 0, 0, 0, width, height);
            *///?} else if >=1.21.6 {
            /*var source = target.getDepthTexture();
            if (source == null || source.getFormat() != TextureFormat.DEPTH32) return;
            var device = RenderSystem.getDevice();
            if (texture == null || width != target.width || height != target.height) {
                if (texture != null) texture.close();
                width = target.width; height = target.height;
                texture = device.createTexture("bridge depth", GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST,
                        TextureFormat.DEPTH32, width, height, 1, 1);
            }
            device.createCommandEncoder().copyTextureToTexture(source, texture, 0, 0, 0, 0, 0, width, height);
            *///?} else if >=1.21.5 {
            /*var source = target.getDepthTexture();
            if (source == null || source.getFormat() != TextureFormat.DEPTH32) return;
            var device = RenderSystem.getDevice();
            if (texture == null || width != target.width || height != target.height) {
                if (texture != null) texture.close();
                width = target.width; height = target.height;
                texture = device.createTexture("bridge depth", TextureFormat.DEPTH32, width, height, 1);
            }
            device.createCommandEncoder().copyTextureToTexture(source, texture, 0, 0, 0, 0, 0, width, height);
            *///?} else {
            int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            try {
                if (fbo == 0) { fbo = GL30.glGenFramebuffers(); texture = GL11.glGenTextures(); }
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
                if (width != target.width || height != target.height) {
                    width = target.width; height = target.height;
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.getDepthTextureId());
                    int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                    GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, format, width, height, 0,
                            GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
                    GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, texture, 0);
                    GL11.glDrawBuffer(GL11.GL_NONE);
                }
                if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return;
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
                GL30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            } finally {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, bound);
            }
            //?}
            projection = new Matrix4f(matrix);
            valid = true;
        } catch (Exception e) {
            BridgeMod.LOG.warn("Depth copy unavailable: {}", e.toString());
        } finally { copyMs += (System.nanoTime() - started) / 1e6; }
    }

    static CompletableFuture<Result> read(int bmpWidth, int bmpHeight) {
        if (!valid) return CompletableFuture.completedFuture(none("invalid", copyMs));
        long started = System.nanoTime();
        final int w = width, h = height;
        final Matrix4f matrix = new Matrix4f(projection);
        final double copied = copyMs;
        //? if >=26.4 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        var future = new CompletableFuture<Result>();
        var buffer = RenderSystem.getDevice().createBuffer(() -> "bridge depth read", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) w*h*4);
        try {
            encoder.copyTextureToBuffer(texture, buffer, 0, 0);
            RenderSystem.queueFencedTask(() -> {
                try (buffer; var mapped = buffer.map(true, false)) {
                    future.complete(convert(mapped.data().order(ByteOrder.nativeOrder()), w, h, bmpWidth, bmpHeight, matrix, zeroToOne, started, copied));
                } catch (Exception e) { future.complete(none("invalid", copied + (System.nanoTime()-started)/1e6)); }
            });
        } catch (Exception e) { buffer.close(); future.complete(none("unsupported", copied + (System.nanoTime()-started)/1e6)); }
        return future;
        *///?} else if >=26.2 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        var future = new CompletableFuture<Result>();
        var buffer = RenderSystem.getDevice().createBuffer(() -> "bridge depth read", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) w*h*4);
        try {
            encoder.copyTextureToBuffer(texture, buffer, 0, () -> {
                try (buffer; var mapped = buffer.map(true, false)) {
                    future.complete(convert(mapped.data().order(ByteOrder.nativeOrder()), w, h, bmpWidth, bmpHeight, matrix, zeroToOne, started, copied));
                } catch (Exception e) { future.complete(none("invalid", copied + (System.nanoTime()-started)/1e6)); }
            }, 0);
        } catch (Exception e) { buffer.close(); future.complete(none("unsupported", copied + (System.nanoTime()-started)/1e6)); }
        return future;
        *///?} else if >=26.1 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean zeroToOne = RenderSystem.getDevice().isZZeroToOne();
        var future = new CompletableFuture<Result>();
        var buffer = RenderSystem.getDevice().createBuffer(() -> "bridge depth read", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) w*h*4);
        try {
            encoder.copyTextureToBuffer(texture, buffer, 0, () -> {
                try (buffer; var mapped = encoder.mapBuffer(buffer, true, false)) {
                    future.complete(convert(mapped.data().order(ByteOrder.nativeOrder()), w, h, bmpWidth, bmpHeight, matrix, zeroToOne, started, copied));
                } catch (Exception e) { future.complete(none("invalid", copied + (System.nanoTime()-started)/1e6)); }
            }, 0);
        } catch (Exception e) { buffer.close(); future.complete(none("unsupported", copied + (System.nanoTime()-started)/1e6)); }
        return future;
        *///?} else if >=1.21.11 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean zeroToOne = false;
        var future = new CompletableFuture<Result>();
        var buffer = RenderSystem.getDevice().createBuffer(() -> "bridge depth read", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) w*h*4);
        try {
            encoder.copyTextureToBuffer(texture, buffer, 0, () -> {
                try (buffer; var mapped = encoder.mapBuffer(buffer, true, false)) {
                    future.complete(convert(mapped.data().order(ByteOrder.nativeOrder()), w, h, bmpWidth, bmpHeight, matrix, zeroToOne, started, copied));
                } catch (Exception e) { future.complete(none("invalid", copied + (System.nanoTime()-started)/1e6)); }
            }, 0);
        } catch (Exception e) { buffer.close(); future.complete(none("unsupported", copied + (System.nanoTime()-started)/1e6)); }
        return future;
        *///?} else if >=1.21.6 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean zeroToOne = false;
        var future = new CompletableFuture<Result>();
        var buffer = RenderSystem.getDevice().createBuffer(() -> "bridge depth read", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, w*h*4);
        try {
            encoder.copyTextureToBuffer(texture, buffer, 0, () -> {
                try (buffer; var mapped = encoder.mapBuffer(buffer, true, false)) {
                    future.complete(convert(mapped.data().order(ByteOrder.nativeOrder()), w, h, bmpWidth, bmpHeight, matrix, zeroToOne, started, copied));
                } catch (Exception e) { future.complete(none("invalid", copied + (System.nanoTime()-started)/1e6)); }
            }, 0);
        } catch (Exception e) { buffer.close(); future.complete(none("unsupported", copied + (System.nanoTime()-started)/1e6)); }
        return future;
        *///?} else if >=1.21.5 {
        /*var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean zeroToOne = false;
        var future = new CompletableFuture<Result>();
        var buffer = RenderSystem.getDevice().createBuffer(() -> "bridge depth read", BufferType.PIXEL_PACK, BufferUsage.STATIC_READ, w*h*4);
        try {
            encoder.copyTextureToBuffer(texture, buffer, 0, () -> {
                try (buffer; var mapped = encoder.readBuffer(buffer)) {
                    future.complete(convert(mapped.data().order(ByteOrder.nativeOrder()), w, h, bmpWidth, bmpHeight, matrix, zeroToOne, started, copied));
                } catch (Exception e) { future.complete(none("invalid", copied + (System.nanoTime()-started)/1e6)); }
            }, 0);
        } catch (Exception e) { buffer.close(); future.complete(none("unsupported", copied + (System.nanoTime()-started)/1e6)); }
        return future;
        *///?} else {
        ByteBuffer data = MemoryUtil.memAlloc(w*h*4);
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
            GL11.glReadPixels(0, 0, w, h, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, data);
            return CompletableFuture.completedFuture(convert(data, w, h, bmpWidth, bmpHeight, matrix, false, started, copied));
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            MemoryUtil.memFree(data);
        }
        //?}
    }

    static Result none(String reason, double ms) { return new Result(0, 0, null, "none:" + reason, ms); }

    // Invert z_ndc = (m22*z + m32)/(m23*z + m33), with forward depth d = -z.
    static Result convert(ByteBuffer raw, int w, int h, int bw, int bh, Matrix4f p,
                          boolean zeroToOne, long started, double copied) {
        int dw = (bw+1)/2, dh = (bh+1)/2;
        float[] out = new float[dw*dh];
        float low = Float.POSITIVE_INFINITY, high = 0;
        boolean bad = false;
        float farNdc = p.m22()/p.m23();
        boolean reversed = farNdc < (zeroToOne ? .5f : 0);
        for (int y=0; y<dh; y++) for (int x=0; x<dw; x++) {
            float nearest = Float.POSITIVE_INFINITY;
            int x0 = x*2*w/bw, x1 = Math.min(w, (Math.min(bw,x*2+2)*w+bw-1)/bw);
            int y0 = y*2*h/bh, y1 = Math.min(h, (Math.min(bh,y*2+2)*h+bh-1)/bh);
            for (int sy=y0; sy<y1; sy++) for (int sx=x0; sx<x1; sx++) {
                float z = raw.getFloat(((h-1-sy)*w+sx)*4);
                if (!Float.isFinite(z)) { bad = true; continue; }
                if (reversed ? z <= 0 : z >= 1) continue;
                float ndc = zeroToOne ? z : z*2-1;
                float d = (p.m32()-ndc*p.m33())/(p.m22()-ndc*p.m23());
                if (!Float.isFinite(d) || d <= 0) { bad = true; continue; }
                nearest = Math.min(nearest,d);
            }
            float value = Float.isFinite(nearest) ? nearest : 0;
            out[y*dw+x] = value;
            low = Math.min(low,value); high = Math.max(high,value);
        }
        double ms = copied + (System.nanoTime()-started)/1e6;
        if (bad || high == 0 || high == low) return none("invalid",ms);
        return new Result(dw,dh,out,"ok " + dw + "x" + dh,ms);
    }
}
