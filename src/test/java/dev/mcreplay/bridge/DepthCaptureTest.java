package dev.mcreplay.bridge;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.joml.Matrix4f;

/** Dependency-free checks, run by checkDepth on every supported Java/Minecraft version. */
public final class DepthCaptureTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void near(float actual, float expected) { check(Math.abs(actual-expected)<.002f); }
    public static void main(String[] args) {
        for (boolean zero : new boolean[]{false,true}) for (boolean reverse : new boolean[]{false,true}) {
            Matrix4f p = new Matrix4f().setPerspective(1, 5f/3, reverse ? 100 : .1f, reverse ? .1f : 100, zero);
            ByteBuffer raw = ByteBuffer.allocate(5*3*4).order(ByteOrder.nativeOrder());
            for (int y=0;y<3;y++) for (int x=0;x<5;x++) {
                float d = y*5+x+1;
                float ndc = (-d*p.m22()+p.m32())/(-d*p.m23()+p.m33());
                raw.putFloat(((2-y)*5+x)*4, zero ? ndc : (ndc+1)/2);
            }
            var r = DepthCapture.convert(raw,5,3,5,3,p,zero,System.nanoTime(),0);
            check(r.width()==3 && r.height()==2);
            float[] expected={1,3,5,11,13,15};
            for (int i=0;i<6;i++) near(r.values()[i],expected[i]);
            byte[] bmp={66,77,1}; // Deliberately unaligned depth offset.
            ByteBuffer packet=ByteBuffer.wrap(r.container(bmp)).order(ByteOrder.LITTLE_ENDIAN);
            check(packet.getInt(4)==1 && packet.getInt(8)==3 && packet.getInt(15)==3 && packet.getInt(19)==2);
            near(packet.getFloat(23),1);
            var scaled=DepthCapture.convert(raw,5,3,3,2,p,zero,System.nanoTime(),0);
            check(scaled.width()==2 && scaled.height()==1);
            near(scaled.values()[0],1); near(scaled.values()[1],4);
            raw.putFloat(0,Float.NaN);
            check(DepthCapture.convert(raw,5,3,5,3,p,zero,System.nanoTime(),0).values()==null);
            for (int i=0;i<15;i++) raw.putFloat(i*4,reverse ? 0 : 1);
            check(DepthCapture.convert(raw,5,3,5,3,p,zero,System.nanoTime(),0).values()==null);
            // One foreground pixel, remaining samples sky: sky stays zero, not a near occluder.
            float ndc=(-2*p.m22()+p.m32())/(-2*p.m23()+p.m33());
            raw.putFloat(0,zero ? ndc : (ndc+1)/2);
            var sky=DepthCapture.convert(raw,5,3,5,3,p,zero,System.nanoTime(),0);
            near(sky.values()[3],2); check(sky.values()[0]==0);
        }
        System.out.println("Depth math/container checks passed");
    }
}
