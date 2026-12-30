package dev.laffey.lfyblock;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.ServerLevelData;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Pure-ish block stripping functions and the mixin entry points that strip
 * overworld / nether / end chunks after biome decoration. The overworld
 * platform center and height are fixed constants.
 */
public final class SkyWorldGen {
    private static final String END_CRYSTAL_ID = "minecraft:end_crystal";
    public static final int PLATFORM_CENTER_X = 0;
    public static final int PLATFORM_CENTER_Z = 0;
    public static final int PLATFORM_Y = 64;
    public static final BlockPos WORLD_SPAWN = new BlockPos(PLATFORM_CENTER_X, PLATFORM_Y, PLATFORM_CENTER_Z);
    public static final int NEW_WORLD_RESPAWN_RADIUS = 0;
    /** Vanilla end podium origin Y (DimensionDefaults.END_ISLAND_BASE_Y). */
    public static final int END_ANCHOR_X = 0;
    public static final int END_ANCHOR_Y = 63;
    public static final int END_ANCHOR_Z = 0;
    public static final int OAK_TREE_TRUNK_HEIGHT = 5;
    public static final int OAK_TREE_CANOPY_RADIUS = 2;
    public static final int OAK_TREE_TOP_OFFSET = 6;
    public static final int OAK_TREE_MIN_OFFSET = 1;
    public static final int OAK_TREE_MAX_OFFSET = 3;

    private static volatile boolean spawnPrepared;

    private SkyWorldGen() {
    }

    /** Registers new-world spawn preparation and session cleanup. */
    public static void init() {
        ServerLevelEvents.LOAD.register(SkyWorldGen::onLevelLoad);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> spawnPrepared = false);
    }

    private static void onLevelLoad(MinecraftServer server, ServerLevel level) {
        // GameTest worlds keep vanilla generation and world data; do not touch them.
        if (server instanceof GameTestServer) {
            spawnPrepared = false;
            return;
        }
        if (level.isClientSide() || level.dimension() != Level.OVERWORLD) {
            return;
        }

        ServerLevelData levelData = server.getWorldData().overworldData();
        if (levelData.isInitialized()) {
            // Existing world: never move its spawn, change respawn_radius or alter old chunks.
            spawnPrepared = false;
            return;
        }

        // Lock the spawn to the solid center grass block and mark the level
        // initialized so createLevels() skips setInitialSpawn() (and its bonus
        // chest search). respawn_radius=0 makes vanilla place the player on
        // (0, 65, 0), directly above the center grass block.
        levelData.setSpawn(LevelData.RespawnData.of(Level.OVERWORLD, WORLD_SPAWN, 0.0F, 0.0F));
        levelData.setInitialized(true);
        server.getGameRules().set(GameRules.RESPAWN_RADIUS, NEW_WORLD_RESPAWN_RADIUS, server);
        spawnPrepared = true;
        LfyBlock.LOGGER.info("Locked new world spawn to {} (bonus chest skipped) and set respawn_radius={}",
                WORLD_SPAWN, NEW_WORLD_RESPAWN_RADIUS);
    }

    /** Returns whether the current server session initialized a new world's spawn. */
    public static boolean isSpawnPrepared() {
        return spawnPrepared;
    }

    // ------------------------------------------------------------------
    // Pure predicates (unit-testable without a world)
    // ------------------------------------------------------------------

    /** Returns whether the horizontal offset lies within a circle of the given radius. */
    public static boolean isInsideCircle(int dx, int dz, int radius) {
        return isInsideCircle((long) dx, (long) dz, radius);
    }

    public static boolean isInsideCircle(long dx, long dz, int radius) {
        long r = radius;
        return dx * dx + dz * dz <= r * r;
    }

    /** Returns the fixed X offset of the oak trunk from the platform center. */
    public static int treeOffset(int platformRadius) {
        return Math.min(OAK_TREE_MAX_OFFSET, Math.max(OAK_TREE_MIN_OFFSET, platformRadius));
    }

    /** Returns the world X coordinate of the oak trunk. */
    public static int treeX(int platformRadius) {
        return PLATFORM_CENTER_X + treeOffset(platformRadius);
    }

    /** Returns whether a block position belongs to the overworld platform. */
    public static boolean isPlatformBlock(int worldX, int worldY, int worldZ, int radius) {
        if (worldY != PLATFORM_Y) {
            return false;
        }
        long dx = (long) worldX - PLATFORM_CENTER_X;
        long dz = (long) worldZ - PLATFORM_CENTER_Z;
        return isInsideCircle(dx, dz, radius);
    }

    /** Returns whether a position is the dirt block directly beneath the offset oak trunk. */
    public static boolean isPlatformTreeBase(int worldX, int worldY, int worldZ, int platformRadius) {
        return worldY == PLATFORM_Y
                && worldX == treeX(platformRadius)
                && worldZ == PLATFORM_CENTER_Z;
    }

    /**
     * Returns the deterministic oak tree block state at the given world position,
     * or {@code null} when the position is not part of the platform oak tree.
     *
     * <p>The trunk sits at {@code (treeOffset, 64, 0)} and has a 5-block oak log
     * trunk ({@code dy = 1..5}) with a 4-layer 57-block oak leaf canopy
     * ({@code dy = 3..6}) using {@code PERSISTENT=false} and exact
     * {@link LeavesBlock#DISTANCE} values. Any leaf that would land directly
     * above {@code (0, 64, 0)} is omitted so the fixed spawn column stays clear
     * even for very small platform radii.</p>
     */
    public static BlockState getPlatformTreeBlock(int worldX, int worldY, int worldZ, int platformRadius) {
        long dy = (long) worldY - PLATFORM_Y;
        long ax = Math.abs((long) worldX - treeX(platformRadius));
        long az = Math.abs((long) worldZ - PLATFORM_CENTER_Z);
        if (dy < 1 || dy > OAK_TREE_TOP_OFFSET || ax > OAK_TREE_CANOPY_RADIUS || az > OAK_TREE_CANOPY_RADIUS) {
            return null;
        }
        if (ax == 0 && az == 0 && dy <= OAK_TREE_TRUNK_HEIGHT) {
            return Blocks.OAK_LOG.defaultBlockState();
        }
        if (worldX == PLATFORM_CENTER_X && worldZ == PLATFORM_CENTER_Z) {
            return null;
        }
        int distance = 0;
        if (dy == 3) {
            distance = (int) (ax + az);
        } else if (dy == 4) {
            if (!(ax == 2 && az == 2)) {
                distance = (int) (ax + az);
            }
        } else if (dy == 5) {
            if (ax <= 1 && az <= 1) {
                distance = (int) (ax + az);
            }
        } else if (dy == 6) {
            if (ax + az <= 1) {
                distance = (int) (1 + ax + az);
            }
        }
        if (distance <= 0) {
            return null;
        }
        return Blocks.OAK_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.DISTANCE, distance)
                .setValue(LeavesBlock.PERSISTENT, false);
    }

    /** Returns the expected {@code WORLD_SURFACE} height above the empty platform center. */
    public static int expectedOverworldCenterSurfaceY(int maxY) {
        return Math.min(PLATFORM_Y, maxY) + 1;
    }

    /** Returns the expected {@code WORLD_SURFACE} height above the offset oak tree trunk. */
    public static int expectedOverworldTreeSurfaceY(int maxY) {
        return Math.min(PLATFORM_Y + OAK_TREE_TOP_OFFSET, maxY) + 1;
    }

    /** Returns whether the Y level belongs to the nether lava source layer. */
    public static boolean isNetherLavaLayer(int y, int minY, int lavaDepth) {
        return lavaDepth > 0 && y >= minY && (long) y < (long) minY + lavaDepth;
    }

    /** Returns whether this block type is one of the block types the end strip may keep. */
    public static boolean isEndKeptBlockType(BlockState state, boolean keepIronBars) {
        return state.is(Blocks.OBSIDIAN)
                || state.is(Blocks.BEDROCK)
                || (keepIronBars && state.is(Blocks.IRON_BARS));
    }

    /** Returns whether an end block is kept by the end keep filter. */
    public static boolean shouldKeepEndBlock(BlockState state, int x, int z, int keepRadius, boolean keepIronBars) {
        if (!isEndKeptBlockType(state, keepIronBars)) {
            return false;
        }
        return isInsideCircle((long) x, (long) z, keepRadius);
    }

    /**
     * Returns whether a block position is the end exit-portal anchor. The anchor
     * is a single bedrock block at (0, 63, 0) so that EnderDragonFight computes
     * the vanilla podium origin y=63 instead of searching down to the void.
     */
    public static boolean isEndAnchorBlock(int x, int y, int z) {
        return x == END_ANCHOR_X && y == END_ANCHOR_Y && z == END_ANCHOR_Z;
    }

    /** Returns whether a worldgen entity is kept by the end keep filter. */
    public static boolean shouldKeepEndEntity(String entityId, double x, double z, int keepRadius) {
        if (!END_CRYSTAL_ID.equals(entityId)) {
            return false;
        }
        double r = keepRadius;
        return x * x + z * z <= r * r;
    }

    // ------------------------------------------------------------------
    // Chunk stripping
    // ------------------------------------------------------------------

    public static void stripOverworld(ChunkAccess chunk, int radius) {
        ChunkPos chunkPos = chunk.getPos();
        int minX = chunkPos.getMinBlockX();
        int minZ = chunkPos.getMinBlockZ();
        LevelChunkSection[] sections = chunk.getSections();
        BlockState air = Blocks.AIR.defaultBlockState();

        for (int index = 0; index < sections.length; index++) {
            fillSection(chunk, sections[index], air);
        }

        boolean hasTree = chunk.isInsideBuildHeight(PLATFORM_Y + 1);

        if (chunk.isInsideBuildHeight(PLATFORM_Y)) {
            int sectionIndex = chunk.getSectionIndex(PLATFORM_Y);
            LevelChunkSection section = chunk.getSection(sectionIndex);
            int localY = PLATFORM_Y & 15;
            BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
            BlockState dirt = Blocks.DIRT.defaultBlockState();

            long nearestDx = (long) PLATFORM_CENTER_X < minX ? minX - (long) PLATFORM_CENTER_X
                    : Math.max(0L, (long) PLATFORM_CENTER_X - (minX + 15));
            long nearestDz = (long) PLATFORM_CENTER_Z < minZ ? minZ - (long) PLATFORM_CENTER_Z
                    : Math.max(0L, (long) PLATFORM_CENTER_Z - (minZ + 15));
            if (isInsideCircle(nearestDx, nearestDz, radius)) {
                for (int lx = 0; lx < 16; lx++) {
                    int worldX = minX + lx;
                    for (int lz = 0; lz < 16; lz++) {
                        int worldZ = minZ + lz;
                        if (isPlatformBlock(worldX, PLATFORM_Y, worldZ, radius)) {
                            BlockState surface = hasTree && isPlatformTreeBase(worldX, PLATFORM_Y, worldZ, radius)
                                    ? dirt : grass;
                            section.setBlockState(lx, localY, lz, surface, false);
                        }
                    }
                }
            }
        }

        int treeX = treeX(radius);
        int treeMinX = treeX - OAK_TREE_CANOPY_RADIUS;
        int treeMaxX = treeX + OAK_TREE_CANOPY_RADIUS;
        int treeMinZ = PLATFORM_CENTER_Z - OAK_TREE_CANOPY_RADIUS;
        int treeMaxZ = PLATFORM_CENTER_Z + OAK_TREE_CANOPY_RADIUS;
        if (hasTree
                && treeMinX <= minX + 15 && treeMaxX >= minX
                && treeMinZ <= minZ + 15 && treeMaxZ >= minZ) {
            int fromX = Math.max(minX, treeMinX);
            int toX = Math.min(minX + 15, treeMaxX);
            int fromZ = Math.max(minZ, treeMinZ);
            int toZ = Math.min(minZ + 15, treeMaxZ);
            for (int dy = 1; dy <= OAK_TREE_TOP_OFFSET; dy++) {
                int worldY = PLATFORM_Y + dy;
                if (!chunk.isInsideBuildHeight(worldY)) {
                    continue;
                }
                LevelChunkSection treeSection = chunk.getSection(chunk.getSectionIndex(worldY));
                int localY = worldY & 15;
                for (int worldX = fromX; worldX <= toX; worldX++) {
                    for (int worldZ = fromZ; worldZ <= toZ; worldZ++) {
                        BlockState treeBlock = getPlatformTreeBlock(worldX, worldY, worldZ, radius);
                        if (treeBlock != null) {
                            treeSection.setBlockState(worldX - minX, localY, worldZ - minZ, treeBlock, false);
                        }
                    }
                }
            }
        }

        clearBlockEntities(chunk);
        clearEntities(chunk, null, 0);
        recomputeHeightmaps(chunk);
    }

    public static void stripNether(ChunkAccess chunk, int minY, int lavaDepth) {
        LevelChunkSection[] sections = chunk.getSections();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState lava = Blocks.LAVA.defaultBlockState();
        long lavaEndExclusive = (long) minY + Math.max(0, lavaDepth);

        for (int index = 0; index < sections.length; index++) {
            LevelChunkSection section = sections[index];
            int sectionMinY = chunk.getSectionYFromSectionIndex(index) * 16;
            int sectionMaxY = sectionMinY + 15;
            boolean allLava = lavaDepth > 0 && minY <= sectionMinY && sectionMaxY < lavaEndExclusive;
            boolean noLava = lavaEndExclusive <= sectionMinY || minY > sectionMaxY;
            if (allLava) {
                fillSection(chunk, section, lava);
            } else if (noLava) {
                fillSection(chunk, section, air);
            } else {
                fillSection(chunk, section, air);
                int fromY = Math.max(sectionMinY, minY);
                int toY = (int) Math.min(sectionMaxY, lavaEndExclusive - 1);
                for (int ly = fromY - sectionMinY; ly <= toY - sectionMinY; ly++) {
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            section.setBlockState(lx, ly, lz, lava, false);
                        }
                    }
                }
                section.recalcBlockCounts();
            }
        }

        clearBlockEntities(chunk);
        clearEntities(chunk, null, 0);
        recomputeHeightmaps(chunk);
    }

    public static void stripEnd(ChunkAccess chunk, int keepRadius, boolean keepIronBars) {
        ChunkPos chunkPos = chunk.getPos();
        int minX = chunkPos.getMinBlockX();
        int minZ = chunkPos.getMinBlockZ();
        LevelChunkSection[] sections = chunk.getSections();
        BlockState air = Blocks.AIR.defaultBlockState();

        long chunkNearestX = originDistance(minX, minX + 15);
        long chunkNearestZ = originDistance(minZ, minZ + 15);
        boolean intersectsKeepCircle = isInsideCircle(chunkNearestX, chunkNearestZ, keepRadius);

        if (!intersectsKeepCircle) {
            for (LevelChunkSection section : sections) {
                fillSection(chunk, section, air);
            }
        } else {
            Predicate<BlockState> keptType = state -> isEndKeptBlockType(state, keepIronBars);
            for (int index = 0; index < sections.length; index++) {
                LevelChunkSection section = sections[index];
                if (section.hasOnlyAir()) {
                    continue;
                }
                if (!section.maybeHas(keptType)) {
                    fillSection(chunk, section, air);
                    continue;
                }
                int sectionMinY = chunk.getSectionYFromSectionIndex(index) * 16;
                for (int ly = 0; ly < 16; ly++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int worldZ = minZ + lz;
                        for (int lx = 0; lx < 16; lx++) {
                            BlockState state = section.getBlockState(lx, ly, lz);
                            if (state.isAir()) {
                                continue;
                            }
                            int worldX = minX + lx;
                            if (!shouldKeepEndBlock(state, worldX, worldZ, keepRadius, keepIronBars)) {
                                section.setBlockState(lx, ly, lz, air, false);
                            }
                        }
                    }
                }
                section.recalcBlockCounts();
            }
        }

        clearBlockEntities(chunk);
        clearEntities(chunk, END_CRYSTAL_ID, keepRadius);

        // Place the exit-portal anchor after the strip so the runtime podium
        // computes origin (0, 63, 0) exactly like vanilla.
        int anchorLocalX = END_ANCHOR_X - minX;
        int anchorLocalZ = END_ANCHOR_Z - minZ;
        if (anchorLocalX >= 0 && anchorLocalX < 16 && anchorLocalZ >= 0 && anchorLocalZ < 16
                && chunk.isInsideBuildHeight(END_ANCHOR_Y)) {
            LevelChunkSection anchorSection = chunk.getSection(chunk.getSectionIndex(END_ANCHOR_Y));
            anchorSection.setBlockState(anchorLocalX, END_ANCHOR_Y & 15, anchorLocalZ,
                    Blocks.BEDROCK.defaultBlockState(), false);
            anchorSection.recalcBlockCounts();
        }

        recomputeHeightmaps(chunk);
    }

    private static long originDistance(int min, int max) {
        if (0 < min) {
            return min;
        }
        if (0 > max) {
            return -(long) max;
        }
        return 0L;
    }

    private static void fillSection(ChunkAccess chunk, LevelChunkSection section, BlockState state) {
        if (state.isAir() && section.hasOnlyAir()) {
            return;
        }
        section.getStates().fillUnchecked(0, 0, 0, 15, 15, 15, state);
        section.recalcBlockCounts();
    }

    private static void clearBlockEntities(ChunkAccess chunk) {
        for (BlockPos pos : chunk.getBlockEntitiesPos()) {
            chunk.removeBlockEntity(pos);
        }
    }

    private static void clearEntities(ChunkAccess chunk, String keptEntityId, int keepRadius) {
        if (!(chunk instanceof ProtoChunk protoChunk)) {
            return;
        }
        List<CompoundTag> entities = protoChunk.getEntities();
        if (keptEntityId == null) {
            entities.clear();
            return;
        }
        entities.removeIf(tag -> !isKeptEntity(tag, keptEntityId, keepRadius));
    }

    private static boolean isKeptEntity(CompoundTag tag, String keptEntityId, int keepRadius) {
        if (tag == null) {
            return false;
        }
        String id = tag.getStringOr("id", "");
        if (!keptEntityId.equals(id)) {
            return false;
        }
        double x = 0.0D;
        double z = 0.0D;
        Optional<ListTag> pos = tag.getList("Pos");
        if (pos.isPresent()) {
            x = pos.get().getDoubleOr(0, 0.0D);
            z = pos.get().getDoubleOr(2, 0.0D);
        }
        return shouldKeepEndEntity(id, x, z, keepRadius);
    }

    private static void recomputeHeightmaps(ChunkAccess chunk) {
        List<Map.Entry<Heightmap.Types, Heightmap>> entries = new ArrayList<>(chunk.getHeightmaps());
        if (entries.isEmpty()) {
            return;
        }
        EnumSet<Heightmap.Types> types = EnumSet.noneOf(Heightmap.Types.class);
        for (Map.Entry<Heightmap.Types, Heightmap> entry : entries) {
            Heightmap heightmap = entry.getValue();
            long[] data = heightmap.getRawData();
            heightmap.setRawData(chunk, entry.getKey(), new long[data.length]);
            types.add(entry.getKey());
        }
        Heightmap.primeHeightmaps(chunk, types);
    }

    // ------------------------------------------------------------------
    // Mixin entry points
    // ------------------------------------------------------------------

    public static boolean isStrippedDimension(ResourceKey<Level> dimension) {
        return dimension == Level.OVERWORLD || dimension == Level.NETHER || dimension == Level.END;
    }

    /** Called from ChunkGenerator#applyBiomeDecoration TAIL. */
    public static void onApplyBiomeDecorationTail(WorldGenLevel level, ChunkAccess chunk) {
        if (level.isClientSide()) {
            return;
        }
        ServerLevel serverLevel = level.getLevel();
        if (serverLevel.getServer() instanceof GameTestServer) {
            return;
        }
        ResourceKey<Level> dimension = serverLevel.dimension();
        if (!isStrippedDimension(dimension)) {
            return;
        }
        LfyBlockConfig.Data config = LfyBlockConfig.get();
        if (dimension == Level.OVERWORLD) {
            stripOverworld(chunk, config.platformRadius);
        } else if (dimension == Level.NETHER) {
            stripNether(chunk, chunk.getMinY(), config.netherLavaDepth);
        } else {
            stripEnd(chunk, config.endKeepRadius, config.endKeepIronBars);
        }
    }

    /**
     * Cross-chunk feature spill guard. Chunk generation may write into the 8
     * neighbouring chunks (FEATURES blockStateWriteRadius is 1); for stripped
     * dimensions only kept end blocks are allowed to spill across borders so a
     * late neighbour write cannot leave residual blocks after a chunk was
     * stripped.
     */
    public static boolean shouldCancelWorldGenWrite(ServerLevel serverLevel, ChunkPos regionCenter,
            BlockPos pos, BlockState state) {
        if (serverLevel.isClientSide() || serverLevel.getServer() instanceof GameTestServer) {
            return false;
        }
        ResourceKey<Level> dimension = serverLevel.dimension();
        if (!isStrippedDimension(dimension)) {
            return false;
        }
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        if (chunkX == regionCenter.x() && chunkZ == regionCenter.z()) {
            return false;
        }
        if (dimension == Level.END) {
            LfyBlockConfig.Data config = LfyBlockConfig.get();
            return !shouldKeepEndBlock(state, pos.getX(), pos.getZ(), config.endKeepRadius, config.endKeepIronBars);
        }
        return true;
    }

    /**
     * Pure worldgen entity guard. Entities added to the centre chunk pass
     * through (clearEntities already filtered decoration-time entities); only
     * cross-chunk additions are cancelled so vanilla chunk-generation creature
     * spawning (SPAWN status, after FEATURES) can populate the stripped world.
     * The end keeps cross-chunk end crystals only inside endKeepRadius.
     */
    public static boolean shouldCancelWorldGenEntity(ResourceKey<Level> dimension, ChunkPos regionCenter,
            int entityChunkX, int entityChunkZ, String entityId, double x, double z,
            LfyBlockConfig.Data config) {
        if (!isStrippedDimension(dimension)) {
            return false;
        }
        if (entityChunkX == regionCenter.x() && entityChunkZ == regionCenter.z()) {
            return false;
        }
        if (dimension != Level.END) {
            return true;
        }
        if (!END_CRYSTAL_ID.equals(entityId)) {
            return true;
        }
        return !shouldKeepEndEntity(entityId, x, z, config.endKeepRadius);
    }

    /** Worldgen entity guard: only cross-chunk additions are cancelled. */
    public static boolean shouldCancelWorldGenEntity(ServerLevel serverLevel, ChunkPos regionCenter, Entity entity) {
        if (serverLevel.isClientSide() || serverLevel.getServer() instanceof GameTestServer) {
            return false;
        }
        ResourceKey<Level> dimension = serverLevel.dimension();
        if (!isStrippedDimension(dimension)) {
            return false;
        }
        int entityChunkX = SectionPos.blockToSectionCoord(entity.getBlockX());
        int entityChunkZ = SectionPos.blockToSectionCoord(entity.getBlockZ());
        String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        return shouldCancelWorldGenEntity(dimension, regionCenter, entityChunkX, entityChunkZ,
                entityId, entity.getX(), entity.getZ(), LfyBlockConfig.get());
    }
}
