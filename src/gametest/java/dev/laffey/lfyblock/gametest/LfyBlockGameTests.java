package dev.laffey.lfyblock.gametest;

import dev.laffey.lfyblock.LfyBlockConfig;
import dev.laffey.lfyblock.SkyMasonTrade;
import dev.laffey.lfyblock.SkyWorldGen;
import dev.laffey.lfyblock.WorldVerifier;
import dev.laffey.lfyblock.mixin.AbstractVillagerAccessor;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Method;

/**
 * Headless tests: config defaults/sanitize/snapshot, pure generation
 * predicates, the GameTest world not being stripped, fixed spawn/tree offsets,
 * and mason trade behaviour (including the real mixin paths).
 */
public class LfyBlockGameTests {
    @GameTest(maxTicks = 20)
    public void config_defaults(GameTestHelper helper) {
        LfyBlockConfig.Data config = new LfyBlockConfig.Data();
        helper.assertTrue(config.platformRadius == 10, "platformRadius 默认值应为 10");
        helper.assertTrue(config.netherLavaDepth == 5, "netherLavaDepth 默认值应为 5");
        helper.assertTrue(config.endKeepRadius == 48, "endKeepRadius 默认值应为 48");
        helper.assertFalse(config.endKeepIronBars, "endKeepIronBars 默认值应为 false");
        helper.assertTrue(config.masonTradeEnabled, "masonTradeEnabled 默认值应为 true");
        helper.assertTrue(config.masonFrameCost == 6, "masonFrameCost 默认值应为 6");
        helper.assertTrue(config.masonFrameCount == 12, "masonFrameCount 默认值应为 12");
        helper.assertTrue(config.masonMaxTrades == 12, "masonMaxTrades 默认值应为 12");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void config_sanitize_falls_back_for_invalid_values(GameTestHelper helper) {
        LfyBlockConfig.Data config = new LfyBlockConfig.Data();
        config.platformRadius = 0;
        config.netherLavaDepth = 257;
        config.endKeepRadius = 1025;
        config.masonFrameCost = 0;
        config.masonFrameCount = 65;
        config.masonMaxTrades = 100;
        LfyBlockConfig.sanitize(config);
        helper.assertTrue(config.platformRadius == 10, "platformRadius 越界应回退默认值 10");
        helper.assertTrue(config.netherLavaDepth == 5, "netherLavaDepth 越界应回退默认值 5");
        helper.assertTrue(config.endKeepRadius == 48, "endKeepRadius 越界应回退默认值 48");
        helper.assertTrue(config.masonFrameCost == 1, "masonFrameCost 越界应夹到 1");
        helper.assertTrue(config.masonFrameCount == 64, "masonFrameCount 越界应夹到 64");
        helper.assertTrue(config.masonMaxTrades == 64, "masonMaxTrades 越界应夹到 64");

        LfyBlockConfig.Data second = new LfyBlockConfig.Data();
        second.platformRadius = 300;
        second.netherLavaDepth = 0;
        second.endKeepRadius = -1;
        LfyBlockConfig.sanitize(second);
        helper.assertTrue(second.platformRadius == 10, "platformRadius 超上界应回退默认值 10");
        helper.assertTrue(second.netherLavaDepth == 5, "netherLavaDepth 为 0 应回退默认值 5");
        helper.assertTrue(second.endKeepRadius == 48, "endKeepRadius 为负数应回退默认值 48");

        LfyBlockConfig.Data valid = new LfyBlockConfig.Data();
        valid.platformRadius = 256;
        valid.netherLavaDepth = LfyBlockConfig.MAX_NETHER_LAVA_DEPTH;
        valid.endKeepRadius = 1024;
        valid.masonFrameCost = 1;
        valid.masonFrameCount = 64;
        valid.masonMaxTrades = 1;
        LfyBlockConfig.sanitize(valid);
        helper.assertTrue(valid.platformRadius == 256, "platformRadius 边界 256 应保留");
        helper.assertTrue(valid.netherLavaDepth == LfyBlockConfig.MAX_NETHER_LAVA_DEPTH,
                "netherLavaDepth 下界高度应保留");
        helper.assertTrue(valid.endKeepRadius == 1024, "endKeepRadius 边界 1024 应保留");
        helper.assertTrue(valid.masonFrameCost == 1 && valid.masonFrameCount == 64 && valid.masonMaxTrades == 1,
                "石匠配置边界 1/64 应保留");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void config_update_publishes_new_snapshot(GameTestHelper helper) {
        LfyBlockConfig.Data previous = LfyBlockConfig.get();
        try {
            LfyBlockConfig.update(config -> config.platformRadius = 20);
            LfyBlockConfig.Data current = LfyBlockConfig.get();
            helper.assertTrue(current != previous, "update 应发布新的配置快照对象");
            helper.assertTrue(current.platformRadius == 20, "update 应应用 platformRadius 修改");
            helper.assertTrue(previous.platformRadius != 20, "update 不应修改旧快照");
            helper.assertTrue(current.netherLavaDepth == previous.netherLavaDepth, "update 不应改动 netherLavaDepth");
            helper.assertTrue(current.endKeepRadius == previous.endKeepRadius, "update 不应改动 endKeepRadius");
            helper.assertTrue(current.endKeepIronBars == previous.endKeepIronBars, "update 不应改动 endKeepIronBars");
            helper.assertTrue(current.masonTradeEnabled == previous.masonTradeEnabled, "update 不应改动 masonTradeEnabled");
            helper.assertTrue(current.masonFrameCost == previous.masonFrameCost, "update 不应改动 masonFrameCost");
            helper.assertTrue(current.masonFrameCount == previous.masonFrameCount, "update 不应改动 masonFrameCount");
            helper.assertTrue(current.masonMaxTrades == previous.masonMaxTrades, "update 不应改动 masonMaxTrades");
        } finally {
            LfyBlockConfig.update(config -> config.platformRadius = previous.platformRadius);
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void platform_circle_math(GameTestHelper helper) {
        int radius = 10;
        int height = SkyWorldGen.PLATFORM_Y;
        helper.assertValueEqual(height, 64, "平台高度应固定为 64");
        helper.assertValueEqual(SkyWorldGen.PLATFORM_CENTER_X, 0, "平台圆心 X 应固定为 0");
        helper.assertValueEqual(SkyWorldGen.PLATFORM_CENTER_Z, 0, "平台圆心 Z 应固定为 0");
        helper.assertTrue(SkyWorldGen.isPlatformBlock(0, height, 0, radius), "(0,0) 应在平台内");
        helper.assertTrue(SkyWorldGen.isPlatformBlock(radius, height, 0, radius), "(R,0) 应在平台内");
        helper.assertTrue(SkyWorldGen.isPlatformBlock(7, height, 7, radius), "(7,7) 应在平台内");
        helper.assertFalse(SkyWorldGen.isPlatformBlock(radius + 1, height, 0, radius),
                "(R+1,0) 应在平台外");
        helper.assertFalse(SkyWorldGen.isPlatformBlock(8, height, 7, radius), "(8,7) 应在平台外");
        helper.assertFalse(SkyWorldGen.isPlatformBlock(0, height - 1, 0, radius), "平台下方不应在平台内");
        helper.assertFalse(SkyWorldGen.isPlatformBlock(0, height + 1, 0, radius), "平台上方不应在平台内");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void platform_oak_tree_geometry(GameTestHelper helper) {
        int height = SkyWorldGen.PLATFORM_Y;
        int radius = 10;
        int treeX = SkyWorldGen.treeX(radius);

        helper.assertValueEqual(SkyWorldGen.treeOffset(10), 3, "半径 10 时树干应偏移 3 格");
        helper.assertValueEqual(SkyWorldGen.treeOffset(3), 3, "半径 3 时树干应偏移 3 格");
        helper.assertValueEqual(SkyWorldGen.treeOffset(2), 2, "半径 2 时树干应偏移 2 格");
        helper.assertValueEqual(SkyWorldGen.treeOffset(1), 1, "半径 1 时树干应偏移 1 格");
        helper.assertValueEqual(SkyWorldGen.treeOffset(256), 3, "大半径时树干偏移应封顶 3 格");
        helper.assertValueEqual(treeX, 3, "默认半径 10 时树干应在 (3, 64, 0)");

        helper.assertTrue(SkyWorldGen.isPlatformTreeBase(treeX, height, 0, radius),
                "树干下方泥土应位于 (treeOffset, 64, 0)");
        helper.assertFalse(SkyWorldGen.isPlatformTreeBase(0, height, 0, radius),
                "平台圆心不应再是树干基底");
        helper.assertFalse(SkyWorldGen.isPlatformTreeBase(treeX + 1, height, 0, radius),
                "偏离树干的平台方块不应是树干基底");
        helper.assertFalse(SkyWorldGen.isPlatformTreeBase(treeX, height + 1, 0, radius),
                "非平台高度不应是树干基底");

        int logs = 0;
        int leaves = 0;
        for (int dy = 0; dy <= SkyWorldGen.OAK_TREE_TOP_OFFSET + 1; dy++) {
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockState state = SkyWorldGen.getPlatformTreeBlock(
                            treeX + dx, height + dy, dz, radius);
                    if (state == null) {
                        continue;
                    }
                    if (state.is(Blocks.OAK_LOG)) {
                        logs++;
                        helper.assertTrue(dx == 0 && dz == 0 && dy >= 1 && dy <= 5,
                                "橡木原木应仅位于树干 (treeOffset, 64, 0) 的 dy=1..5");
                    } else if (state.is(Blocks.OAK_LEAVES)) {
                        leaves++;
                        helper.assertFalse(Boolean.TRUE.equals(state.getValue(LeavesBlock.PERSISTENT)),
                                "橡树树叶应允许自然腐烂（PERSISTENT=false）");
                        int distance = state.getValue(LeavesBlock.DISTANCE);
                        helper.assertTrue(distance >= 1 && distance <= 4,
                                "橡树树叶距离应在 1..4 之间，实际 " + distance);
                    } else {
                        helper.fail("意外的橡树方块: " + state);
                    }
                }
            }
        }
        helper.assertValueEqual(logs, 5, "橡木原木数量应为 5");
        helper.assertValueEqual(leaves, 57, "橡树树叶数量应为 57");
        helper.assertTrue(SkyWorldGen.getPlatformTreeBlock(treeX + 2, height + 4, 2, radius) == null,
                "dy=4 树冠四角应为空");
        BlockState topLeaf = SkyWorldGen.getPlatformTreeBlock(treeX, height + 6, 0, radius);
        helper.assertTrue(topLeaf != null && topLeaf.is(Blocks.OAK_LEAVES)
                && topLeaf.getValue(LeavesBlock.DISTANCE) == 1, "树顶中心应为距离 1 的橡树树叶");

        for (int dy = 1; dy <= SkyWorldGen.OAK_TREE_TOP_OFFSET; dy++) {
            helper.assertTrue(SkyWorldGen.getPlatformTreeBlock(0, height + dy, 0, radius) == null,
                    "平台圆心 (0, 64, 0) 上方不应有树叶或原木");
            helper.assertTrue(SkyWorldGen.getPlatformTreeBlock(0, height + dy, 0, 1) == null,
                    "半径 1 时平台圆心上方也必须保持通畅");
        }
        helper.assertValueEqual(SkyWorldGen.treeX(1), 1, "半径 1 时树干应在 (1, 64, 0)");
        helper.assertTrue(SkyWorldGen.isPlatformTreeBase(1, height, 0, 1),
                "半径 1 时树干下方泥土应在 (1, 64, 0)");
        for (int dy = 1; dy <= SkyWorldGen.OAK_TREE_TRUNK_HEIGHT; dy++) {
            BlockState trunk = SkyWorldGen.getPlatformTreeBlock(1, height + dy, 0, 1);
            helper.assertTrue(trunk != null && trunk.is(Blocks.OAK_LOG),
                    "半径 1 时树干应仍为 5 格橡木原木，dy=" + dy);
        }

        helper.assertValueEqual(SkyWorldGen.expectedOverworldCenterSurfaceY(319), 65,
                "平台圆心没有树，WORLD_SURFACE 应为 65");
        helper.assertValueEqual(SkyWorldGen.expectedOverworldTreeSurfaceY(319), 71,
                "树干位置 WORLD_SURFACE 应为 71");
        helper.assertValueEqual(SkyWorldGen.expectedOverworldTreeSurfaceY(69), 70,
                "接近建筑上限时树位置 WORLD_SURFACE 应截断在 maxY + 1");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void world_spawn_target(GameTestHelper helper) {
        helper.assertTrue(SkyWorldGen.WORLD_SPAWN.equals(new BlockPos(0, 64, 0)),
                "存档出生点目标应为 (0, 64, 0)");
        helper.assertValueEqual(SkyWorldGen.NEW_WORLD_RESPAWN_RADIUS, 0,
                "新世界 respawn_radius 应设为 0");
        helper.assertTrue(SkyWorldGen.isPlatformBlock(0, 64, 0, 10),
                "出生点所在 (0, 64, 0) 应为实心平台草方块");
        helper.assertTrue(SkyWorldGen.WORLD_SPAWN.above().equals(new BlockPos(0, 65, 0)),
                "respawn_radius=0 时玩家应落在中心方块正上方 (0, 65, 0)");
        helper.assertTrue(SkyWorldGen.getPlatformTreeBlock(0, 65, 0, 10) == null,
                "玩家落点 (0, 65, 0) 不应被树占据");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void nether_lava_layer_math(GameTestHelper helper) {
        int minY = 0;
        int depth = 5;
        for (int y = minY; y <= minY + 4; y++) {
            helper.assertTrue(SkyWorldGen.isNetherLavaLayer(y, minY, depth),
                    "minY..minY+4 应为岩浆层，当前 y=" + y);
        }
        helper.assertFalse(SkyWorldGen.isNetherLavaLayer(minY + 5, minY, depth), "minY+5 不应在岩浆层内");
        helper.assertFalse(SkyWorldGen.isNetherLavaLayer(minY - 1, minY, depth), "minY-1 不应在岩浆层内");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void end_keep_filter(GameTestHelper helper) {
        int keepRadius = 48;
        BlockState obsidian = Blocks.OBSIDIAN.defaultBlockState();
        BlockState bedrock = Blocks.BEDROCK.defaultBlockState();
        BlockState endStone = Blocks.END_STONE.defaultBlockState();
        BlockState ironBars = Blocks.IRON_BARS.defaultBlockState();

        helper.assertTrue(SkyWorldGen.shouldKeepEndBlock(obsidian, 0, 0, keepRadius, false),
                "范围内黑曜石应保留");
        helper.assertTrue(SkyWorldGen.shouldKeepEndBlock(bedrock, 10, -10, keepRadius, false),
                "范围内基岩应保留");
        helper.assertFalse(SkyWorldGen.shouldKeepEndBlock(endStone, 0, 0, keepRadius, false),
                "末地石应移除");
        helper.assertFalse(SkyWorldGen.shouldKeepEndBlock(obsidian, keepRadius + 1, 0, keepRadius, false),
                "范围外黑曜石应移除");
        helper.assertFalse(SkyWorldGen.shouldKeepEndBlock(obsidian, 35, 35, keepRadius, false),
                "圆形范围外黑曜石应移除");
        helper.assertTrue(SkyWorldGen.shouldKeepEndBlock(obsidian, 33, 33, keepRadius, false),
                "圆形范围内黑曜石应保留");
        helper.assertFalse(SkyWorldGen.shouldKeepEndBlock(ironBars, 0, 0, keepRadius, false),
                "默认配置下铁栏杆应移除");
        helper.assertTrue(SkyWorldGen.shouldKeepEndBlock(ironBars, 0, 0, keepRadius, true),
                "开启 endKeepIronBars 后铁栏杆应保留");
        helper.assertFalse(SkyWorldGen.shouldKeepEndBlock(ironBars, keepRadius + 1, 0, keepRadius, true),
                "开启后范围外铁栏杆仍应移除");
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void gametest_world_is_not_stripped(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        int lowY = level.getMinY() + 1;
        BlockState lowState = level.getBlockState(new BlockPos(1000, lowY, 1000));
        helper.assertFalse(lowState.isAir(), "GameTest 世界不应被剥离：平台外低处应保留原版地形方块");
        helper.assertTrue(level.getBlockState(new BlockPos(1000, level.getMinY(), 1000)).is(Blocks.BEDROCK),
                "GameTest 平地世界的基岩层应保留");
        helper.assertTrue(lowY < SkyWorldGen.PLATFORM_Y, "检查高度应低于平台高度 64");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void end_anchor_position(GameTestHelper helper) {
        helper.assertTrue(SkyWorldGen.isEndAnchorBlock(0, 63, 0), "末地锚点应为 (0,63,0)");
        helper.assertFalse(SkyWorldGen.isEndAnchorBlock(0, 62, 0), "y=62 不应是锚点");
        helper.assertFalse(SkyWorldGen.isEndAnchorBlock(0, 64, 0), "y=64 不应是锚点");
        helper.assertFalse(SkyWorldGen.isEndAnchorBlock(0, 65, 0), "y=65 不应是锚点");
        helper.assertFalse(SkyWorldGen.isEndAnchorBlock(1, 63, 0), "x=1 不应是锚点");
        helper.assertFalse(SkyWorldGen.isEndAnchorBlock(0, 63, -1), "z=-1 不应是锚点");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void worldgen_entity_guard_is_cross_chunk_only(GameTestHelper helper) {
        LfyBlockConfig.Data config = new LfyBlockConfig.Data();
        ChunkPos center = new ChunkPos(4, -2);

        // Entities landing in the centre chunk pass through in every stripped dimension.
        helper.assertFalse(SkyWorldGen.shouldCancelWorldGenEntity(Level.OVERWORLD, center,
                4, -2, "minecraft:cow", 70.0D, -20.0D, config), "主世界中心区块实体应放行");
        helper.assertFalse(SkyWorldGen.shouldCancelWorldGenEntity(Level.NETHER, center,
                4, -2, "minecraft:pig", 70.0D, -20.0D, config), "下界中心区块实体应放行");
        helper.assertFalse(SkyWorldGen.shouldCancelWorldGenEntity(Level.END, center,
                4, -2, "minecraft:item", 70.0D, -20.0D, config), "末地中心区块实体应放行");

        // Cross-chunk additions are cancelled.
        helper.assertTrue(SkyWorldGen.shouldCancelWorldGenEntity(Level.OVERWORLD, center,
                5, -2, "minecraft:cow", 81.0D, -20.0D, config), "主世界跨区块实体应取消");
        helper.assertTrue(SkyWorldGen.shouldCancelWorldGenEntity(Level.NETHER, center,
                4, -3, "minecraft:pig", 70.0D, -33.0D, config), "下界跨区块实体应取消");
        helper.assertTrue(SkyWorldGen.shouldCancelWorldGenEntity(Level.END, center,
                5, -2, "minecraft:item", 81.0D, -20.0D, config), "末地跨区块非末影水晶应取消");

        // Cross-chunk end crystals are allowed only inside endKeepRadius.
        helper.assertFalse(SkyWorldGen.shouldCancelWorldGenEntity(Level.END, center,
                2, 0, "minecraft:end_crystal", 40.0D, 0.0D, config), "范围内跨区块末影水晶应放行");
        helper.assertTrue(SkyWorldGen.shouldCancelWorldGenEntity(Level.END, center,
                6, 0, "minecraft:end_crystal", 100.0D, 0.0D, config), "范围外跨区块末影水晶应取消");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void end_runtime_block_tolerance(GameTestHelper helper) {
        BlockState bedrock = Blocks.BEDROCK.defaultBlockState();
        BlockState endStone = Blocks.END_STONE.defaultBlockState();
        BlockState wallTorch = Blocks.WALL_TORCH.defaultBlockState();
        BlockState endPortal = Blocks.END_PORTAL.defaultBlockState();
        BlockState dragonEgg = Blocks.DRAGON_EGG.defaultBlockState();
        BlockState obsidian = Blocks.OBSIDIAN.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();

        // Podium zone: x^2 + z^2 <= 20, y in [61, 70].
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(bedrock, 0, 63, 0), "喷泉基岩应允许");
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(endStone, 4, 63, 0), "喷泉末地石应允许");
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(wallTorch, 0, 65, 1), "喷泉火把应允许");
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(endPortal, 0, 63, 0), "出口传送门应允许");
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(dragonEgg, 0, 66, 0), "龙蛋应允许");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(obsidian, 0, 63, 0), "喷泉区黑曜石不在容差类型内");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(endStone, 0, 60, 0), "y=60 超出喷泉区");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(endStone, 0, 71, 0), "y=71 超出喷泉区");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(endStone, 5, 63, 0), "dx^2=25 超出喷泉区");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(air, 0, 63, 0), "喷泉区空气不在容差类型内");

        // Arrival platform zone: |x-100| <= 2, |z| <= 2, y in [47, 52].
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(obsidian, 100, 48, 0), "到达平台黑曜石应允许");
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(obsidian, 98, 52, 2), "到达平台边界应允许");
        helper.assertTrue(WorldVerifier.isAllowedEndRuntimeBlock(air, 100, 49, 0), "到达平台空气应允许");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(obsidian, 103, 48, 0), "x=103 超出到达平台");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(obsidian, 100, 53, 0), "y=53 超出到达平台");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(obsidian, 100, 46, 0), "y=46 超出到达平台");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(obsidian, 100, 48, 3), "z=3 超出到达平台");
        helper.assertFalse(WorldVerifier.isAllowedEndRuntimeBlock(bedrock, 100, 48, 0), "到达平台区基岩不在容差类型内");
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void mason_master_offers_end_portal_frame_trade(GameTestHelper helper) {
        LfyBlockConfig.Data previous = LfyBlockConfig.get();
        try {
            LfyBlockConfig.update(config -> {
                config.masonTradeEnabled = true;
                config.masonFrameCost = 6;
                config.masonFrameCount = 12;
                config.masonMaxTrades = 12;
            });
            Villager defaultVillager = spawnMason(helper, 5, new BlockPos(2, 2, 2));
            MerchantOffer defaultOffer = findFrameOffer(defaultVillager.getOffers());
            helper.assertTrue(defaultOffer != null, "5 级石匠应提供末影之眼 → 末地传送门框架的交易");
            helper.assertTrue(defaultOffer.getCostA().is(Items.ENDER_EYE), "交易成本应为末影之眼");
            helper.assertValueEqual(defaultOffer.getBaseCostA().getCount(), 6,
                    "末影之眼数量应与 masonFrameCost 默认值 6 一致");
            helper.assertTrue(defaultOffer.getResult().is(Items.END_PORTAL_FRAME), "交易结果应为末地传送门框架");
            helper.assertValueEqual(defaultOffer.getResult().getCount(), 12,
                    "框架数量应与 masonFrameCount 默认值 12 一致");
            helper.assertValueEqual(defaultOffer.getMaxUses(), 12,
                    "最大成交次数应与 masonMaxTrades 默认值 12 一致");
            helper.assertValueEqual(defaultOffer.getXp(), SkyMasonTrade.MASTER_TRADE_XP,
                    "经验值应为大师级交易的 30");
            helper.assertValueEqual(defaultOffer.getPriceMultiplier(), 0.05F,
                    "价格倍率应为 0.05");
            BlockItemStateProperties stateProperties = defaultOffer.getResult()
                    .getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY);
            helper.assertFalse(Boolean.TRUE.equals(stateProperties.get(EndPortalFrameBlock.HAS_EYE)),
                    "交易给出的末地传送门框架应为空（无末影之眼）");

            LfyBlockConfig.update(config -> {
                config.masonFrameCost = 3;
                config.masonFrameCount = 6;
                config.masonMaxTrades = 5;
            });
            Villager customVillager = spawnMason(helper, 5, new BlockPos(4, 2, 2));
            MerchantOffer customOffer = findFrameOffer(customVillager.getOffers());
            helper.assertTrue(customOffer != null, "修改配置后新生成报价仍应提供该交易");
            helper.assertValueEqual(customOffer.getBaseCostA().getCount(), 3,
                    "末影之眼数量应读取生成时的 masonFrameCost");
            helper.assertValueEqual(customOffer.getResult().getCount(), 6,
                    "框架数量应读取生成时的 masonFrameCount");
            helper.assertValueEqual(customOffer.getMaxUses(), 5,
                    "最大成交次数应读取生成时的 masonMaxTrades");
        } finally {
            restoreMasonConfig(previous);
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void mason_novice_has_no_frame_trade(GameTestHelper helper) {
        LfyBlockConfig.Data previous = LfyBlockConfig.get();
        try {
            LfyBlockConfig.update(config -> config.masonTradeEnabled = true);
            Villager novice = spawnMason(helper, 1, new BlockPos(2, 2, 2));
            helper.assertFalse(SkyMasonTrade.hasFrameTrade(novice.getOffers()),
                    "1 级石匠不应提供该交易");
            helper.assertTrue(findFrameOffer(novice.getOffers()) == null,
                    "1 级石匠的报价中不应含末影之眼 → 末地传送门框架交易");
        } finally {
            restoreMasonConfig(previous);
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void mason_trade_disabled_by_config(GameTestHelper helper) {
        LfyBlockConfig.Data previous = LfyBlockConfig.get();
        try {
            LfyBlockConfig.update(config -> config.masonTradeEnabled = false);
            Villager master = spawnMason(helper, 5, new BlockPos(2, 2, 2));
            helper.assertFalse(SkyMasonTrade.hasFrameTrade(master.getOffers()),
                    "masonTradeEnabled=false 时不应提供该交易");
        } finally {
            restoreMasonConfig(previous);
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void mason_trades_are_idempotent(GameTestHelper helper) {
        LfyBlockConfig.Data previous = LfyBlockConfig.get();
        try {
            LfyBlockConfig.update(config -> config.masonTradeEnabled = true);
            ServerLevel level = helper.getLevel();
            Villager villager = spawnMason(helper, 5, new BlockPos(2, 2, 2));
            MerchantOffers offers = villager.getOffers();
            helper.assertValueEqual(countFrameOffers(offers), 1, "5 级石匠应恰好有 1 笔该交易");

            invokeUpdateTrades(villager, level);
            helper.assertValueEqual(countFrameOffers(villager.getOffers()), 1,
                    "再次生成报价不应重复添加该交易");
            invokeUpdateTrades(villager, level);
            helper.assertValueEqual(countFrameOffers(villager.getOffers()), 1,
                    "多次生成报价仍应只有 1 笔该交易");
        } finally {
            restoreMasonConfig(previous);
        }
        helper.succeed();
    }

    @GameTest(maxTicks = 40)
    public void mason_saved_offers_get_frame_trade_once(GameTestHelper helper) {
        LfyBlockConfig.Data previous = LfyBlockConfig.get();
        try {
            LfyBlockConfig.update(config -> config.masonTradeEnabled = true);
            ServerLevel level = helper.getLevel();
            Villager villager = spawnMason(helper, 5, new BlockPos(2, 2, 2));
            AbstractVillagerAccessor accessor = (AbstractVillagerAccessor) villager;

            // Offers absent: the ensure step must not force vanilla lazy generation.
            SkyMasonTrade.ensureOffer(villager, level);
            helper.assertTrue(accessor.lfyblockGetOffers() == null,
                    "offers 为空时 ensureOffer 不应强行生成原版报价");

            // Saved offers of a master mason from a world created before this mod.
            MerchantOffers saved = new MerchantOffers();
            saved.add(new MerchantOffer(new ItemCost(Items.EMERALD, 1), new ItemStack(Items.BRICK, 10),
                    16, 2, 0.05F));
            saved.add(new MerchantOffer(new ItemCost(Items.EMERALD, 2), new ItemStack(Items.QUARTZ, 4),
                    12, 5, 0.05F));
            accessor.lfyblockSetOffers(saved);

            SkyMasonTrade.ensureOffer(villager, level);
            helper.assertValueEqual(countFrameOffers(accessor.lfyblockGetOffers()), 1,
                    "已保存报价的 5 级石匠应获得 1 笔末影之眼 → 末地传送门框架交易");
            helper.assertValueEqual(accessor.lfyblockGetOffers().size(), 3,
                    "应在原有报价之后追加且不改动已有报价");

            SkyMasonTrade.ensureOffer(villager, level);
            helper.assertValueEqual(countFrameOffers(accessor.lfyblockGetOffers()), 1,
                    "重复 ensureOffer 不应重复添加该交易");
            helper.assertValueEqual(accessor.lfyblockGetOffers().size(), 3,
                    "重复 ensureOffer 不应增加报价数量");
        } finally {
            restoreMasonConfig(previous);
        }
        helper.succeed();
    }

    private static void restoreMasonConfig(LfyBlockConfig.Data previous) {
        LfyBlockConfig.update(config -> {
            config.masonTradeEnabled = previous.masonTradeEnabled;
            config.masonFrameCost = previous.masonFrameCost;
            config.masonFrameCount = previous.masonFrameCount;
            config.masonMaxTrades = previous.masonMaxTrades;
        });
    }

    private static Villager spawnMason(GameTestHelper helper, int level, BlockPos pos) {
        Villager villager = helper.spawn(EntityTypes.VILLAGER, pos);
        villager.setNoGravity(true);
        villager.setVillagerData(villager.getVillagerData()
                .withProfession(helper.getLevel().registryAccess(), VillagerProfession.MASON)
                .withLevel(level));
        return villager;
    }

    private static MerchantOffer findFrameOffer(MerchantOffers offers) {
        for (MerchantOffer offer : offers) {
            if (offer.getCostA().is(Items.ENDER_EYE) && offer.getResult().is(Items.END_PORTAL_FRAME)) {
                return offer;
            }
        }
        return null;
    }

    private static int countFrameOffers(MerchantOffers offers) {
        int count = 0;
        for (MerchantOffer offer : offers) {
            if (offer.getCostA().is(Items.ENDER_EYE) && offer.getResult().is(Items.END_PORTAL_FRAME)) {
                count++;
            }
        }
        return count;
    }

    private static void invokeUpdateTrades(Villager villager, ServerLevel level) {
        try {
            Method method = Villager.class.getDeclaredMethod("updateTrades", ServerLevel.class);
            method.setAccessible(true);
            method.invoke(villager, level);
        } catch (ReflectiveOperationException exception) {
            throw new RuntimeException("Failed to invoke Villager#updateTrades", exception);
        }
    }
}
