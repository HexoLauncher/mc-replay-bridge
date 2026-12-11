package dev.mcreplay.bridge;

/** 24-bit bottom-up BMP, the format the editor already consumes. */
final class Bmp {
    private Bmp() {}

    /** {@code frame.rgba()} comes from glReadPixels, so rows are already bottom-up. */
    static byte[] encode(Bridge.Frame frame) {
        int width = frame.width();
        int height = frame.height();
        byte[] rgba = frame.rgba();
        int stride = (width * 3 + 3) & ~3;
        int pixelBytes = stride * height;
        byte[] bmp = new byte[54 + pixelBytes];
        bmp[0] = 'B';
        bmp[1] = 'M';
        putInt(bmp, 2, bmp.length);
        putInt(bmp, 10, 54);
        putInt(bmp, 14, 40);
        putInt(bmp, 18, width);
        putInt(bmp, 22, height);
        bmp[26] = 1;
        bmp[28] = 24;
        putInt(bmp, 34, pixelBytes);
        for (int y = 0; y < height; y++) {
            int src = y * width * 4;
            int dst = 54 + y * stride;
            for (int x = 0; x < width; x++, src += 4, dst += 3) {
                bmp[dst] = rgba[src + 2];
                bmp[dst + 1] = rgba[src + 1];
                bmp[dst + 2] = rgba[src];
            }
        }
        return bmp;
    }

    private static void putInt(byte[] out, int offset, int value) {
        out[offset] = (byte) value;
        out[offset + 1] = (byte) (value >>> 8);
        out[offset + 2] = (byte) (value >>> 16);
        out[offset + 3] = (byte) (value >>> 24);
    }
}
