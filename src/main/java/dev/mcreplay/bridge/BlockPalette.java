package dev.mcreplay.bridge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Exports the client's block-state table for the editor's terrain map: for every
 * numeric state ID (the IDs in chunk packets), the vanilla map colour and how the
 * map should treat it. The editor ships the 1.20.1 export as
 * {@code assets/block_palette_1_20_1.bin}.
 *
 * <p>Format (little endian): {@code "MCBP"}, u32 version (1), u32 state count, then per
 * state {@code r, g, b, kind}; after that, u32 block count and per block
 * {@code u32 first state id, u16 name length, UTF-8 name}.
 *
 * <p>Kind, low nibble: 0 invisible, 1 solid, 2 water, 3 lava, 4 decoration (skipped,
 * e.g. flowers and torches), 5 thin cover (snow layers, carpets). Bit 0x10: the state
 * holds water (waterlogged, seagrass, kelp).
 */
final class BlockPalette {
    static final int INVISIBLE = 0, SOLID = 1, WATER = 2, LAVA = 3, DECORATION = 4, COVER = 5;
    static final int HAS_WATER = 0x10;

    private BlockPalette() {}

    static byte[] export() {
        int count = Block.BLOCK_STATE_REGISTRY.size();
        ByteArrayOutputStream out = new ByteArrayOutputStream(16 + count * 4);
        out.writeBytes("MCBP".getBytes(StandardCharsets.US_ASCII));
        u32(out, 1);
        u32(out, count);
        for (int id = 0; id < count; id++) {
            BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
            int[] entry = state == null ? new int[]{0, INVISIBLE} : classify(state);
            out.write((entry[0] >> 16) & 0xff);
            out.write((entry[0] >> 8) & 0xff);
            out.write(entry[0] & 0xff);
            out.write(entry[1]);
        }
        java.util.List<Block> blocks = BuiltInRegistries.BLOCK.stream().toList();
        u32(out, blocks.size());
        for (Block block : blocks) {
            u32(out, Block.BLOCK_STATE_REGISTRY.getId(block.getStateDefinition().getPossibleStates().get(0)));
            byte[] name = BuiltInRegistries.BLOCK.getKey(block).toString().getBytes(StandardCharsets.UTF_8);
            out.write(name.length & 0xff);
            out.write((name.length >> 8) & 0xff);
            out.writeBytes(name);
        }
        return out.toByteArray();
    }

    /**
     * Returns {rgb, kind}. Uses classes and block instances only: tags are unbound until a
     * world loads, and this also runs on the title screen.
     */
    private static int[] classify(BlockState state) {
        Fluid fluid = state.getFluidState().getType();
        //? if >=26.4 {
        /*boolean holdsWater = fluid == Fluids.WATER;
        if (state.getBlock() instanceof LiquidBlock || state.is(Blocks.BUBBLE_COLUMN)) {
            // Vanilla's default water tint and a lava orange read better in 3D than map colours.
            return fluid == Fluids.LAVA ? new int[]{0xD96415, LAVA} : new int[]{0x3F76E4, WATER | HAS_WATER};
        }
        *///?} else {
        boolean holdsWater = Fluids.WATER.isSame(fluid);
        if (state.getBlock() instanceof LiquidBlock || state.is(Blocks.BUBBLE_COLUMN)) {
            // Vanilla's default water tint and a lava orange read better in 3D than map colours.
            return Fluids.LAVA.isSame(fluid) ? new int[]{0xD96415, LAVA} : new int[]{0x3F76E4, WATER | HAS_WATER};
        }
        //?}
        if (state.isAir() || state.getRenderShape() == RenderShape.INVISIBLE) return new int[]{0, INVISIBLE};
        int water = holdsWater ? HAS_WATER : 0;
        MapColor map = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        int rgb = map == null ? 0 : map.col;
        if (state.is(Blocks.SNOW) || state.getBlock() instanceof CarpetBlock) {
            return new int[]{rgb, COVER | water};
        }
        //? if >=26.3 {
        /*if (state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) return new int[]{rgb, DECORATION | water};
        *///?} else {
        if (!state.blocksMotion()) return new int[]{rgb, DECORATION | water};
        //?}
        if (map == MapColor.NONE) {
            // Glass and similar blocks are blank on vanilla maps; a light tint keeps roofs visible.
            rgb = 0xC8DCE6;
        }
        return new int[]{rgb, SOLID | water};
    }

    private static void u32(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
        out.write((value >> 16) & 0xff);
        out.write((value >> 24) & 0xff);
    }
}
