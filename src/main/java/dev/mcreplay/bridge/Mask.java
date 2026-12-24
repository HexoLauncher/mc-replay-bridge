package dev.mcreplay.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** Owns client-thread mask state and the displaced contents of loaded chunks. */
public final class Mask {
    private static final long MAX_VOLUME = 64_000_000;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final Long2ObjectOpenHashMap<MaskedChunk> chunks = new Long2ObjectOpenHashMap<>();
    private static final LongOpenHashSet relight = new LongOpenHashSet();
    private static Schedule schedule = new Schedule(Mode.OFF, List.of(), 0, BlockFilter.NONE);
    private static Selection selection = Selection.NONE;
    private static List<Integer> active = List.of();
    private static Integer evaluatedTime;
    private static ClientLevel level;
    private static int rebuildFrames;
    private static int terrainReadyFrames;
    private static boolean terrainPending;

    private Mask() {}

    private enum Mode { OFF, BLACKLIST, WHITELIST }

    private enum Region { NONE, WORLD, BLACKLIST, WHITELIST }

    private record BlockFilter(Mode mode, Set<Block> blocks, List<String> unknown) {
        static final BlockFilter NONE = new BlockFilter(Mode.OFF, Set.of(), List.of());

        boolean hidesNothing() {
            return mode != Mode.OFF && blocks.isEmpty();
        }

        JsonObject json() {
            JsonObject json = new JsonObject();
            json.addProperty("mode", mode.name().toLowerCase(Locale.ROOT));
            json.addProperty("ids", blocks.size());
            JsonArray missing = new JsonArray();
            for (String id : unknown) missing.add(id);
            json.add("unknown", missing);
            return json;
        }
    }

    private record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        boolean intersects(int x, int z) {
            return x <= maxX && x + 15 >= minX && z <= maxZ && z + 15 >= minZ;
        }

        JsonArray json() {
            JsonArray corners = new JsonArray();
            for (int coordinate : new int[]{minX, minY, minZ, maxX, maxY, maxZ}) corners.add(coordinate);
            return corners;
        }
    }

    private record Entry(Box box, boolean timed, Long from, Long to) {
        boolean activeAt(Integer time) {
            return from == null && to == null
                    || time != null && (from == null || from <= time) && (to == null || time < to);
        }

        JsonElement json() {
            if (!timed) return box.json();
            JsonObject json = new JsonObject();
            json.add("box", box.json());
            if (from == null) json.add("from_ms", JsonNull.INSTANCE);
            else json.addProperty("from_ms", from);
            if (to == null) json.add("to_ms", JsonNull.INSTANCE);
            else json.addProperty("to_ms", to);
            return json;
        }
    }

    private record Schedule(Mode mode, List<Entry> entries, long volume, BlockFilter blocks) {}

    private record Selection(Region region, List<Box> boxes, Mode blockMode, Set<Block> blocks) {
        static final Selection NONE = new Selection(Region.NONE, List.of(), Mode.OFF, Set.of());

        boolean canHide() {
            return region != Region.NONE;
        }

        boolean inRegion(int x, int y, int z) {
            return switch (region) {
                case NONE -> false;
                case WORLD -> true;
                case BLACKLIST -> {
                    for (Box box : boxes) if (box.contains(x, y, z)) yield true;
                    yield false;
                }
                case WHITELIST -> {
                    for (Box box : boxes) if (box.contains(x, y, z)) yield false;
                    yield true;
                }
            };
        }

        boolean isTarget(BlockState state) {
            if (state.isAir()) return false;
            return switch (blockMode) {
                case OFF -> true;
                case BLACKLIST -> blocks.contains(state.getBlock());
                case WHITELIST -> !blocks.contains(state.getBlock());
            };
        }

        boolean isMasked(int x, int y, int z, BlockState state) {
            return inRegion(x, y, z) && isTarget(state);
        }

        boolean canHideInChunk(int x, int z) {
            return switch (region) {
                case NONE -> false;
                case WORLD, WHITELIST -> true;
                case BLACKLIST -> {
                    for (Box box : boxes) if (box.intersects(x, z)) yield true;
                    yield false;
                }
            };
        }

        boolean canHideInSection(int x, int y, int z) {
            return switch (region) {
                case NONE -> false;
                case WORLD, WHITELIST -> true;
                case BLACKLIST -> {
                    for (Box box : boxes) {
                        if (box.intersects(x, z) && y <= box.maxY && y + 15 >= box.minY) yield true;
                    }
                    yield false;
                }
            };
        }

        boolean maybeHasTarget(LevelChunkSection section, Predicate<BlockState> target) {
            return blockMode == Mode.OFF || section.maybeHas(target);
        }

        boolean nearWhitelist(int x, int z) {
            if (region != Region.WHITELIST) return false;
            for (Box box : boxes) {
                // Check in detail within one light propagation radius of the kept blocks.
                if ((long) x - 15 <= box.maxX && (long) x + 30 >= box.minX
                        && (long) z - 15 <= box.maxZ && (long) z + 30 >= box.minZ) return true;
            }
            return false;
        }

        JsonObject response() {
            JsonObject json = new JsonObject();
            json.addProperty("ok", true);
            json.addProperty("mode", schedule.mode.name().toLowerCase(Locale.ROOT));
            long hidden = 0;
            for (MaskedChunk chunk : chunks.values()) hidden += chunk.states.size();
            json.addProperty("hidden", hidden);
            json.add("blocks", schedule.blocks.json());
            return json;
        }
    }

    private static final class MaskedChunk {
        final LevelChunk chunk;
        final Long2ObjectOpenHashMap<BlockState> states = new Long2ObjectOpenHashMap<>();
        final Long2ObjectOpenHashMap<BlockEntity> entities = new Long2ObjectOpenHashMap<>();
        final LongOpenHashSet lightChecks = new LongOpenHashSet();
        boolean receivedLight;

        MaskedChunk(LevelChunk chunk) {
            this.chunk = chunk;
        }

        void hide(BlockPos pos, BlockState state) {
            long key = pos.asLong();
            states.put(key, state);
            if (state.hasBlockEntity()) {
                BlockEntity entity = chunk.getBlockEntity(pos);
                if (entity != null) {
                    entities.put(key, entity);
                    chunk.removeBlockEntity(pos);
                }
            }
        }

        void apply(Selection previous) {
            ChunkPos pos = chunk.getPos();
            int startX = pos.getMinBlockX();
            int startZ = pos.getMinBlockZ();
            if (states.isEmpty() && !selection.canHideInChunk(startX, startZ)) return;
            var sections = chunk.getSections();
            BitSet dirty = new BitSet(sections.length);
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            boolean filtered = previous.blockMode != Mode.OFF || selection.blockMode != Mode.OFF;
            LightColumns columns = sampleLight(previous, startX, startZ) ? new LightColumns() : null;
            LongOpenHashSet changed = filtered ? new LongOpenHashSet() : null;
            var iterator = states.long2ObjectEntrySet().fastIterator();
            while (iterator.hasNext()) {
                Long2ObjectMap.Entry<BlockState> entry = iterator.next();
                long key = entry.getLongKey();
                BlockState state = entry.getValue();
                cursor.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
                if (selection.isMasked(cursor.getX(), cursor.getY(), cursor.getZ(), state)) continue;
                int section = level.getSectionIndex(cursor.getY());
                sections[section].setBlockState(cursor.getX() & 15, cursor.getY() & 15, cursor.getZ() & 15, state);
                BlockEntity entity = entities.remove(key);
                if (entity != null) {
                    entity.clearRemoved();
                    chunk.addAndRegisterBlockEntity(entity);
                }
                iterator.remove();
                dirty.set(section);
                if (changed != null) {
                    changed.add(key);
                    if (state.getLightEmission() > 0) lightChecks.add(key);
                } else {
                    checkLight(columns, key, state);
                }
            }
            if (selection.canHide()) {
                Predicate<BlockState> target = selection::isTarget;
                for (int i = 0; i < sections.length; i++) {
                    var section = sections[i];
                    int startY = SectionPos.sectionToBlockCoord(level.getSectionYFromSectionIndex(i));
                    if (section.hasOnlyAir() || !selection.canHideInSection(startX, startY, startZ)
                            || !selection.maybeHasTarget(section, target)) continue;
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                BlockState state = section.getBlockState(x, y, z);
                                if (state.isAir() || !selection.isMasked(startX + x, startY + y, startZ + z, state)) continue;
                                cursor.set(startX + x, startY + y, startZ + z);
                                hide(cursor, state);
                                section.setBlockState(x, y, z, AIR);
                                dirty.set(i);
                                long key = cursor.asLong();
                                if (changed != null) {
                                    changed.add(key);
                                    if (state.getLightEmission() > 0) lightChecks.add(key);
                                } else {
                                    checkLight(columns, key, state);
                                }
                            }
                        }
                    }
                }
            }
            if (dirty.isEmpty()) return;
            if (columns != null) columns.addChecks(lightChecks, startX, startZ);
            if (changed != null) addBoundaryChecks(changed);
            chunk.initializeLightSources();
            var light = level.getLightEngine();
            for (int i = dirty.nextSetBit(0); i >= 0; i = dirty.nextSetBit(i + 1)) {
                int sy = level.getSectionYFromSectionIndex(i);
                light.updateSectionStatus(SectionPos.of(startX >> 4, sy, startZ >> 4), sections[i].hasOnlyAir());
                level.setSectionDirtyWithNeighbors(startX >> 4, sy, startZ >> 4);
            }
            relight.add(chunkKey(startX >> 4, startZ >> 4));
        }

        void checkLight(LightColumns columns, long pos, BlockState state) {
            if (columns != null) columns.include(pos);
            if (columns == null || state.getLightEmission() > 0) lightChecks.add(pos);
        }

        boolean sampleLight(Selection previous, int x, int z) {
            if (previous.blockMode != Mode.OFF || selection.blockMode != Mode.OFF) return false;
            return (previous.region == Region.WHITELIST || selection.region == Region.WHITELIST)
                    && !previous.nearWhitelist(x, z) && !selection.nearWhitelist(x, z);
        }

        void addBoundaryChecks(LongOpenHashSet changed) {
            int minY = SectionPos.sectionToBlockCoord(level.getSectionYFromSectionIndex(0));
            int maxY = SectionPos.sectionToBlockCoord(level.getSectionYFromSectionIndex(chunk.getSections().length - 1)) + 15;
            var positions = changed.iterator();
            while (positions.hasNext()) {
                long pos = positions.nextLong();
                if (lightChecks.contains(pos)) continue;
                if (touchesBoundary(pos, changed, states.containsKey(pos), minY, maxY)) {
                    lightChecks.add(pos);
                }
            }
        }

        void addHiddenBoundaryChecks() {
            int minY = SectionPos.sectionToBlockCoord(level.getSectionYFromSectionIndex(0));
            int maxY = SectionPos.sectionToBlockCoord(level.getSectionYFromSectionIndex(chunk.getSections().length - 1)) + 15;
            var iterator = states.long2ObjectEntrySet().fastIterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                long pos = entry.getLongKey();
                if (entry.getValue().getLightEmission() > 0 || touchesBoundary(pos, null, true, minY, maxY)) {
                    lightChecks.add(pos);
                }
            }
        }

        boolean touchesBoundary(long pos, LongOpenHashSet group, boolean hidden, int minY, int maxY) {
            int x = BlockPos.getX(pos);
            int y = BlockPos.getY(pos);
            int z = BlockPos.getZ(pos);
            int lx = x & 15;
            int lz = z & 15;
            if (lx == 0 || lx == 15 || lz == 0 || lz == 15 || y <= minY || y >= maxY) return true;
            return isOutside(BlockPos.asLong(x - 1, y, z), group, hidden)
                    || isOutside(BlockPos.asLong(x + 1, y, z), group, hidden)
                    || isOutside(BlockPos.asLong(x, y - 1, z), group, hidden)
                    || isOutside(BlockPos.asLong(x, y + 1, z), group, hidden)
                    || isOutside(BlockPos.asLong(x, y, z - 1), group, hidden)
                    || isOutside(BlockPos.asLong(x, y, z + 1), group, hidden);
        }

        boolean isOutside(long pos, LongOpenHashSet group, boolean hidden) {
            if (group == null) return !states.containsKey(pos);
            return !group.contains(pos) || states.containsKey(pos) != hidden;
        }
    }

    /** Far from a whitelist, test both ends of each changed column and any changed emitters. */
    private static final class LightColumns {
        private final int[] bottom = new int[256];
        private final int[] top = new int[256];

        LightColumns() {
            Arrays.fill(bottom, Integer.MAX_VALUE);
            Arrays.fill(top, Integer.MIN_VALUE);
        }

        void include(long pos) {
            int column = (BlockPos.getZ(pos) & 15) * 16 + (BlockPos.getX(pos) & 15);
            int y = BlockPos.getY(pos);
            bottom[column] = Math.min(bottom[column], y);
            top[column] = Math.max(top[column], y);
        }

        void addChecks(LongOpenHashSet checks, int x, int z) {
            for (int column = 0; column < bottom.length; column++) {
                if (bottom[column] == Integer.MAX_VALUE) continue;
                checks.add(BlockPos.asLong(x + column % 16, bottom[column], z + column / 16));
                checks.add(BlockPos.asLong(x + column % 16, top[column], z + column / 16));
            }
        }
    }

    static JsonObject status() throws Exception {
        return Bridge.onClient(() -> {
            updateTime(Bridge.maskTime());
            JsonObject json = selection.response();
            json.addProperty("available", true);
            JsonArray boxes = new JsonArray();
            for (Entry entry : schedule.entries) boxes.add(entry.json());
            json.add("boxes", boxes);
            JsonArray indices = new JsonArray();
            for (int index : active) indices.add(index);
            json.add("active", indices);
            return json;
        }, 120);
    }

    static JsonObject apply(JsonObject request) throws Exception {
        Schedule next = parse(request);
        return Bridge.onClient(() -> {
            long start = System.nanoTime();
            schedule = next;
            setLevel(Minecraft.getInstance().level);
            evaluate(Bridge.maskTime());
            JsonObject json = selection.response();
            json.addProperty("boxes", schedule.entries.size());
            json.addProperty("volume", schedule.volume);
            json.addProperty("ms", (System.nanoTime() - start) / 1e6);
            return json;
        }, 120);
    }

    static void updateTime(Integer time) {
        setLevel(Minecraft.getInstance().level);
        if (!schedule.entries.isEmpty() && !Objects.equals(time, evaluatedTime)) evaluate(time);
    }

    private static void evaluate(Integer time) {
        evaluatedTime = time;
        List<Integer> indices = new ArrayList<>();
        List<Box> boxes = new ArrayList<>();
        for (int i = 0; i < schedule.entries.size(); i++) {
            Entry entry = schedule.entries.get(i);
            if (entry.activeAt(time)) {
                indices.add(i);
                boxes.add(entry.box);
            }
        }
        active = indices;
        Selection next;
        if (schedule.blocks.hidesNothing()) {
            next = Selection.NONE;
        } else if (schedule.mode == Mode.OFF) {
            next = schedule.blocks.mode == Mode.OFF
                    ? Selection.NONE
                    : new Selection(Region.WORLD, List.of(), schedule.blocks.mode, schedule.blocks.blocks);
        } else if (boxes.isEmpty()) {
            next = Selection.NONE;
        } else {
            Region region = schedule.mode == Mode.BLACKLIST ? Region.BLACKLIST : Region.WHITELIST;
            next = new Selection(region, List.copyOf(boxes), schedule.blocks.mode, schedule.blocks.blocks);
        }
        if (!selection.equals(next)) {
            Selection previous = selection;
            selection = next;
            for (MaskedChunk chunk : chunks.values()) chunk.apply(previous);
        }
    }

    private static Mode parseMode(JsonElement element, String field) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(field + " must be blacklist, whitelist, or off");
        }
        return switch (element.getAsString()) {
            case "blacklist" -> Mode.BLACKLIST;
            case "whitelist" -> Mode.WHITELIST;
            case "off" -> Mode.OFF;
            default -> throw new IllegalArgumentException(field + " must be blacklist, whitelist, or off");
        };
    }

    private static BlockFilter parseBlocks(JsonElement raw) {
        if (raw == null || raw.isJsonNull()) return BlockFilter.NONE;
        if (!raw.isJsonObject()) throw new IllegalArgumentException("blocks must be an object");
        JsonObject obj = raw.getAsJsonObject();
        Mode mode = parseMode(obj.get("mode"), "blocks.mode");
        JsonElement idsEl = obj.get("ids");
        List<String> rawIds = new ArrayList<>();
        if (idsEl != null) {
            if (!idsEl.isJsonArray()) throw new IllegalArgumentException("blocks.ids must be an array");
            for (JsonElement element : idsEl.getAsJsonArray()) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("blocks.ids entries must be strings");
                }
                rawIds.add(element.getAsString());
            }
        }
        if (mode == Mode.OFF) return BlockFilter.NONE;
        if (rawIds.isEmpty()) return new BlockFilter(mode, Set.of(), List.of());
        Map<String, Block> byId = new HashMap<>();
        BuiltInRegistries.BLOCK.stream()
                .forEach(block -> byId.put(BuiltInRegistries.BLOCK.getKey(block).toString(), block));
        Set<Block> resolved = new HashSet<>();
        Set<String> unknown = new LinkedHashSet<>();
        for (String entry : rawIds) {
            String normalized = entry.trim().toLowerCase(Locale.ROOT);
            if (normalized.isEmpty()) continue;
            String id = normalized.indexOf(':') < 0 ? "minecraft:" + normalized : normalized;
            Block block = byId.get(id);
            if (block != null) resolved.add(block);
            else unknown.add(id);
        }
        return new BlockFilter(mode, Set.copyOf(resolved), List.copyOf(unknown));
    }

    private static Long bound(JsonObject entry, String name) {
        JsonElement value = entry.get(name);
        if (value == null || value.isJsonNull()) return null;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                return value.getAsBigDecimal().longValueExact();
            } catch (ArithmeticException | NumberFormatException ignored) {
                // Report the same input error for fractional and out-of-range numbers.
            }
        }
        throw new IllegalArgumentException(name + " must be an integer or null");
    }

    private static Schedule parse(JsonObject request) {
        Mode parsed = parseMode(request == null ? null : request.get("mode"), "mode");
        if (request.has("positions")) throw new IllegalArgumentException("use boxes instead of positions");
        BlockFilter blocks = parseBlocks(request.get("blocks"));
        if (!request.has("boxes")) return new Schedule(parsed, List.of(), 0, blocks);
        JsonElement input = request.get("boxes");
        if (!input.isJsonArray()) throw new IllegalArgumentException("boxes must be an array");
        List<Entry> boxes = new ArrayList<>();
        long volume = 0;
        for (JsonElement element : input.getAsJsonArray()) {
            JsonObject entry = element.isJsonObject() ? element.getAsJsonObject() : null;
            JsonElement corners = entry == null ? element : entry.get("box");
            Long from = entry == null ? null : bound(entry, "from_ms");
            Long to = entry == null ? null : bound(entry, "to_ms");
            if (from != null && to != null && from >= to) {
                throw new IllegalArgumentException("from_ms must be less than to_ms");
            }
            if (corners == null || !corners.isJsonArray() || corners.getAsJsonArray().size() != 6) {
                throw new IllegalArgumentException("each box must contain six integer coordinates");
            }
            int[] p = new int[6];
            for (int i = 0; i < p.length; i++) {
                JsonElement coordinate = corners.getAsJsonArray().get(i);
                if (!coordinate.isJsonPrimitive() || !coordinate.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException("box coordinates must be integers");
                }
                try {
                    p[i] = coordinate.getAsBigDecimal().intValueExact();
                } catch (ArithmeticException | NumberFormatException e) {
                    throw new IllegalArgumentException("box coordinates must be 32-bit integers");
                }
            }
            Box box = new Box(Math.min(p[0], p[3]), Math.min(p[1], p[4]), Math.min(p[2], p[5]),
                    Math.max(p[0], p[3]), Math.max(p[1], p[4]), Math.max(p[2], p[5]));
            long x = (long) box.maxX - box.minX + 1;
            long y = (long) box.maxY - box.minY + 1;
            long z = (long) box.maxZ - box.minZ + 1;
            if (x > MAX_VOLUME || y > MAX_VOLUME / x || z > (MAX_VOLUME - volume) / (x * y)) {
                throw new IllegalArgumentException("total box volume exceeds 64000000 blocks");
            }
            volume += x * y * z;
            boxes.add(new Entry(box, entry != null, from, to));
        }
        return new Schedule(parsed, List.copyOf(boxes), volume, blocks);
    }

    public static void setLevel(ClientLevel current) {
        if (level == current) return;
        chunks.clear();
        relight.clear();
        rebuildFrames = 0;
        terrainReadyFrames = 0;
        terrainPending = false;
        level = current;
    }

    public static void loaded(LevelChunk chunk) {
        if (!(chunk.getLevel() instanceof ClientLevel client) || client != Minecraft.getInstance().level) return;
        setLevel(client);
        long key = chunkKey(chunk.getPos().getMinBlockX() >> 4, chunk.getPos().getMinBlockZ() >> 4);
        MaskedChunk data = new MaskedChunk(chunk);
        chunks.put(key, data);
        relight.remove(key);
        data.apply(selection);
    }

    public static void unloaded(ClientLevel client, LevelChunk chunk) {
        if (level != client) return;
        long key = chunkKey(chunk.getPos().getMinBlockX() >> 4, chunk.getPos().getMinBlockZ() >> 4);
        MaskedChunk data = chunks.get(key);
        if (data != null && data.chunk == chunk) {
            chunks.remove(key);
            relight.remove(key);
        }
    }

    public static void viewRadiusChanged(ClientChunkCache cache) {
        if (level == null || level.getChunkSource() != cache) return;
        var iterator = chunks.long2ObjectEntrySet().fastIterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            ChunkPos pos = entry.getValue().chunk.getPos();
            if (cache.hasChunk(pos.getMinBlockX() >> 4, pos.getMinBlockZ() >> 4)) continue;
            relight.remove(entry.getLongKey());
            iterator.remove();
        }
    }

    // ChunkPos's packed layout is shared across the supported versions.
    private static long chunkKey(int x, int z) {
        return (x & 0xffffffffL) | ((long) z << 32);
    }

    /** Keeps hidden states current and reconciles transitions between target and non-target blocks. */
    public static boolean update(LevelChunk chunk, BlockPos pos, BlockState state) {
        if (!selection.canHide() || chunk.getLevel() != level || level == null
                || level.isOutsideBuildHeight(pos)
                || !selection.inRegion(pos.getX(), pos.getY(), pos.getZ())) return false;
        long chunkKey = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        MaskedChunk data = chunks.get(chunkKey);
        if (data == null || data.chunk != chunk) return false;
        long key = pos.asLong();
        boolean wasHidden = data.states.containsKey(key);
        if (state.isAir()) {
            if (!wasHidden) return false;
            data.states.remove(key);
            data.entities.remove(key);
            return true;
        }
        if (!selection.isTarget(state)) {
            if (wasHidden) {
                data.states.remove(key);
                data.entities.remove(key);
            }
            return false;
        }
        data.states.put(key, state);
        BlockEntity entity = data.entities.get(key);
        if (entity != null && entity.getBlockState().is(state.getBlock())) {
            entity.setBlockState(state);
        } else {
            data.entities.remove(key);
            if (state.getBlock() instanceof EntityBlock factory) {
                entity = factory.newBlockEntity(pos.immutable(), state);
                if (entity != null) {
                    entity.setLevel(level);
                    data.entities.put(key, entity);
                }
            }
        }
        if (!wasHidden) {
            int sectionIndex = level.getSectionIndex(pos.getY());
            var section = chunk.getSections()[sectionIndex];
            BlockState current = section.getBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
            if (!current.isAir()) {
                chunk.removeBlockEntity(pos);
                section.setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, AIR);
                chunk.initializeLightSources();
                int sx = pos.getX() >> 4;
                int sy = level.getSectionYFromSectionIndex(sectionIndex);
                int sz = pos.getZ() >> 4;
                level.getLightEngine().updateSectionStatus(SectionPos.of(sx, sy, sz), section.hasOnlyAir());
                data.lightChecks.add(key);
                relight.add(chunkKey);
                level.setSectionDirtyWithNeighbors(sx, sy, sz);
            }
        }
        return true;
    }

    public static BlockEntity hiddenEntity(ClientLevel client, BlockPos pos) {
        if (level != client || !selection.canHide()) return null;
        MaskedChunk data = chunks.get(chunkKey(pos.getX() >> 4, pos.getZ() >> 4));
        return data == null ? null : data.entities.get(pos.asLong());
    }

    /** Recorded light arrives separately from section data and can overwrite local light. */
    public static void recordedLight(ClientLevel client, int x, int z) {
        if (level != client || !selection.canHide()) return;
        long key = chunkKey(x, z);
        MaskedChunk data = chunks.get(key);
        if (data != null && !data.states.isEmpty()) {
            if (selection.blockMode != Mode.OFF) {
                data.addHiddenBoundaryChecks();
            } else {
                int startX = data.chunk.getPos().getMinBlockX();
                int startZ = data.chunk.getPos().getMinBlockZ();
                LightColumns columns = data.sampleLight(selection, startX, startZ) ? new LightColumns() : null;
                var iterator = data.states.long2ObjectEntrySet().fastIterator();
                while (iterator.hasNext()) {
                    var entry = iterator.next();
                    data.checkLight(columns, entry.getLongKey(), entry.getValue());
                }
                if (columns != null) columns.addChecks(data.lightChecks, startX, startZ);
            }
            data.receivedLight = selection.region == Region.BLACKLIST || selection.blockMode != Mode.OFF;
            relight.add(key);
        }
    }

    public static boolean hasPendingLight(ClientLevel client) {
        return level == client && !relight.isEmpty();
    }

    static boolean frameReady(ClientLevel current) {
        setLevel(current);
        if (!relight.isEmpty()) {
            level.pollLightUpdates();
            var light = level.getLightEngine();
            // Publish the recorded layers first, then recalculate against the masked sections.
            light.runLightUpdates();
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            var queued = relight.iterator();
            while (queued.hasNext()) {
                MaskedChunk data = chunks.get(queued.nextLong());
                if (data.receivedLight) {
                    light.propagateLightSources(data.chunk.getPos());
                    data.receivedLight = false;
                }
                var positions = data.lightChecks.iterator();
                while (positions.hasNext()) {
                    long pos = positions.nextLong();
                    light.checkBlock(cursor.set(BlockPos.getX(pos), BlockPos.getY(pos), BlockPos.getZ(pos)));
                }
                data.lightChecks.clear();
            }
            relight.clear();
            light.runLightUpdates();
            rebuildFrames = 3;
            terrainReadyFrames = 0;
            terrainPending = true;
        }
        if (rebuildFrames == 0) return true;
        if (level.getLightEngine().hasLightWork()) return false;
        return --rebuildFrames == 0;
    }

    static boolean waitingForTerrain(boolean terrain) {
        if (!terrainPending) return false;
        // A renderer can report an empty queue while workers still hold sections
        // or before a newly lit section becomes eligible for a mesh rebuild.
        terrainReadyFrames = terrain ? terrainReadyFrames + 1 : 0;
        if (terrainReadyFrames >= 3) terrainPending = false;
        return terrainPending;
    }
}
