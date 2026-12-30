# 设计说明

本文描述 LfyBlock 1.0.0 的当前实现。

文中涉及的术语：区块（chunk）是 Minecraft 世界生成和保存的基本单位；区段（`LevelChunkSection`）是区块内部按 16 格高度切分的方块存储单元；生物群系装饰（biome decoration）是区块生成过程中放置植被、矿物和结构等内容的阶段；高度图（heightmap）记录每个水平位置最高非空气方块的高度；方块实体（block entity）是依附于特定方块保存附加数据的对象；游戏刻（tick）是服务端的一次更新；`GameTestServer` 是 Fabric 游戏测试使用的专用服务端；Mixin 是 SpongePowered Mixin 字节码注入框架，本模组通过它向原版方法插入回调，不修改原版源码。

## 1. 整体结构

### 1.1 模块职责

| 模块 | 职责 |
| --- | --- |
| `dev.laffey.lfyblock.LfyBlock` | 模组入口，实现 Fabric 的模组入口接口 `ModInitializer`；加载配置、注册世界生成事件、注册服务停止回调和命令，并输出初始化日志。 |
| `dev.laffey.lfyblock.LfyBlockConfig` | 读取、校验并保存 `config/lfyblock.json`，维护配置快照 `Data`。 |
| `dev.laffey.lfyblock.SkyWorldGen` | 三个维度的区块清空、平台与橡树生成规则、新建世界出生点处理、跨区块写入和实体保护。 |
| `dev.laffey.lfyblock.SkyMasonTrade` | 检测并追加 5 级石匠交易，构造交易报价。 |
| `dev.laffey.lfyblock.WorldVerifier` | 执行 `/lfyblock verify` 的分批世界扫描，以及 `/lfyblock verify portal` 的下界传送门诊断。 |
| `dev.laffey.lfyblock.LfyBlockCommand` | 注册 `/lfyblock` 命令树及其子命令。 |
| `dev.laffey.lfyblock.mixin` 下的类 | 四个 Mixin 类型，负责世界生成回调、跨区块保护和村民报价字段访问。 |

### 1.2 启动流程

`LfyBlock.onInitialize()` 依次执行以下步骤：

1. 调用 `LfyBlockConfig.reload()` 加载或创建配置文件。
2. 调用 `SkyWorldGen.init()`，注册世界加载事件和服务器停止事件。
3. 注册 `WorldVerifier.onServerStopped`，在服务器停止时清理扫描状态。
4. 调用 `LfyBlockCommand.register()`，通过 `CommandRegistrationCallback` 注册命令。
5. 输出 `LfyBlock initialized` 日志。

模组没有客户端入口或客户端界面。`fabric.mod.json` 的 `environment` 为 `*`，但世界生成、交易和命令逻辑均在服务端执行，并在代码中检查 `isClientSide()`。

### 1.3 石匠交易实现

`SkyMasonTrade.ensureOffer` 是交易追加入口，由 `VillagerMixin` 的两个注入点调用。它仅在以下条件全部满足时追加报价：所在世界不是客户端、村民职业为石匠、`VillagerData.level()` 等于 `VillagerData.MAX_VILLAGER_LEVEL`（5）、`masonTradeEnabled` 为 true、`offers` 字段非空、现有报价中不存在成本 A 为末影之眼且结果为末地传送门框架的交易。

`createOffer` 构造的报价为：成本 A 使用 `masonFrameCost` 颗 `Items.ENDER_EYE`；结果使用 `masonFrameCount` 个默认状态的 `Items.END_PORTAL_FRAME`，即不带末影之眼的空框架；最大成交次数为 `masonMaxTrades`；交易经验值为 30；价格倍率为 0.05。`hasFrameTrade` 通过成本 A 和结果物品判断是否已存在同类交易，用于保证重复追加不会产生第二笔交易。

`ensureOffer` 不调用 `getOffers()`，只通过 `AbstractVillagerAccessor` 读取现有 `offers` 字段；字段为 null 时不追加，从而不触发原版报价的延迟生成。读取配置快照后立即构造报价，因此报价中的成本、数量和最大成交次数只反映生成报价时的配置。

## 2. Mixin 注入点及其作用

Mixin 配置位于 `src/main/resources/lfyblock.mixins.json`，设置 `required` 为 true、`compatibilityLevel` 为 `JAVA_25`、`defaultRequire` 为 1，并列出四个 Mixin 类型。注入点由目标方法及 `@At` 位置组成。

| Mixin 类型 | 目标方法或成员 | 位置 | 作用 |
| --- | --- | --- | --- |
| `ChunkGeneratorMixin` | `ChunkGenerator#applyBiomeDecoration` | `TAIL` | 调用 `SkyWorldGen.onApplyBiomeDecorationTail(level, chunk)`，在区块完成生物群系装饰后执行清空。 |
| `WorldGenRegionMixin` | `WorldGenRegion#setBlock` | `HEAD`，可取消 | 调用 `SkyWorldGen.shouldCancelWorldGenWrite`；需要取消时直接返回 `false`，阻止跨区块写入。 |
| `WorldGenRegionMixin` | `WorldGenRegion#addFreshEntity` | `HEAD`，可取消 | 调用 `SkyWorldGen.shouldCancelWorldGenEntity`；需要取消时直接返回 `false`，阻止跨区块实体加入。 |
| `VillagerMixin` | `Villager#updateTrades(ServerLevel)` | `TAIL` | 调用 `SkyMasonTrade.ensureOffer`，在原版生成或刷新报价后追加石匠交易。 |
| `VillagerMixin` | `Villager#readAdditionalSaveData(ValueInput)` | `TAIL` | 当村民位于服务端世界 `ServerLevel` 时调用 `SkyMasonTrade.ensureOffer`，为从存档加载的报价补上缺少的交易。 |
| `AbstractVillagerAccessor` | `AbstractVillager` 的 `offers` 字段 | `@Accessor` | 提供 `lfyblockGetOffers()` 和 `lfyblockSetOffers(...)`，直接读取或设置报价列表，不调用 `getOffers()`。 |

`WorldGenLevel` 是区块生成期间可用的世界访问接口；`WorldGenRegion` 是区块生成期间使用的区域包装，`getCenter()` 返回当前正在生成的区块坐标。`AbstractVillagerAccessor` 是 Mixin 访问器接口；读取 `offers` 字段可避免触发原版报价的延迟生成。

## 3. 世界生成处理流程

入口为 `SkyWorldGen.onApplyBiomeDecorationTail(WorldGenLevel level, ChunkAccess chunk)`。它按以下条件过滤：

- 客户端世界直接返回。
- 服务端为 `GameTestServer` 时直接返回，游戏测试世界保持原版生成。
- 维度不是主世界、下界或末地时直接返回。
- 从 `LfyBlockConfig.get()` 读取当前配置快照，再按维度分派。

### 3.1 主世界

`stripOverworld(chunk, platformRadius)` 执行以下操作：

1. 将所有 `LevelChunkSection` 填充为空气。
2. 当 y=64 位于建筑高度内时，遍历区块内水平坐标；对满足 `isPlatformBlock(x, 64, z, platformRadius)` 的位置放置草方块，树干基底位置放置泥土。
3. 遍历树干与树冠包围盒（dy=1..6，树干 X 偏移 ±2，Z 偏移 ±2）；对 `getPlatformTreeBlock` 返回非空的位置写入对应方块状态。
4. 清除区块内的方块实体和实体。
5. 清空已有高度图数据并重新生成高度图。

### 3.2 下界

`stripNether(chunk, chunk.getMinY(), netherLavaDepth)` 对每个 `LevelChunkSection` 计算最底部 `netherLavaDepth` 层覆盖范围：整段都在岩浆层内的区段填满岩浆，与岩浆层无交集的区段填满空气，其余区段先填空气再写入岩浆层；随后重新计算方块计数，清除方块实体和实体，重新生成高度图。岩浆使用 `Blocks.LAVA` 的默认方块状态。

### 3.3 末地

`stripEnd(chunk, endKeepRadius, endKeepIronBars)` 先判断区块到原点的最近水平距离是否落在保留圆内：

- 不在圆内时，所有区段填满空气。
- 在圆内时，遍历非空气方块；仅当方块为黑曜石、基岩，或 `endKeepIronBars` 为 true 时的铁栏杆，且满足 `x² + z² ≤ endKeepRadius²`，才保持原样，其余改为空气；修改过的区段重新计算方块计数。

之后清除区块内的方块实体；清除实体时只保留类型为 `minecraft:end_crystal` 且 `x² + z² ≤ endKeepRadius²` 的实体。最后，如果区块包含 (0, 63, 0)，在该位置放置一块基岩并重新计算区块计数，然后重新生成高度图。

### 3.4 跨区块写入与实体保护

区块生成可能向相邻区块写入方块或加入实体，因此 `WorldGenRegionMixin` 在两个入口进行拦截：

- `setBlock`：客户端、游戏测试服务端和主世界、下界、末地之外的维度不拦截；写入位置属于当前正在生成的区块时不拦截。写入相邻区块时，主世界和下界一律取消；末地仅在 `shouldKeepEndBlock` 为 false 时取消。
- `addFreshEntity`：客户端、游戏测试服务端和主世界、下界、末地之外的维度不拦截；实体位于当前正在生成的区块时不拦截。位于相邻区块时，主世界和下界一律取消；末地仅允许 `minecraft:end_crystal` 且位于保留圆内的实体通过。

当前区块的实体放行后，后续原版 SPAWN 阶段生成的生物可以出现在清空后的世界中；末地装饰阶段生成的实体已在 `stripEnd` 中按水晶类型和保留半径过滤。

### 3.5 处理范围

清空只发生在区块生成完成生物群系装饰时。已生成的区块在加载时不会再次清空，已有世界中新生成的区块仍按上述规则处理。清空只修改方块状态、方块实体、生成阶段实体和高度图，不修改生物群系和结构数据；因此 `/locate` 仍能查询生物群系和结构位置，即使结构中的方块已被清除。

## 4. 平台与橡树的固定参数

主世界平台圆心固定在 (0, 0)，高度固定在 y=64。平台判定为 `y == 64` 且 `x² + z² ≤ platformRadius²`。默认 `platformRadius=10` 时，圆内共有 317 个位置，其中树干下方 1 格为泥土，其余 316 格为草方块。平台只限制 y=64 的草方块和泥土；树冠不裁剪到平台圆内。

记 `treeX = min(3, max(1, platformRadius))`，`dx = x - treeX`，`dz = z`，`dy = y - 64`，`abs(...)` 表示绝对值。树干水平位置为 `(treeX, 0)`，默认是 (3, 0)；树干由 5 格橡木原木组成，位于 `dx=0, dz=0, dy=1..5`。树干正下方的平台方块为泥土。

树冠位于 `dy=3..6`，各层规则如下。表中树叶数量按未排除原点正上方树叶时计算：

| dy | 树叶条件 | `LeavesBlock.DISTANCE` | 树叶数 |
| --- | --- | --- | --- |
| 3 | `abs(dx) ≤ 2`、`abs(dz) ≤ 2`，不含树干位置 | `abs(dx) + abs(dz)` | 24 |
| 4 | `abs(dx) ≤ 2`、`abs(dz) ≤ 2`，排除四角 `abs(dx)=2` 且 `abs(dz)=2`，不含树干位置 | `abs(dx) + abs(dz)` | 20 |
| 5 | `abs(dx) ≤ 1`、`abs(dz) ≤ 1`，不含树干位置 | `abs(dx) + abs(dz)` | 8 |
| 6 | `abs(dx) + abs(dz) ≤ 1` | `1 + abs(dx) + abs(dz)` | 5 |

树叶状态使用 `Blocks.OAK_LEAVES` 的默认状态，并设置 `PERSISTENT=false`；距离值为上表结果，范围 1 至 4。四层合计 57 片树叶。

任何位于 `x=0, z=0` 的树叶都会被省略，以保证平台圆心正上方没有树。由于 `treeX` 的范围是 1 至 3：

- `platformRadius=1` 时 `treeX=1`，省略 dy=3、4、5、6 的四片树叶，剩 53 片。
- `platformRadius=2` 时 `treeX=2`，省略 dy=3、4 的两片树叶，剩 55 片。
- `platformRadius≥3` 时 `treeX=3`，树冠不与原点竖列重合，保持 57 片。

## 5. 出生点处理机制

`SkyWorldGen.init()` 通过 `ServerLevelEvents.LOAD` 注册 `onLevelLoad`。处理条件与步骤如下：

1. 服务端为 `GameTestServer` 时将 `spawnPrepared` 设为 false 并返回。
2. 仅处理非客户端的主世界。
3. 读取 `server.getWorldData().overworldData()`。若 `isInitialized()` 为 true，视为已有世界，将 `spawnPrepared` 设为 false，不修改任何数据。
4. 若尚未初始化，将主世界出生点设为 `(0, 64, 0)`、朝向参数均为 0，将 `isInitialized()` 设为 true，并将 `spawnPrepared` 设为 true。不修改 `respawn_radius`，它保持原版默认值 10。

`isInitialized()` 设为 true 后，原版创建世界流程会跳过 `setInitialSpawn()` 及奖励箱搜索。玩家进入世界和重生时，原版重生逻辑以存档出生点为中心，在 `respawn_radius`（默认 10）范围内枚举候选列，取第一个顶部有完整实心方块且没有碰撞的列，把玩家放在该方块上方。没有任何实心方块的列会被跳过，因此玩家只会落在平台或橡树顶上，不会落入虚空。

`spawnPrepared` 是静态 `volatile` 标记，在服务器停止或 GameTest 服务端加载时重置为 false。它只表示当前服务端会话是否初始化过新世界；同一个新世界在服务器重启后会被判定为已有世界，`spawnPrepared` 为 false。

## 6. 配置加载与修正

配置文件路径为 Fabric 配置目录下的 `config/lfyblock.json`，临时文件为 `config/lfyblock.json.tmp`，损坏备份为 `config/lfyblock.json.broken`。配置数据保存在静态内部类 `LfyBlockConfig.Data` 中，共 8 个字段。

| 键 | 默认值 | 有效值 | 越界修正 |
| --- | --- | --- | --- |
| `platformRadius` | 10 | 1 至 256 | 恢复为默认值 10 |
| `netherLavaDepth` | 5 | 1 至原版下界总高度常量 `DimensionDefaults.NETHER_LEVEL_HEIGHT`（当前为 256） | 恢复为默认值 5 |
| `endKeepRadius` | 48 | 0 至 1024 | 恢复为默认值 48 |
| `endKeepIronBars` | false | 布尔值 | 不修正 |
| `masonTradeEnabled` | true | 布尔值 | 不修正 |
| `masonFrameCost` | 6 | 1 至 64 | 调整为 1 或 64 |
| `masonFrameCount` | 12 | 1 至 64 | 调整为 1 或 64 |
| `masonMaxTrades` | 12 | 1 至 64 | 调整为 1 或 64 |

### 6.1 读取与修正

`LfyBlockConfig.reload()` 为同步方法，流程如下：

1. 配置文件不存在时，创建默认 `Data`，写入文件并返回 true。
2. 读取并解析 JSON。顶层必须是对象；已知布尔字段（`endKeepIronBars`、`masonTradeEnabled`）必须是 JSON 布尔值；已知数值字段（其余 6 个键）必须是 JSON 数值；否则按损坏文件处理。
3. 通过 Gson 映射为 `Data`。缺少的键保留默认值，未知键被忽略。
4. 记录读取值，执行 `sanitize`，发布新快照；若修正前后值不同，则写回配置文件。
5. 成功时返回 true。

文件读取、JSON 解析或类型校验失败时，将原文件移动到 `config/lfyblock.json.broken`（已存在时覆盖），保留当前配置快照，再将当前快照写回 `config/lfyblock.json`，记录警告日志并返回 false。备份移动失败时同样记录警告，并继续写回当前快照。

### 6.2 保存与快照

`save()` 先将当前快照写入 `config/lfyblock.json.tmp`，再移动到 `config/lfyblock.json`；优先使用 `ATOMIC_MOVE`，不支持时退化为替换移动；失败时删除临时文件并记录警告。

`get()` 返回当前配置快照，调用方不应修改该对象。`update(Consumer<Data>)` 复制当前快照、应用修改、执行 `sanitize`，然后发布新快照并保存。`reload()`、`save()` 和 `update(...)` 均使用类级同步。

世界生成在每次清空区块时读取 `LfyBlockConfig.get()`；石匠交易在生成或补充报价时读取配置快照。已经生成的区块和已经生成的报价不会因后续配置变化被重写。

## 7. 命令与世界检查

### 7.1 命令树

`LfyBlockCommand` 通过 `CommandRegistrationCallback` 注册根命令 `lfyblock`，使用 `Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS)` 限制为权限等级 2。

| 子命令 | 行为 |
| --- | --- |
| `status` | 输出 8 个配置项的当前值。 |
| `reload` | 调用 `LfyBlockConfig.reload()`；成功时提示已重新加载，失败时提示已备份为 `config/lfyblock.json.broken` 并继续沿用当前配置。 |
| `set <键> <值>` | 支持 6 个整数键和 2 个布尔键；通过 `LfyBlockConfig.update` 修改、修正并保存，返回实际生效值。 |
| `verify` | 调用 `WorldVerifier.verify`，启动分批扫描。 |
| `verify portal` | 调用 `WorldVerifier.verifyPortal`，在下界实际建造传送门并输出诊断信息。 |

### 7.2 分批扫描

`WorldVerifier.verify` 检查同一服务端是否已有未完成的 `VerifyTask`；若有，输出 `verify: BUSY | 已有校验任务正在运行，忽略本次请求` 并返回 false。否则复制当前配置快照，记录当前 `spawnPrepared` 状态，打印圆心、高度和配置参数，然后创建任务。

扫描通过 `MinecraftServer.addTickable` 注册的服务端 tick 回调推进；每个服务端 tick 在关卡更新后执行一次。`stepFromTick` 在 20,000,000 纳秒（20 毫秒）预算内推进阶段，部分阶段会主动让出到下一游戏刻。阶段依次为 `START`、`OVERWORLD`、`NETHER`、`END`、`END_ENTITIES`、`HEIGHTMAP`、`END_ANCHOR`、`DONE`。

扫描的区块范围以原点 (0, 0) 为中心：

- 主世界：区块半径 `max(3, (platformRadius + 15) / 16)`。
- 下界：固定区块半径 3，即 7×7 个区块。
- 末地：区块半径 `max(3, (endKeepRadius + 15) / 16)`。

### 7.3 检查项与判定

扫描任务依次输出并记录以下结果：

- 出生点：读取主世界 `getRespawnData().pos()` 和 `respawn_radius`。`spawnPrepared` 为 true 时，要求出生点为 (0, 64, 0)，否则失败，`respawn_radius` 的值只输出、不参与判定；`spawnPrepared` 为 false 时视为已有世界，只输出 `PASS` 或 `INFO`，并将 `spawnPass` 置为 true。
- 主世界：遍历扫描范围内所有区块的所有区段，平台草方块和树干基底泥土按方块类型计数；平台和树位置按 `getPlatformTreeBlock` 的预期方块类型计数；平台和树块上方的自然薄雪在允许范围内。通过条件为缺失数为 0 且多余非空气方块数为 0。结构数量和中心生物群系名称只输出，不参与判定。
- 下界：扫描 7×7 区块；最底部 `netherLavaDepth` 层必须为岩浆源，其余位置必须为空气。通过条件为岩浆源数量等于预期、错误层数为 0、多余方块数为 0。结构数量和中心生物群系名称只输出。
- 末地：统计保留圆内的黑曜石、基岩和铁栏杆；允许运行时方块包括任意位置的末地折跃门、原点附近出口传送门平台范围内的基岩/末地石/墙上火把/末地传送门/龙蛋，以及 (100, 48, 0) 附近 5×5×6 到达平台范围内的黑曜石或空气。通过条件为多余方块数为 0、基岩数大于 0；`endKeepRadius ≥ 47` 时还要求黑曜石数大于 0，且实体加载成功时要求末影水晶数大于 0。
- 末地实体：为扫描范围添加临时 `TicketType.DRAGON` 区块票据（用于保持区块加载），将扫描区块的实体可见性设为 `TRACKED` 以同步加载实体数据，逐游戏刻等待实体加载，最多等待 600 个游戏刻；随后统计扫描盒内的末影水晶并移除临时票据。实体加载超时时报告 `实体加载=timeout`，不将末影水晶数量作为失败条件。
- 高度图：主世界中心 `WORLD_SURFACE` 预期为 65（若 y=65 为雪则允许 66）；树干位置预期为 71（若 y=71 为雪则允许 72）；下界原点 `WORLD_SURFACE` 预期为 `minY + netherLavaDepth`；末地原点 `MOTION_BLOCKING_NO_LEAVES` 预期至少为 64。
- 末地锚点：要求 (0, 63, 0) 为基岩；`exitPortal` 标记只检查扫描范围内是否存在末地传送门方块实体 `TheEndPortalBlockEntity`，仅输出，不参与通过判定。

最终结果为 `verify: PASS` 或 `verify: FAIL`，要求出生点、主世界、下界、末地、高度图和末地锚点全部通过。扫描过程中抛出异常时，清理末地临时票据、结束任务并输出 `verify: FAIL | 内部错误: ...`。末地锚点处的基岩位于保留圆内，会计入基岩数量，因此 `endKeepRadius=0` 时仍可满足基岩数量大于 0 的条件。

### 7.4 传送门诊断

`WorldVerifier.verifyPortal` 需要主世界和下界都存在。它按主世界到下界的维度传送比例缩放平台中心 (0, 0)，目标高度取平台的 y=64 加 1，并限制在下界世界边界和建筑高度内；默认得到原点 `(0, 65, 0)`。随后调用 `nether.getPortalForcer().createPortal(origin, Direction.Axis.X)` 实际生成传送门。

生成失败时输出 `portal: FAILED | 维度=下界 | 原点=(...) | 轴向=X | createPortal 返回空`。生成成功时输出 `portal: CREATED | 维度=下界 | 原点=(...) | 轴向=X | 位置=(...) | 尺寸=... | 底座=... | 传送门方块=...`，其中底座统计传送门下方支撑方块的种类和数量，传送门方块统计矩形内 `minecraft:nether_portal` 方块数量。该命令会修改下界；如果之后运行 `verify`，生成的传送门方块和底座会被计为多余方块。

## 8. 游戏测试覆盖范围

游戏测试位于 `src/gametest/java/dev/laffey/lfyblock/gametest/LfyBlockGameTests.java`，由 `src/gametest/resources/fabric.mod.json` 注册，模组标识为 `lfyblock-gametest`，入口类型为 `fabric-gametest`。测试运行在 `GameTestServer` 中，世界生成清空处理和新建世界出生点处理都会跳过该服务端。

| 测试分组 | 用例 | 覆盖内容 |
| --- | --- | --- |
| 配置 | `config_defaults`、`config_sanitize_falls_back_for_invalid_values`、`config_update_publishes_new_snapshot` | 8 个默认值；越界值恢复默认值或调整为边界值，边界值保持不变；`update` 发布新快照且不修改旧快照。 |
| 平台与几何 | `platform_circle_math`、`platform_oak_tree_geometry`、`world_spawn_target`、`nether_lava_layer_math`、`end_keep_filter`、`end_anchor_position` | 圆形平台判定；树干偏移、树干高度、树叶数量与属性、原点竖列清空；出生点目标 (0,64,0) 与中心上方净空；下界岩浆层判定；末地保留过滤；基岩锚点位置。 |
| 生成保护 | `gametest_world_is_not_stripped`、`worldgen_entity_guard_is_cross_chunk_only`、`end_runtime_block_tolerance` | 游戏测试世界不被清空；实体保护只拦截跨区块加入，末地末影水晶按保留半径放行；末地运行时方块的允许范围。 |
| 石匠交易 | `mason_master_offers_end_portal_frame_trade`、`mason_novice_has_no_frame_trade`、`mason_trade_disabled_by_config`、`mason_trades_are_idempotent`、`mason_saved_offers_get_frame_trade_once` | 5 级石匠报价的成本、数量、最大成交次数、经验值 30、价格倍率 0.05 与空框架状态；配置修改后新报价读取新值；1 级石匠无该交易；禁用配置不添加；重复生成不重复添加；已有保存报价只补一次且不强制触发现有报价的延迟生成。 |

游戏测试不创建真实的新世界，也不执行 `/lfyblock verify` 的完整三扫描流程；这两部分由手动验证覆盖。

## 9. 构建配置要点

- 构建使用 Gradle 和 Fabric Loom 插件；`gradle.properties` 指定 Minecraft 26.4、Fabric Loader 0.20.1、Fabric API `0.169.3+26.4`、Loom 版本 `1.19-SNAPSHOT`、项目版本 1.0.0 和包组 `dev.laffey.lfyblock`。
- `build.gradle` 为 `lfyblock` 配置 Loom 模组，主源码集为 `main`；同时应用 `maven-publish` 插件，配置 `mavenJava` 发布项，未设置额外发布仓库。
- `fabricApi.configureTests` 创建 `gametest` 源码集，模组标识为 `lfyblock-gametest`，启用服务端游戏测试，关闭客户端游戏测试，并将游戏测试挂接到 `check` 任务；测试入口位于 `src/gametest/resources/fabric.mod.json`。
- 依赖包括 Minecraft、Fabric Loader、Fabric API 以及只供 `gametestImplementation` 使用的 `net.fabricmc.fabric-api:fabric-gametest-api-v1:4.0.53+24b2efa972`。
- Java 编译使用 `options.release = 25`，源码兼容性和目标兼容性均为 Java 25，并启用 `withSourcesJar()`。
- `processResources` 将 `fabric.mod.json` 中的 `${version}` 替换为项目版本；`jar` 任务把 `LICENSE` 打包为 `LICENSE_lfyblock`。
- `fabric.mod.json` 声明模组标识 `lfyblock`、名称 `LfyBlock`、环境 `*`、主入口 `dev.laffey.lfyblock.LfyBlock`、Mixin 配置 `lfyblock.mixins.json`，依赖 Fabric Loader ≥0.20.1、Minecraft ≥26.4、Java ≥25、Fabric API ≥0.169.3。
