# 测试说明

本文说明 LfyBlock 1.0.0 的构建、游戏测试和手动验证步骤。

## 1. 测试环境

- 构建和运行游戏测试需要 JDK 25，可用 `JAVA_HOME` 指定。
- 手动验证需要 Minecraft 26.4 或 26.4.1、Fabric Loader 0.20.1 及以上、Fabric API 0.169.3 及以上。
- 手动验证使用新建世界时，进入世界前应开启作弊或使用权限等级 2 的管理员账号。
- 建议使用全新的测试世界；验证已有世界前先备份存档。

## 2. 构建与运行游戏测试

在项目根目录执行以下命令：

```bash
./gradlew runGameTest
./gradlew check
./gradlew build
./gradlew jar
```

- `./gradlew runGameTest`：运行无头游戏测试服务端，执行 `src/gametest` 中的全部游戏测试，正常运行时应全部通过。
- `./gradlew check`：执行检查任务；游戏测试已挂接到 `check`，正常运行时应通过。
- `./gradlew build`：构建模组并触发 `check` 任务。
- `./gradlew jar`：只构建模组 jar。产物位于 `build/libs/`，主模组文件为 `build/libs/lfyblock-1.0.0.jar`。

工程默认以 Minecraft 26.4 和 Fabric API `0.169.3+26.4` 构建。把 `gradle.properties` 中的 `minecraft_version` 改为 `26.4.1`、`fabric_api_version` 改为 `0.170.1+26.4.1` 后重新构建，游戏测试同样全部通过。

游戏测试覆盖配置默认值、配置修正、平台与橡树参数、出生点常量、下界岩浆层、末地保留规则、跨区块保护、末地运行时容差以及石匠交易报价逻辑，具体用例见 `docs/DESIGN.md` 第 8 节。

## 3. 新建世界手动验证

### 3.1 创建世界与出生点

1. 安装模组及 Fabric API 后创建新世界。创建时勾选“奖励箱”，并允许作弊。
2. 进入世界后查看玩家坐标和脚下方块。

预期结果：

- 玩家位于平台上，距中心 (0, 0) 的水平距离不超过 10 格，脚下是草方块、泥土或橡树方块，不会出现在平台之外。
- 出生点附近没有奖励箱。
- `/gamerule respawn_radius` 的值为原版默认值 10。
- `/lfyblock status` 输出默认配置：`platformRadius=10`、`netherLavaDepth=5`、`endKeepRadius=48`、`endKeepIronBars=false`、`masonTradeEnabled=true`、`masonFrameCost=6`、`masonFrameCount=12`、`masonMaxTrades=12`。

### 3.2 立即运行世界检查

在不建造方块、不点燃下界传送门的情况下执行：

```text
/lfyblock verify
```

预期输出包含以下内容：

```text
lfyblock verify: 圆心=(0,0) 高度=64 platformRadius=10 netherLavaDepth=5 endKeepRadius=48 endKeepIronBars=false
出生点: PASS | 期望=(0,64,0) | 实际=(0,64,0) | respawn_radius=10 | 新世界=true
主世界: PASS | 草方块=316/316 | 树=63/63 | 缺失=0 | 多余=0 | 树位置=(3,64,0) | ...
下界: PASS | 岩浆=N/N | 错误层=0 | 多余=0 | ...
末地: PASS | 保留 黑曜石=... 基岩=... 铁栏杆=0 末影水晶=... | 实体加载=ok | 多余=0 | ...
高度图: PASS | 主世界中心=65/65 | 主世界树=71/71 | 下界=5/5 | 末地=...（至少 64）
末地锚点: PASS | 方块=minecraft:bedrock | 出口传送门方块实体=false
verify: PASS
```

默认配置下，末地应保留大于 0 的黑曜石、基岩和末影水晶，铁栏杆计数为 0；末地高度至少为 64。如果输出 `verify: BUSY`，说明已有扫描在运行，等待其结束后重新执行即可。如果输出 `verify: FAIL`，根据“缺失”“多余”或“首个多余方块”行定位原因。

检查应在创建世界后的同一服务端会话中执行。服务器重启后，同一个新世界会被当作已有世界，出生点检查将只报告而不判失败。

### 3.3 检查主世界平台与橡树

完成第 3.2 节后再移动或切换旁观模式观察，避免提前修改世界。

预期结果：

- 平台位于 y=64，圆心为 (0, 0)，默认半径 10，共 317 个方块：316 格草方块和 (3, 64, 0) 处的 1 格泥土。
- (10, 64, 0) 和 (0, 64, 10) 是草方块；(11, 64, 0) 和 (8, 64, 7) 是空气；(0, 63, 0) 是空气。
- 橡树树干位于 (3, 64, 0) 正上方，由 (3, 65, 0) 至 (3, 69, 0) 的 5 格橡木原木组成；树冠共 57 片橡树叶，分布在 y=67 至 y=70。
- (0, 65, 0) 至 (0, 70, 0) 均为空气，原点正上方没有树干或树叶。
- 树叶使用可自然腐烂状态；仅观察外观无法区分该状态，相关属性由游戏测试断言，树叶数量由游戏测试和 `/lfyblock verify` 覆盖。
- `/locate biome minecraft:plains` 能返回坐标；`/locate structure minecraft:stronghold` 能返回坐标，说明生物群系和结构数据仍然存在。结构所在位置的方块可能已被清除。

可使用以下命令抽查指定位置：

```text
/execute in minecraft:overworld if block 3 64 0 minecraft:dirt
/execute in minecraft:overworld if block 10 64 0 minecraft:grass_block
/execute in minecraft:overworld if block 11 64 0 minecraft:air
/execute in minecraft:overworld if block 0 65 0 minecraft:air
```

### 3.4 检查下界与末地

切换到旁观模式后分别查看下界和末地：

- 下界：传送到下界 (0, 10, 0) 附近，最底部 5 层（`netherLavaDepth=5`）均为岩浆源，其余区域为空气，原点附近没有模组生成的落脚平台。
- 末地：传送到末地 (0, 80, 0) 附近，原点水平半径 48 内可见黑曜石柱、基岩和末影水晶；末地石地面已被清除，范围外为空；`endKeepIronBars=false` 时铁栏杆已被清除；(0, 63, 0) 处有基岩锚点。

这些检查只使用传送，不放置方块。完成检查后再执行传送门诊断，因为诊断会修改下界。

### 3.5 运行传送门诊断

在世界检查之外，执行：

```text
/lfyblock verify portal
```

预期输出以 `portal: CREATED` 开头，并包含 `维度=下界`、`原点=(0,65,0)`、`轴向=X`、位置、尺寸、底座和传送门方块数量。下界原点附近应实际生成一座传送门。若输出 `portal: FAILED`，检查是否缺少主世界或下界维度，或是否 `createPortal` 返回空。

该命令会在下界放置传送门方块和底座，因此执行后再次运行 `/lfyblock verify` 会把它们计为多余方块并判为 FAIL，这是预期结果。

### 3.6 检查石匠交易

1. 召唤一名 5 级石匠：

```text
/summon minecraft:villager ~ ~ ~ {VillagerData:{profession:"minecraft:mason",level:5}}
```

2. 打开交易界面。预期出现一笔交易：6 颗末影之眼兑换 12 个空的末地传送门框架；该交易每次补货最多成交 12 次，交易得到的框架不含末影之眼。
3. 连续完成 12 次交易，第 13 次应暂时不可用；等待村民补货后，可成交次数恢复为 12 次。
4. 召唤 1 级石匠，交易列表中不应出现末影之眼兑换末地传送门框架的交易。
5. 修改报价配置并召唤新的 5 级石匠：

```text
/lfyblock set masonFrameCost 3
/lfyblock set masonFrameCount 6
/lfyblock set masonMaxTrades 5
/summon minecraft:villager ~ ~ ~ {VillagerData:{profession:"minecraft:mason",level:5}}
```

新石匠应提供 3 颗末影之眼兑换 6 个末地传送门框架、最多 5 次成交的交易。修改前已经生成报价的石匠不会自动改变报价。

6. 关闭交易并召唤新的 5 级石匠，确认不存在末地传送门框架交易：

```text
/lfyblock set masonTradeEnabled false
/summon minecraft:villager ~ ~ ~ {VillagerData:{profession:"minecraft:mason",level:5}}
```

新石匠不应有该交易；此前已经生成的交易不会被移除。测试结束后恢复配置：

```text
/lfyblock set masonTradeEnabled true
/lfyblock set masonFrameCost 6
/lfyblock set masonFrameCount 12
/lfyblock set masonMaxTrades 12
```

交易经验值 30 和价格倍率 0.05 由游戏测试断言；手动界面主要检查成本、产出、成交次数和空框架状态。

### 3.7 检查配置文件与命令

1. 首次启动后检查运行目录下的 `config/lfyblock.json`，确认包含 8 个键且默认值与第 3.2 节一致。
2. 在游戏内执行 `/lfyblock set platformRadius 12`，再执行 `/lfyblock status`，确认值变为 12 且配置文件已更新。
3. 编辑 `config/lfyblock.json`，将 `platformRadius` 改为 8、`netherLavaDepth` 改为 3、`endKeepRadius` 改为 32、`endKeepIronBars` 改为 true，然后执行 `/lfyblock reload` 和 `/lfyblock status`，确认新值生效。
4. 越界值检查：将 `platformRadius` 设为 300、`netherLavaDepth` 设为 0、`endKeepRadius` 设为 1025、`masonFrameCost` 设为 0、`masonFrameCount` 设为 65、`masonMaxTrades` 设为 100，执行 `/lfyblock reload` 后确认：
   - `platformRadius` 恢复为默认值 10；
   - `netherLavaDepth` 恢复为默认值 5；
   - `endKeepRadius` 恢复为默认值 48；
   - `masonFrameCost` 调整为 1；
   - `masonFrameCount` 调整为 64；
   - `masonMaxTrades` 调整为 64；
   - 修正后的值已写回 `config/lfyblock.json`。
5. 损坏文件检查：先执行 `/lfyblock set platformRadius 12` 记录当前有效值，再将 `config/lfyblock.json` 改成非法 JSON（例如只保留 `{`），执行 `/lfyblock reload`。预期提示配置文件损坏并已备份为 `config/lfyblock.json.broken`，`/lfyblock status` 仍显示 `platformRadius=12`，且 `config/lfyblock.json` 已被重写为合法配置。再次破坏文件并重载时，同名 `.broken` 备份会被覆盖。
6. 删除 `config/lfyblock.json` 后执行 `/lfyblock reload`，预期重新生成默认配置。
7. 使用非管理员账号执行 `/lfyblock status`，应无法使用该命令。

## 4. 已有世界验证

1. 准备一个安装模组前已经存在的世界，或先在不安装模组的情况下创建世界。记录世界出生点、`respawn_radius` 的值和若干已生成区块中的方块。
2. 安装模组后进入该世界。

预期结果：

- 世界出生点保持不变，`respawn_radius` 保持不变，已生成区块中的方块不被清除或修改。
- `/lfyblock verify` 的出生点行标注 `新世界=false（已有世界仅报告，不计失败）`；如果实际出生点不是 (0, 64, 0)，该行显示 `INFO` 而不是 `FAIL`。
- 主世界、下界、末地的形态检查通常会显示 `FAIL`，因为旧区块仍保持原有地形；这是已有世界的预期行为。
- 前往远离已有区块的区域，新生成的区块按模组规则处理：主世界新区块通常为空，只有新生成且与原点附近平台或橡树范围相交的区块才会出现对应方块；下界新区块底部为岩浆层，其余为空；末地新区块在保留半径外为空。新旧区块交界处会出现地形断层。
- 如果已有世界中有一名 5 级石匠且原报价中没有“末影之眼兑换末地传送门框架”交易，加载该村民的报价后会自动补上一笔；反复打开交易界面或重启服务器不会重复添加，原有报价保持不变。
- 若已有世界原点附近的区块原本已经存在，不会额外补出平台；`verify` 对这些旧区块报告 FAIL 是预期结果。

可用于构造“已有世界缺少交易”的场景：先在未安装模组时把一名石匠培养到 5 级并完成至少一次交易，保存退出，再安装模组进入该世界，打开该石匠的交易界面。

## 5. 常见误判情形

- **修改世界后再运行 `verify`**：`verify` 只适用于未被人为改动的新建世界。在扫描范围内放置方块、挖掉平台或树叶、点燃下界传送门、使用 `verify portal` 之后再运行 `verify`，出现 FAIL 属于预期。
- **把已有世界的 FAIL 当成故障**：已有世界的旧区块不会按空岛规则重写，`verify` 的形态检查通常为 FAIL；出生点不匹配只报告，不计失败。
- **重启服务器后才运行 `verify`**：出生点检查只在创建新世界的这一次服务器运行中按新建世界处理。服务器重启后，同一个新世界会被当作已有世界，出生点不匹配时只显示 INFO；因此新建世界的出生点检查应在创建世界的同一次运行中完成。
- **看到 `verify: BUSY`**：说明已有扫描任务正在运行，本次请求被忽略；等待当前扫描结束后重新执行，不是命令失效。
- **误判 `verify` 的扫描范围**：`verify` 只扫描原点周围由配置决定的区块范围（下界固定为 7×7 区块），范围外的方块变化不会影响结果。反过来，如果先修改世界生成配置再对旧区块运行 `verify`，期望的半径与实际旧区块不一致，可能得到 FAIL。
- **积雪与运行时方块**：平台或树块上方的自然薄雪在允许范围内；末地的末地折跃门、出口传送门平台、到达平台 (100, 48, 0) 附近的允许方块以及龙蛋等运行时方块不会被当作多余方块。玩家放置的其他方块（包括下界传送门）会被判为多余。
- **出口传送门方块实体缺失**：`verify` 只要求 (0, 63, 0) 是基岩；`出口传送门方块实体=false` 只表示尚未生成出口传送门，不导致 FAIL。
- **末影水晶或黑曜石数量未检查**：`endKeepRadius` 小于 47 时，`verify` 不要求黑曜石和末影水晶数量大于 0；大于等于 47 时，实体加载超时（`实体加载=timeout`）也不会因缺少末影水晶而判 FAIL。只有实体加载成功时，末影水晶缺失才会导致 FAIL。
- **石匠配置修改未立即生效**：石匠相关配置只在生成报价时读取。修改 `masonFrameCost`、`masonFrameCount`、`masonMaxTrades` 或 `masonTradeEnabled` 后，已有村民的已有报价不会立即改变；需要新生成或重新生成报价。`masonTradeEnabled=false` 也不会移除已经存在的交易。
- **世界生成配置修改后旧区块未变化**：`platformRadius`、`netherLavaDepth`、`endKeepRadius`、`endKeepIronBars` 只影响之后新生成的区块，不会补建平台、重填岩浆或清空旧末地。
- **奖励箱检查方式不对**：只有创建世界时勾选“奖励箱”，检查出生点附近没有奖励箱才有意义。
- **`/locate` 找到位置不代表方块存在**：结构数据保留，但结构中的方块会被清除，`/locate structure` 返回的位置可能为空。
