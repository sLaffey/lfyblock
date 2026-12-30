package dev.laffey.lfyblock;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.BlockUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TheEndPortalBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * World scan behind {@code /lfyblock verify}. The scan is sharded across
 * server ticks (one scheduled step per tick, bounded by
 * {@link #TICK_BUDGET_NANOS}) so even very large chunk radii never block the
 * server thread long enough to trip the watchdog.
 */
public final class WorldVerifier {
    private static final int MIN_CHUNK_RADIUS = 3;
    private static final int PODIUM_ZONE_RADIUS_SQ = 20;
    private static final int PODIUM_ZONE_MIN_Y = 61;
    private static final int PODIUM_ZONE_MAX_Y = 70;
    private static final int ARRIVAL_X = 100;
    private static final int ARRIVAL_HALF_EXTENT = 2;
    private static final int ARRIVAL_MIN_Y = 47;
    private static final int ARRIVAL_MAX_Y = 52;
    /**
     * Vanilla obsidian spikes sit at radius 42 with a pillar radius of 2..5, so
     * the farthest pillar blocks reach radius 47. Below that radius the pillars
     * (and their crystals) are legitimately clipped away by the keep filter.
     */
    private static final int END_PILLAR_REQUIRE_RADIUS = 47;
    private static final long TICK_BUDGET_NANOS = 20_000_000L;
    private static final int MAX_ENTITY_WAIT_TICKS = 600;

    private static volatile VerifyTask activeTask;
    private static volatile MinecraftServer pumpedServer;

    private WorldVerifier() {
    }

    /**
     * Runtime blocks vanilla may place in the end outside the worldgen keep
     * filter: end gateways, the exit-portal podium around (0, 63, 0) and the
     * 5x5 obsidian arrival platform around (100, 48, 0).
     */
    public static boolean isAllowedEndRuntimeBlock(BlockState state, int x, int y, int z) {
        if (state.is(Blocks.END_GATEWAY)) {
            return true;
        }
        long dx = x;
        long dz = z;
        if (dx * dx + dz * dz <= PODIUM_ZONE_RADIUS_SQ
                && y >= PODIUM_ZONE_MIN_Y && y <= PODIUM_ZONE_MAX_Y
                && (state.is(Blocks.BEDROCK) || state.is(Blocks.END_STONE) || state.is(Blocks.WALL_TORCH)
                        || state.is(Blocks.END_PORTAL) || state.is(Blocks.DRAGON_EGG))) {
            return true;
        }
        if (Math.abs(x - ARRIVAL_X) <= ARRIVAL_HALF_EXTENT
                && Math.abs(z) <= ARRIVAL_HALF_EXTENT
                && y >= ARRIVAL_MIN_Y && y <= ARRIVAL_MAX_Y
                && (state.is(Blocks.OBSIDIAN) || state.is(Blocks.AIR))) {
            return true;
        }
        return false;
    }

    /**
     * Starts a sharded world scan and returns immediately; progress and the
     * final {@code verify: PASS/FAIL} line are printed from later server ticks.
     * A second invocation while a scan is running is rejected with a
     * {@code verify: BUSY} line.
     */
    public static boolean verify(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        VerifyTask running = activeTask;
        if (running != null && running.server == server && !running.finished) {
            send(source, "verify: BUSY | 已有校验任务正在运行，忽略本次请求");
            return false;
        }
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        ServerLevel nether = server.getLevel(Level.NETHER);
        ServerLevel end = server.getLevel(Level.END);
        if (overworld == null || nether == null || end == null) {
            send(source, "verify: FAIL | 缺少维度");
            return false;
        }

        LfyBlockConfig.Data config = LfyBlockConfig.copy(LfyBlockConfig.get());
        send(source, String.format(Locale.ROOT,
                "lfyblock verify: 圆心=(%d,%d) 高度=%d platformRadius=%d netherLavaDepth=%d endKeepRadius=%d endKeepIronBars=%s",
                SkyWorldGen.PLATFORM_CENTER_X, SkyWorldGen.PLATFORM_CENTER_Z, SkyWorldGen.PLATFORM_Y,
                config.platformRadius, config.netherLavaDepth, config.endKeepRadius, config.endKeepIronBars));

        VerifyTask task = new VerifyTask(server, source, overworld, nether, end, config,
                SkyWorldGen.isSpawnPrepared());
        activeTask = task;
        ensureTickPump(server);
        return true;
    }

    /**
     * Advances the active scan from {@link MinecraftServer#addTickable}, which
     * runs once per server tick after the levels have ticked. Queueing through
     * {@code server.execute} is not enough here: {@code runAllTasks()} drains
     * the whole queue within one tick, so a no-op wait phase would spin instead
     * of waiting for the next tick.
     */
    private static void ensureTickPump(MinecraftServer server) {
        if (pumpedServer == server) {
            return;
        }
        pumpedServer = server;
        server.addTickable(() -> {
            VerifyTask task = activeTask;
            if (task != null && task.server == server && !task.finished) {
                task.stepFromTick();
            }
        });
    }

    /** Clears per-server scan state when the server stops. */
    public static void onServerStopped(MinecraftServer server) {
        VerifyTask task = activeTask;
        if (task != null && task.server == server) {
            task.releaseEndEntityTicket();
            task.finished = true;
            activeTask = null;
        }
        if (pumpedServer == server) {
            pumpedServer = null;
        }
    }

    private static void send(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    private enum Phase {
        START,
        OVERWORLD,
        NETHER,
        END,
        END_ENTITIES,
        HEIGHTMAP,
        END_ANCHOR,
        DONE
    }

    /**
     * One verify scan, advanced once per scheduled server tick until done. All
     * state is confined to the server thread.
     */
    private static final class VerifyTask {
        final MinecraftServer server;
        private final CommandSourceStack source;
        private final ServerLevel overworld;
        private final ServerLevel nether;
        private final ServerLevel end;
        private final LfyBlockConfig.Data config;
        private final boolean spawnPrepared;

        private Phase phase = Phase.START;
        private boolean finished;
        private boolean spawnPass;
        private boolean overworldPass;
        private boolean netherPass;
        private boolean endPass;
        private boolean heightmapPass;
        private boolean endAnchorPass;
        private boolean exitPortal;
        private int heightmapStep;
        private int overworldCenterHeight;
        private int overworldTreeHeight;
        private int netherHeight;
        private int endHeight;
        private int entityWaitTicks;
        private boolean yieldForTick;
        private long crystalCount;
        private boolean endTicketActive;

        // Shared scan cursor.
        private int scanMinChunkX;
        private int scanMinChunkZ;
        private int scanSide;
        private int scanIndex;
        private int scanTotal;
        private long structures;

        // Overworld counters.
        private int overworldRadius;
        private int overworldChunkRadius;
        private long expectedGrass;
        private long grassCount;
        private long missingGrass;
        private long expectedTree;
        private long treeCount;
        private long missingTree;
        private long overworldExtra;
        private String overworldExtraSample;

        // Nether counters.
        private long netherExpectedLava;
        private long netherLavaCount;
        private long netherWrongLayer;
        private long netherExtra;
        private String netherExtraSample;

        // End counters.
        private int endChunkRadius;
        private long obsidianCount;
        private long bedrockCount;
        private long ironBarsCount;
        private long endExtra;
        private String endExtraSample;

        VerifyTask(MinecraftServer server, CommandSourceStack source, ServerLevel overworld, ServerLevel nether,
                ServerLevel end, LfyBlockConfig.Data config, boolean spawnPrepared) {
            this.server = server;
            this.source = source;
            this.overworld = overworld;
            this.nether = nether;
            this.end = end;
            this.config = config;
            this.spawnPrepared = spawnPrepared;
        }

        void stepFromTick() {
            if (finished) {
                return;
            }
            try {
                long deadline = System.nanoTime() + TICK_BUDGET_NANOS;
                boolean didWork = false;
                while (phase != Phase.DONE && (!didWork || System.nanoTime() < deadline)) {
                    yieldForTick = false;
                    advance();
                    didWork = true;
                    if (yieldForTick) {
                        break;
                    }
                }
            } catch (RuntimeException | Error exception) {
                releaseEndEntityTicket();
                finished = true;
                if (activeTask == this) {
                    activeTask = null;
                }
                send(source, "verify: FAIL | 内部错误: " + exception);
                LfyBlock.LOGGER.error("lfyblock verify failed with an internal error", exception);
            }
        }

        private void advance() {
            switch (phase) {
                case START -> {
                    reportSpawn();
                    startOverworldScan();
                    phase = Phase.OVERWORLD;
                }
                case OVERWORLD -> {
                    if (scanIndex < scanTotal) {
                        scanOverworldChunk();
                    } else {
                        finishOverworld();
                        startNetherScan();
                        phase = Phase.NETHER;
                    }
                }
                case NETHER -> {
                    if (scanIndex < scanTotal) {
                        scanNetherChunk();
                    } else {
                        finishNether();
                        startEndScan();
                        phase = Phase.END;
                    }
                }
                case END -> {
                    if (scanIndex < scanTotal) {
                        scanEndChunk();
                    } else {
                        entityWaitTicks = 0;
                        phase = Phase.END_ENTITIES;
                    }
                }
                case END_ENTITIES -> advanceEndEntities();
                case HEIGHTMAP -> advanceHeightmap();
                case END_ANCHOR -> finishEndAnchor();
                case DONE -> {
                }
            }
        }

        private void reportSpawn() {
            BlockPos spawn = overworld.getRespawnData().pos();
            int respawnRadius = overworld.getGameRules().get(GameRules.RESPAWN_RADIUS);
            boolean matches = spawn.equals(SkyWorldGen.WORLD_SPAWN);
            if (spawnPrepared) {
                boolean radiusOk = respawnRadius == SkyWorldGen.NEW_WORLD_RESPAWN_RADIUS;
                boolean pass = matches && radiusOk;
                spawnPass = pass;
                send(source, String.format(Locale.ROOT,
                        "出生点: %s | 期望=(%d,%d,%d) | 实际=(%d,%d,%d) | respawn_radius=%d（期望 %d） | 新世界=true",
                        pass ? "PASS" : "FAIL", SkyWorldGen.WORLD_SPAWN.getX(), SkyWorldGen.WORLD_SPAWN.getY(),
                        SkyWorldGen.WORLD_SPAWN.getZ(), spawn.getX(), spawn.getY(), spawn.getZ(),
                        respawnRadius, SkyWorldGen.NEW_WORLD_RESPAWN_RADIUS));
                return;
            }
            // Existing worlds are never modified: report a mismatch without failing.
            spawnPass = true;
            send(source, String.format(Locale.ROOT,
                    "出生点: %s | 期望=(%d,%d,%d) | 实际=(%d,%d,%d) | respawn_radius=%d | 新世界=false（已有世界仅报告，不计失败）",
                    matches ? "PASS" : "INFO", SkyWorldGen.WORLD_SPAWN.getX(), SkyWorldGen.WORLD_SPAWN.getY(),
                    SkyWorldGen.WORLD_SPAWN.getZ(), spawn.getX(), spawn.getY(), spawn.getZ(), respawnRadius));
        }

        // ------------------------------------------------------------------
        // Overworld
        // ------------------------------------------------------------------

        private void startOverworldScan() {
            overworldRadius = config.platformRadius;
            int chunkRadius = Math.max(MIN_CHUNK_RADIUS, (overworldRadius + 15) / 16);
            overworldChunkRadius = chunkRadius;
            scanSide = chunkRadius * 2 + 1;
            scanMinChunkX = -chunkRadius;
            scanMinChunkZ = -chunkRadius;
            scanTotal = scanSide * scanSide;
            scanIndex = 0;
            structures = 0L;
            expectedGrass = 0L;
            grassCount = 0L;
            missingGrass = 0L;
            expectedTree = 0L;
            treeCount = 0L;
            missingTree = 0L;
            overworldExtra = 0L;
            overworldExtraSample = null;
        }

        private void scanOverworldChunk() {
            int cx = scanMinChunkX + (scanIndex % scanSide);
            int cz = scanMinChunkZ + (scanIndex / scanSide);
            scanIndex++;
            LevelChunk chunk = overworld.getChunk(cx, cz);
            structures += chunk.getAllStarts().size();
            int chunkMinX = cx * 16;
            int chunkMinZ = cz * 16;
            LevelChunkSection[] sections = chunk.getSections();
            boolean hasTree = overworld.isInsideBuildHeight(SkyWorldGen.PLATFORM_Y + 1);
            for (int index = 0; index < sections.length; index++) {
                LevelChunkSection section = sections[index];
                int sectionMinY = chunk.getSectionYFromSectionIndex(index) * 16;
                int sectionMaxY = sectionMinY + 15;
                boolean hasPlatformY = SkyWorldGen.PLATFORM_Y >= sectionMinY && SkyWorldGen.PLATFORM_Y <= sectionMaxY;
                boolean hasTreeY = hasTree && sectionMaxY >= SkyWorldGen.PLATFORM_Y + 1
                        && sectionMinY <= SkyWorldGen.PLATFORM_Y + SkyWorldGen.OAK_TREE_TOP_OFFSET;
                if (section.hasOnlyAir() && !hasPlatformY && !hasTreeY) {
                    continue;
                }
                for (int ly = 0; ly < 16; ly++) {
                    int worldY = sectionMinY + ly;
                    for (int lz = 0; lz < 16; lz++) {
                        int worldZ = chunkMinZ + lz;
                        for (int lx = 0; lx < 16; lx++) {
                            int worldX = chunkMinX + lx;
                            BlockState state = section.getBlockState(lx, ly, lz);
                            BlockState expectedTreeBlock = hasTree
                                    ? SkyWorldGen.getPlatformTreeBlock(worldX, worldY, worldZ, overworldRadius)
                                    : null;
                            if (expectedTreeBlock != null) {
                                expectedTree++;
                                if (state.is(expectedTreeBlock.getBlock())) {
                                    treeCount++;
                                } else {
                                    missingTree++;
                                }
                            } else if (SkyWorldGen.isPlatformBlock(worldX, worldY, worldZ, overworldRadius)) {
                                if (hasTree && SkyWorldGen.isPlatformTreeBase(worldX, worldY, worldZ, overworldRadius)) {
                                    expectedTree++;
                                    if (state.is(Blocks.DIRT)) {
                                        treeCount++;
                                    } else {
                                        missingTree++;
                                    }
                                } else {
                                    expectedGrass++;
                                    if (state.is(Blocks.GRASS_BLOCK)) {
                                        grassCount++;
                                    } else {
                                        missingGrass++;
                                    }
                                }
                            } else if (!state.isAir()) {
                                if (isToleratedPlatformSnow(state, worldX, worldY, worldZ, hasTree)) {
                                    continue;
                                }
                                overworldExtra++;
                                if (overworldExtraSample == null) {
                                    overworldExtraSample = worldX + "," + worldY + "," + worldZ + "=" + state;
                                }
                            }
                        }
                    }
                }
            }
        }

        /**
         * Vanilla snowfall can layer snow directly above open platform grass or
         * oak tree blocks without any player action; tolerate that one layer
         * and nothing else.
         */
        private boolean isToleratedPlatformSnow(BlockState state, int worldX, int worldY, int worldZ, boolean hasTree) {
            if (!state.is(Blocks.SNOW)) {
                return false;
            }
            if (worldY == SkyWorldGen.PLATFORM_Y + 1
                    && SkyWorldGen.isPlatformBlock(worldX, SkyWorldGen.PLATFORM_Y, worldZ, overworldRadius)
                    && !(hasTree && SkyWorldGen.isPlatformTreeBase(worldX, SkyWorldGen.PLATFORM_Y, worldZ, overworldRadius))) {
                return true;
            }
            return hasTree && SkyWorldGen.getPlatformTreeBlock(worldX, worldY - 1, worldZ, overworldRadius) != null;
        }

        private void finishOverworld() {
            long missing = missingGrass + missingTree;
            boolean pass = missing == 0L && overworldExtra == 0L;
            overworldPass = pass;
            int biomeY = Math.clamp(SkyWorldGen.PLATFORM_Y, overworld.getMinY(), overworld.getMaxY());
            String biome = overworld.getBiome(SkyWorldGen.PLATFORM_CENTER_X, biomeY,
                    SkyWorldGen.PLATFORM_CENTER_Z).getRegisteredName();
            send(source, String.format(Locale.ROOT,
                    "主世界: %s | 草方块=%d/%d | 树=%d/%d | 缺失=%d | 多余=%d | 树位置=(%d,%d,%d) | 生物群系=%s | 结构=%d | 区块=%d",
                    pass ? "PASS" : "FAIL", grassCount, expectedGrass, treeCount, expectedTree, missing,
                    overworldExtra, SkyWorldGen.treeX(overworldRadius), SkyWorldGen.PLATFORM_Y,
                    SkyWorldGen.PLATFORM_CENTER_Z, biome, structures,
                    (overworldChunkRadius * 2 + 1) * (overworldChunkRadius * 2 + 1)));
            if (overworldExtraSample != null) {
                send(source, "主世界: 首个多余方块位于 " + overworldExtraSample);
            }
        }

        // ------------------------------------------------------------------
        // Nether
        // ------------------------------------------------------------------

        private void startNetherScan() {
            scanSide = MIN_CHUNK_RADIUS * 2 + 1;
            scanMinChunkX = -MIN_CHUNK_RADIUS;
            scanMinChunkZ = -MIN_CHUNK_RADIUS;
            scanTotal = scanSide * scanSide;
            scanIndex = 0;
            structures = 0L;
            netherExpectedLava = 0L;
            netherLavaCount = 0L;
            netherWrongLayer = 0L;
            netherExtra = 0L;
            netherExtraSample = null;
        }

        private void scanNetherChunk() {
            int cx = scanMinChunkX + (scanIndex % scanSide);
            int cz = scanMinChunkZ + (scanIndex / scanSide);
            scanIndex++;
            int minY = nether.getMinY();
            int depth = config.netherLavaDepth;
            LevelChunk chunk = nether.getChunk(cx, cz);
            structures += chunk.getAllStarts().size();
            int chunkMinX = cx * 16;
            int chunkMinZ = cz * 16;
            LevelChunkSection[] sections = chunk.getSections();
            for (int index = 0; index < sections.length; index++) {
                LevelChunkSection section = sections[index];
                int sectionMinY = chunk.getSectionYFromSectionIndex(index) * 16;
                int sectionMaxY = sectionMinY + 15;
                boolean hasLavaLayer = SkyWorldGen.isNetherLavaLayer(sectionMinY, minY, depth)
                        || SkyWorldGen.isNetherLavaLayer(sectionMaxY, minY, depth);
                if (section.hasOnlyAir() && !hasLavaLayer) {
                    continue;
                }
                for (int ly = 0; ly < 16; ly++) {
                    int worldY = sectionMinY + ly;
                    boolean expectLava = SkyWorldGen.isNetherLavaLayer(worldY, minY, depth);
                    for (int lz = 0; lz < 16; lz++) {
                        int worldZ = chunkMinZ + lz;
                        for (int lx = 0; lx < 16; lx++) {
                            int worldX = chunkMinX + lx;
                            BlockState state = section.getBlockState(lx, ly, lz);
                            if (expectLava) {
                                netherExpectedLava++;
                                if (state.is(Blocks.LAVA) && state.getFluidState().isSource()) {
                                    netherLavaCount++;
                                } else {
                                    netherWrongLayer++;
                                }
                            } else if (!state.isAir()) {
                                netherExtra++;
                                if (netherExtraSample == null) {
                                    netherExtraSample = worldX + "," + worldY + "," + worldZ + "=" + state;
                                }
                            }
                        }
                    }
                }
            }
        }

        private void finishNether() {
            boolean pass = netherWrongLayer == 0L && netherExtra == 0L
                    && netherLavaCount == netherExpectedLava;
            netherPass = pass;
            int biomeY = Math.clamp(SkyWorldGen.PLATFORM_Y, nether.getMinY(), nether.getMaxY());
            String biome = nether.getBiome(SkyWorldGen.PLATFORM_CENTER_X, biomeY,
                    SkyWorldGen.PLATFORM_CENTER_Z).getRegisteredName();
            send(source, String.format(Locale.ROOT,
                    "下界: %s | 岩浆=%d/%d | 错误层=%d | 多余=%d | 生物群系=%s | 结构=%d",
                    pass ? "PASS" : "FAIL", netherLavaCount, netherExpectedLava, netherWrongLayer, netherExtra,
                    biome, structures));
            if (netherExtraSample != null) {
                send(source, "下界: 首个多余方块位于 " + netherExtraSample);
            }
        }

        // ------------------------------------------------------------------
        // End
        // ------------------------------------------------------------------

        private void startEndScan() {
            int keepRadius = config.endKeepRadius;
            int chunkRadius = Math.max(MIN_CHUNK_RADIUS, (keepRadius + 15) / 16);
            endChunkRadius = chunkRadius;
            // Keep the scanned end chunks loaded and entity-ticking for the
            // duration of the scan so entity data is actually present; the
            // ticket is transient (not persisted) and removed after counting.
            end.getChunkSource().addTicketWithRadius(TicketType.DRAGON, new ChunkPos(0, 0), chunkRadius);
            endTicketActive = true;
            scanSide = chunkRadius * 2 + 1;
            scanMinChunkX = -chunkRadius;
            scanMinChunkZ = -chunkRadius;
            scanTotal = scanSide * scanSide;
            scanIndex = 0;
            structures = 0L;
            obsidianCount = 0L;
            bedrockCount = 0L;
            ironBarsCount = 0L;
            endExtra = 0L;
            endExtraSample = null;
            exitPortal = false;
        }

        private void scanEndChunk() {
            int cx = scanMinChunkX + (scanIndex % scanSide);
            int cz = scanMinChunkZ + (scanIndex / scanSide);
            scanIndex++;
            int keepRadius = config.endKeepRadius;
            boolean keepIronBars = config.endKeepIronBars;
            // Mark the chunk entity-visible so on-demand loaded chunks also load
            // their entity data from disk. Visibility is left to vanilla after
            // the scan; only the temporary ticket is removed.
            end.getEntityManager().updateChunkStatus(new ChunkPos(cx, cz), Visibility.TRACKED);
            LevelChunk chunk = end.getChunk(cx, cz);
            structures += chunk.getAllStarts().size();
            for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                if (blockEntity instanceof TheEndPortalBlockEntity) {
                    exitPortal = true;
                }
            }
            int chunkMinX = cx * 16;
            int chunkMinZ = cz * 16;
            LevelChunkSection[] sections = chunk.getSections();
            for (int index = 0; index < sections.length; index++) {
                LevelChunkSection section = sections[index];
                if (section.hasOnlyAir()) {
                    continue;
                }
                int sectionMinY = chunk.getSectionYFromSectionIndex(index) * 16;
                for (int ly = 0; ly < 16; ly++) {
                    int worldY = sectionMinY + ly;
                    for (int lz = 0; lz < 16; lz++) {
                        int worldZ = chunkMinZ + lz;
                        for (int lx = 0; lx < 16; lx++) {
                            BlockState state = section.getBlockState(lx, ly, lz);
                            if (state.isAir()) {
                                continue;
                            }
                            int worldX = chunkMinX + lx;
                            if (SkyWorldGen.shouldKeepEndBlock(state, worldX, worldZ, keepRadius, keepIronBars)) {
                                if (state.is(Blocks.OBSIDIAN)) {
                                    obsidianCount++;
                                } else if (state.is(Blocks.BEDROCK)) {
                                    bedrockCount++;
                                } else if (state.is(Blocks.IRON_BARS)) {
                                    ironBarsCount++;
                                }
                            } else if (!isAllowedEndRuntimeBlock(state, worldX, worldY, worldZ)) {
                                endExtra++;
                                if (endExtraSample == null) {
                                    endExtraSample = worldX + "," + worldY + "," + worldZ + "=" + state;
                                }
                            }
                        }
                    }
                }
            }
        }

        private void advanceEndEntities() {
            boolean entitiesLoaded = allEndEntitiesLoaded();
            if (!entitiesLoaded && entityWaitTicks < MAX_ENTITY_WAIT_TICKS) {
                entityWaitTicks++;
                yieldForTick = true;
                return;
            }
            double minX = (double) (-endChunkRadius) * 16.0D;
            double minZ = (double) (-endChunkRadius) * 16.0D;
            double maxX = (double) (endChunkRadius + 1) * 16.0D;
            double maxZ = (double) (endChunkRadius + 1) * 16.0D;
            AABB scanBox = new AABB(minX, end.getMinY(), minZ,
                    maxX, end.getMaxY() + 1.0D, maxZ);
            crystalCount = end.getEntities(EntityTypes.END_CRYSTAL, scanBox, crystal -> true).size();
            // Remove only the temporary ticket and leave chunk visibility to
            // vanilla; forcing HIDDEN here could unload entities while players
            // or the dragon fight are active in the end.
            releaseEndEntityTicket();
            finishEnd(entitiesLoaded);
            heightmapStep = 0;
            phase = Phase.HEIGHTMAP;
        }

        private boolean allEndEntitiesLoaded() {
            PersistentEntitySectionManager<Entity> entityManager = end.getEntityManager();
            for (int cx = -endChunkRadius; cx <= endChunkRadius; cx++) {
                for (int cz = -endChunkRadius; cz <= endChunkRadius; cz++) {
                    if (!entityManager.areEntitiesLoaded(ChunkPos.pack(cx, cz))) {
                        return false;
                    }
                }
            }
            return true;
        }

        private void releaseEndEntityTicket() {
            if (endTicketActive) {
                endTicketActive = false;
                end.getChunkSource().removeTicketWithRadius(TicketType.DRAGON, new ChunkPos(0, 0), endChunkRadius);
            }
        }

        private void finishEnd(boolean entitiesLoaded) {
            boolean requirePillars = config.endKeepRadius >= END_PILLAR_REQUIRE_RADIUS;
            // When entity loading times out, crystalCount may be 0 simply
            // because entities did not load yet; do not turn that into a FAIL.
            boolean crystalsRequired = requirePillars && entitiesLoaded;
            boolean pass = endExtra == 0L && bedrockCount > 0L
                    && (!requirePillars || obsidianCount > 0L)
                    && (!crystalsRequired || crystalCount > 0L);
            endPass = pass;
            int biomeY = Math.clamp(SkyWorldGen.PLATFORM_Y, end.getMinY(), end.getMaxY());
            String biome = end.getBiome(SkyWorldGen.PLATFORM_CENTER_X, biomeY,
                    SkyWorldGen.PLATFORM_CENTER_Z).getRegisteredName();
            send(source, String.format(Locale.ROOT,
                    "末地: %s | 保留 黑曜石=%d 基岩=%d 铁栏杆=%d 末影水晶=%d | 实体加载=%s | 多余=%d | 生物群系=%s | 结构=%d | 区块半径=%d",
                    pass ? "PASS" : "FAIL", obsidianCount, bedrockCount, ironBarsCount, crystalCount,
                    entitiesLoaded ? "ok" : "timeout", endExtra,
                    biome, structures, endChunkRadius));
            if (endExtraSample != null) {
                send(source, "末地: 首个多余方块位于 " + endExtraSample);
            }
        }

        // ------------------------------------------------------------------
        // Heightmap and end anchor
        // ------------------------------------------------------------------

        private void advanceHeightmap() {
            if (heightmapStep == 0) {
                // Load the chunk and read its heightmap in the same step so the
                // chunk cannot be unloaded between load and read (an unloaded
                // chunk reports minY, which looks like a heightmap failure).
                overworld.getChunk(0, 0);
                overworldCenterHeight = overworld.getHeightmapPos(Heightmap.Types.WORLD_SURFACE,
                        new BlockPos(SkyWorldGen.PLATFORM_CENTER_X, 0, SkyWorldGen.PLATFORM_CENTER_Z)).getY();
                overworldTreeHeight = overworld.getHeightmapPos(Heightmap.Types.WORLD_SURFACE,
                        new BlockPos(SkyWorldGen.treeX(config.platformRadius), 0,
                                SkyWorldGen.PLATFORM_CENTER_Z)).getY();
                heightmapStep = 1;
                return;
            }
            if (heightmapStep == 1) {
                nether.getChunk(0, 0);
                netherHeight = nether.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, BlockPos.ZERO).getY();
                heightmapStep = 2;
                return;
            }
            if (heightmapStep == 2) {
                end.getChunk(0, 0);
                endHeight = end.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos.ZERO).getY();
                int expectedCenter = SkyWorldGen.expectedOverworldCenterSurfaceY(overworld.getMaxY());
                int expectedTree = SkyWorldGen.expectedOverworldTreeSurfaceY(overworld.getMaxY());
                boolean centerSnowTop = expectedCenter <= overworld.getMaxY()
                        && overworld.getBlockState(new BlockPos(SkyWorldGen.PLATFORM_CENTER_X,
                                expectedCenter, SkyWorldGen.PLATFORM_CENTER_Z)).is(Blocks.SNOW);
                boolean treeSnowTop = expectedTree <= overworld.getMaxY()
                        && overworld.getBlockState(new BlockPos(SkyWorldGen.treeX(config.platformRadius),
                                expectedTree, SkyWorldGen.PLATFORM_CENTER_Z)).is(Blocks.SNOW);
                boolean centerOk = overworldCenterHeight == expectedCenter
                        || (centerSnowTop && overworldCenterHeight == expectedCenter + 1);
                boolean treeOk = overworldTreeHeight == expectedTree
                        || (treeSnowTop && overworldTreeHeight == expectedTree + 1);
                int expectedNether = nether.getMinY() + config.netherLavaDepth;
                boolean netherOk = netherHeight == expectedNether;
                boolean endOk = endHeight >= 64;
                boolean pass = centerOk && treeOk && netherOk && endOk;
                heightmapPass = pass;
                send(source, String.format(Locale.ROOT,
                        "高度图: %s | 主世界中心=%d/%d | 主世界树=%d/%d | 下界=%d/%d | 末地=%d（至少 64）",
                        pass ? "PASS" : "FAIL", overworldCenterHeight, expectedCenter,
                        overworldTreeHeight, expectedTree, netherHeight, expectedNether, endHeight));
                phase = Phase.END_ANCHOR;
            }
        }

        private void finishEndAnchor() {
            end.getChunk(0, 0);
            BlockState anchor = end.getBlockState(new BlockPos(
                    SkyWorldGen.END_ANCHOR_X, SkyWorldGen.END_ANCHOR_Y, SkyWorldGen.END_ANCHOR_Z));
            boolean pass = anchor.is(Blocks.BEDROCK);
            endAnchorPass = pass;
            String blockName = BuiltInRegistries.BLOCK.getKey(anchor.getBlock()).toString();
            send(source, String.format(Locale.ROOT, "末地锚点: %s | 方块=%s | 出口传送门方块实体=%s",
                    pass ? "PASS" : "FAIL", blockName, exitPortal));
            boolean allPass = spawnPass && overworldPass && netherPass && endPass
                    && heightmapPass && endAnchorPass;
            send(source, "verify: " + (allPass ? "PASS" : "FAIL"));
            phase = Phase.DONE;
            finished = true;
            if (activeTask == this) {
                activeTask = null;
            }
        }
    }

    /**
     * Diagnostic behind {@code /lfyblock verify portal}. Asks the vanilla
     * {@link net.minecraft.world.level.portal.PortalForcer} to create a nether
     * portal at the nether-side position derived from the fixed platform center
     * the way vanilla derives an entity's exit position (overworld X/Z scaled by
     * the dimension teleportation scale, i.e. divided by 8 into the nether).
     *
     * <p>This command really builds portal blocks in the nether, so
     * {@code /lfyblock verify} must be run before it.</p>
     *
     * @return {@code true} when vanilla created a portal, {@code false} otherwise
     */
    public static boolean verifyPortal(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        ServerLevel nether = server.getLevel(Level.NETHER);
        if (overworld == null || nether == null) {
            send(source, "portal: FAILED | 缺少主世界或下界维度");
            return false;
        }

        double scale = DimensionType.getTeleportationScale(overworld.dimensionType(), nether.dimensionType());
        int netherY = Math.clamp(SkyWorldGen.PLATFORM_Y + 1, nether.getMinY(), nether.getMaxY());
        BlockPos origin = nether.getWorldBorder().clampToBounds(
                SkyWorldGen.PLATFORM_CENTER_X * scale, netherY, SkyWorldGen.PLATFORM_CENTER_Z * scale);

        Optional<BlockUtil.FoundRectangle> created = nether.getPortalForcer().createPortal(origin, Direction.Axis.X);
        if (created.isEmpty()) {
            send(source, String.format(Locale.ROOT,
                    "portal: FAILED | 维度=下界 | 原点=(%d,%d,%d) | 轴向=X | createPortal 返回空",
                    origin.getX(), origin.getY(), origin.getZ()));
            return false;
        }

        BlockUtil.FoundRectangle rectangle = created.get();
        BlockPos min = rectangle.minCorner;
        Map<String, Integer> baseBlocks = new TreeMap<>();
        for (int dx = -1; dx <= rectangle.axis1Size; dx++) {
            BlockPos supportPos = min.offset(dx, -1, 0);
            String blockId = String.valueOf(BuiltInRegistries.BLOCK.getKey(
                    nether.getBlockState(supportPos).getBlock()));
            baseBlocks.merge(blockId, 1, Integer::sum);
        }
        StringBuilder baseSummary = new StringBuilder();
        for (Map.Entry<String, Integer> entry : baseBlocks.entrySet()) {
            if (!baseSummary.isEmpty()) {
                baseSummary.append(',');
            }
            baseSummary.append(entry.getKey()).append(':').append(entry.getValue());
        }
        int portalBlocks = 0;
        for (int dx = 0; dx < rectangle.axis1Size; dx++) {
            for (int dy = 0; dy < rectangle.axis2Size; dy++) {
                if (nether.getBlockState(min.offset(dx, dy, 0)).is(Blocks.NETHER_PORTAL)) {
                    portalBlocks++;
                }
            }
        }
        send(source, String.format(Locale.ROOT,
                "portal: CREATED | 维度=下界 | 原点=(%d,%d,%d) | 轴向=X | 位置=(%d,%d,%d) | 尺寸=%dx%d"
                        + " | 底座=%s | 传送门方块=%d",
                origin.getX(), origin.getY(), origin.getZ(),
                min.getX(), min.getY(), min.getZ(), rectangle.axis1Size, rectangle.axis2Size,
                baseSummary, portalBlocks));
        return true;
    }
}
