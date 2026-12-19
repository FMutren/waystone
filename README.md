# Waystone（CraftEngine 传送石碑）

针对 **Paper/Leaf 1.21+（本机验证环境为 Leaf 26.2 + CraftEngine 26.12-SNAPSHOT）** 的传送石碑插件，前置插件为 CraftEngine（通过 `depend: [CraftEngine]` 加载）。

项目同时附带从 Waystones Fabric 模组导出的 CraftEngine 资源包 `waystone/`（放在仓库根目录的未打包文件夹中）：包含 10 种普通传送石碑、8 种同族（共享）传送石碑、合成所需物品 `warp_stone`、搜索图标物品 `search_icon` 以及 21 条合成配方；插件的默认 `config.yml` 已经配置好这些方块 ID 和搜索图标。

## 已实现的功能

- **普通传送石碑**
  - 放置后记录放置者，并默认为放置者添加一条解锁记录；
  - 任何玩家右键打开普通石碑时，会自动把自己加入该石碑的解锁列表，并以个人已解锁的普通石碑列表打开箱子界面；
  - 普通石碑的解锁记录保存在 `ws_unlocks` 表，只查询 `type = normal` 的石碑。
- **同族传送石碑**
  - 同族按配置中的 `family` 分组（默认等于 CraftEngine 方块 ID，即同一材质）；
  - 同族内全互通，不需要个人解锁；
  - 打开任意同族石碑时，列出该族全部石碑。
- **放置 / 破坏同步**
  - 监听 CraftEngine 的 `CustomBlockPlaceEvent` 和 `CustomBlockBreakEvent`；
  - 放置时写入坐标、放置者 UUID、材质（方块 ID）、名字、族；
  - 破坏时按坐标删除记录，`ws_unlocks` 通过外键和显式删除清理，**不需要遍历所有玩家**。
- **箱子界面**
  - 列表支持分页、距离排序、悬停信息（世界 / 坐标 / 族 / 距离 / 放置者 / ID）；
  - 图标 `icon` 支持原版材质名或 CraftEngine 自定义物品 ID（如 `myitems:oak_waystone_icon`，含冒号即按 CE 物品解析；也可用 `ce:` 前缀强制按 CE 物品解析）；
  - CE 图标通过 `CraftEngineItems.byId(id).buildBukkitItem()` 生成，找不到或生成失败时回退到默认原版图标并记录一次警告；
  - 底部按钮：上一页、页码、搜索（命名牌）、清除搜索（有搜索词时出现）、关闭、下一页；
  - 点击列表中的石碑发起发送请求。
- **铁砧搜索**
  - 点击命名牌按钮后打开自定义铁砧界面；
  - 在铁砧重命名框输入文字，**点击结果槽取走结果物品（左键/Shift 左键）即完成搜索**；
  - 清空文字后点击结果确认可清除搜索；
  - ESC 关闭铁砧会回到原来的箱子界面并保留原来的搜索词/页码；
  - 界面所有点击、拖拽、创造模式中键均被取消，防止物品被拿走或塞入。
  - 搜索匹配名字、材质、世界、坐标、放置者名字（不区分大小写）。
- **传送**
  - 使用 Paper/Leaf 的异步区块加载和 `teleportAsync`；
  - **优先传送到石碑周围的 8 格**（四正向 + 四斜向，先与石碑同一层，再高一/两格），全部不可用时才尝试石碑正上方；
  - 传送到安全落点前检查脚下是否实心、头顶是否有两格空间，排除液体、火、仙人掌等；
  - 传送前校验坐标上的方块是否仍是同一 CraftEngine 传送石碑（未激活/已激活方块均识别），失效则清理记录并提示；
  - 冷却时间可配置，传送期间防止重复发起；
  - 传送出发/到达时播放末影人传送音效与传送门/末地烛粒子。
- **解锁与激活状态**
  - 普通传送石碑有“未激活（灰色符文）”和“已激活（彩色符文）”两种 CE 方块：`waystones:<variant>` 与 `waystones:<variant>_active`；
  - 放置后为未激活状态，长按打开界面时（或玩家首次解锁时）自动切换为已激活方块并保留在世界中；
  - 解锁/首次激活播放原版 `PLAYER_LEVELUP` 方块音效（音量放大到 0.8）并伴随末地烛/快乐村民粒子；后续玩家首次解锁同一石碑时也会播放解锁音效；
  - 原版模组的符文颜色是逐玩家客户端渲染；CraftEngine 静态方块无法逐玩家区分，这里用石碑全局“未激活/已激活”近似保留状态变化。
- **传送石物品长按右键**
  - 普通传送石碑和同族/共享传送石的方块本身都是**右键立即打开**箱子界面，不需要长按；
  - 合成所需的物品**传送石**（默认 CraftEngine 物品 `waystones:warp_stone`，可在 `settings.warp-stone-item` 修改）使用 CE 的 `minecraft:consumable` 组件（`waystone/configuration/item/waystones.yml` 中配置为 `consume_seconds: 5.0`、`animation: bow`）来维持“使用中”状态；插件每 tick 检查正在使用传送石的玩家，长按满 `settings.hold-right-click-millis`（默认 2000 毫秒）后先 `clearActiveItem()` 并向该玩家的客户端发送同步包退出“使用中”状态，再打开标题为“传送石”的个人已解锁普通传送石碑选择界面（`PlayerItemConsumeEvent` 仅作兜底取消，正常不会触发）；由于停止发生在 CE 完成时间（5 秒）之前，客户端不会到达“吃完食物”的时刻，因此没有吃食物的音效与粒子；物品不会被消耗；单击只会显示动作栏提示“长按右键使用传送石…”；
  - 传送石物品配置了 `minecraft:max_stack_size: 1`，不可堆叠；
  - 冷却**只由插件**控制：`settings.warp-stone-cooldown-seconds`（默认 300 秒）。只打开列表查看、不传送**不会**进入冷却；只有从传送石列表成功传送到目标后才开始冷却（从传送石碑方块打开的列表传送不计入传送石冷却）。冷却期间再按住右键会立即被停止并提示“传送石冷却中，请 X 秒后再试。”，不会打开界面；CE 物品里**不要**再写 `use_cooldown`（插件会取消物品消耗，取消后原版/CE 的冷却不会生效，写在那里只会造成误解）。
- **命名与搜索**
  - 打开传送石碑界面的顶部标题直接显示这块石碑当前的名称（`gui.title-normal` / `gui.title-family` 默认都是 `§8%name%`）：未改名时是配置中的名称（如“铜制共享石碑”、“苔石传送石碑”），用命名牌重命名后自动显示自定义名称；不再有“同族传送石碑 ·”或“普通传送石碑”之类的前缀；
  - 搜索按钮改为 CraftEngine 自定义物品 `waystones:search_icon`（使用提供的 16×16 搜索图标；可通过 `gui.button-search-item` 修改），铁砧搜索的输入槽也使用该图标；
  - 如果打开的传送石碑是**玩家本人放置**的，底部会多出**命名牌按钮**；点击进入铁砧命名界面，输入新名称并取走结果物品即完成改名（写回数据库并刷新列表）；
  - 非放置者看不到命名按钮，确认改名时还会再次校验放置者身份；
  - 打开石碑界面时默认**隐藏正在交互的这个传送点**（`settings.hide-self-waystone: true`）。
- **两格碰撞（屏障辅助）**
  - 导出的石碑视觉模型是两格高，但 CraftEngine 方块本身只占一格；插件在石碑正上方放置一个不可见、不可推动、抗爆炸的屏障方块作为第二格碰撞体；
  - 放置时检查上方是否为空，空间不足会取消放置并提示；放下后自动补上屏障；
  - 破坏基石方块或发生爆炸时同步移除上方屏障；创造模式直接破坏上方屏障会连带移除基石方块并掉落物品（受权限保护约束）；
  - 右键上方屏障与右键基石一样会打开传送界面；基石被外部方式移除后，右键残留屏障会清理映射记录。
- **权限保护（`protection.yml` 单独配置）**
  - 放置模式：`everyone` / `permission`（+ 权限节点）；
  - 破坏规则：`owner`（默认，仅放置者）/ `permission` / `everyone`；
  - 按世界（`worlds`）和按材质/方块 ID（`materials`）单独覆盖；
  - 优先级：`admin-bypass` 权限 > 世界规则 > 材质规则 > 默认规则；
  - 管理员绕过权限节点默认 `waystone.admin.bypass`。
- **命令**
  - `/waystone reload`：重新加载 `config.yml` 和 `protection.yml`（需要 `waystone.admin`）。

## 数据库

默认使用 SQLite，文件在 `plugins/Waystone/waystone.db`，驱动已打包进插件 jar，无需额外安装或下载。

- `ws_waystones`：`id`、`type`（normal/family）、`family`、`material`（CraftEngine 方块 ID）、`world`、`x`、`y`、`z`、`owner_uuid`、`owner_name`、`name`、`created_at`
  - 唯一约束：`(world, x, y, z)`；主键为自增 `id`，**不以坐标或玩家 UUID 为主键**。
- `ws_unlocks`：`player_uuid`、`waystone_id`、`unlocked_at`，联合主键，外键 `ON DELETE CASCADE`；只对普通石碑使用。

所有数据库读写都在单独的 `Waystone-DB` 线程上执行，事件回调中不直接做阻塞 SQL；启动时会把全部石碑加载到内存索引（按坐标和 ID）用于快速校验与删除。

## 目录结构

- `src/main/java/top/fmutren/waystone/`：源码
  - `config/` 主配置与保护配置
  - `data/` 模型与 SQLite 仓库
  - `service/` 管理器、保护、传送
  - `gui/` 箱子界面与铁砧搜索
  - `listener/` CraftEngine 方块事件
- `src/main/resources/`：`plugin.yml`、`config.yml`、`protection.yml`
- `waystone/`：放在仓库根目录的 CraftEngine 资源包文件夹（未打包；`pack.yml`、`configuration/`、`resourcepack/`、`licenses/`）
- `tools/export_ce_waystones.py`：从 Waystones Fabric 资源重新生成 `waystone/` 的脚本（需要 Pillow）
- `libs/`：编译期依赖（Leaf API、CraftEngine、Adventure、SQLite 等），随仓库提供以便直接构建；`sqlite-jdbc.jar` 会被打进产物。
- `build.ps1`：编译和打包脚本
- `build/libs/waystone-1.0.0.jar`：构建产物

## 随附的 CraftEngine 资源包（waystone）

导出范围（源资源来自 `waystones-fabric-26.2-26.2.0.16`）：

- 10 种普通传送石碑：`andesite_waystone`、`mossy_andesite_waystone`、`sandstone_waystone`、`blackstone_waystone`、`deepslate_waystone`、`end_stone_waystone`、`red_nether_bricks_waystone`、`purpur_waystone`、`prismarine_waystone`、`mud_bricks_waystone`（每种另有 `_active` 激活态方块，共 20 个普通石碑方块）
- 8 种同族/共享传送石碑：`copper_sharestone`、`prismarine_sharestone`、`gold_sharestone`、`diamond_sharestone`、`amethyst_sharestone`、`lapis_sharestone`、`emerald_sharestone`、`redstone_sharestone`
- 配方依赖的物品 `warp_stone`（原版配方需要它作为材料；不可堆叠，带 `consumable` 组件用于维持长按使用状态，不含 `use_cooldown`）
- 搜索图标物品 `waystones:search_icon`（插件搜索按钮/铁砧搜索输入槽使用，文件来自 `tools/search_icon.png`）
- 21 条合成配方：`warp_stone`、上述 10 个石碑、8 个共享石碑，以及 2 个苔石转换配方（苔石/藤蔓 + 安山岩传送石碑 → 苔石传送石碑）
- 没有导出：portstone、warp plate、warp portal、卷轴等非需求内容；`ruined_sharestone` 在原版已从模组移除，也未导出。

实现说明：

- 原版传送石碑是两格高结构（`half=lower/upper`）。这里把 `bottom` + 上移 16 像素的 `top` + 符文叠加层合并成一个 32 像素高的单格模型，由单格方块一次渲染；**碰撞由插件在正上方补放的屏障方块补足第二格**（见上文“两格碰撞”），因此视觉与实际碰撞均为两格高。
- 普通传送石碑导出了未激活/已激活两套贴图与模型：未激活**完全不带符文（一点字都没有，只有纯石碑）**；已激活用各材质原版符文颜色；`_active` 方块不带物品，破坏时掉落对应基础物品。
- 共享石碑的符文在原版通过染色实现，这里按原版物品模型的颜色值烘焙成各材质独立的符文贴图。
- 方块设置包含 `push_reaction: block`，避免活塞推动方块导致屏障错位。
- 方块与物品 ID 均为 `waystones:<name>`，统一在命名空间 `waystones` 下，直接对应插件配置。
- 所有模型中的 `cullface` 已移除，避免两格高度模型放在单格方块中时被错误剔除面。
- 方块底层视觉状态使用 `auto_state: leaves`（透明、不遮挡、满方块碰撞的原版树叶状态），并设置 `can_occlude: false`、`is_view_blocking: false`、`is_suffocating: false`、`is_redstone_conductor: false`、`use_shape_for_light_occlusion: false`、`propagate_skylight: true`；这样不会因为视觉状态是实心方块而剔除相邻方块的面，修复了模型较细时出现“透视（X-ray）”的问题，同时保留满方块碰撞。CraftEngine 会自动分配未使用的树叶状态并在生成的资源包里写入 blockstate 覆盖。
- 如果服务器之前加载过旧版资源包，CraftEngine 的视觉状态缓存会检测当前缓存状态不符合 `leaves` 组要求并重新分配；更新资源包后执行 `/ce reload` 和资源包工作流即可生效。

重新生成导出的资源包（在项目目录下执行，`python` 需有 Pillow）：

```powershell
python tools/export_ce_waystones.py "<Waystones-Fabric-资源目录>/assets/waystones" "waystone"
```

## 安装

1. 把 `build/libs/waystone-1.0.0.jar` 放入服务器的 `plugins/`。
2. 把仓库根目录的 `waystone/` 整个文件夹复制到服务器的 `plugins/CraftEngine/resources/waystone/`（本仓库只提供未打包的文件夹版本，不放压缩包）。
3. 启动服务器或执行 `/ce reload`，然后运行资源包工作流（默认配置里是 `/ce workflow default`，或按你的 CraftEngine 配置重新生成资源包）让客户端下载到新模型/贴图。
4. 首次启动 Waystone 会在 `plugins/Waystone/` 生成 `config.yml`、`protection.yml` 和 `waystone.db`。默认 `config.yml` 已经包含随附资源包的 18 种基础方块 ID（10 普通 + 8 同族，普通石碑另有自动派生的 `_active` 激活态 ID）以及 CE 物品图标，通常无需再改。如果你的服务器此前已经生成过旧版 `config.yml`，删除旧文件或把新的 `waystones` 节点合并进去后执行 `/waystone reload`（旧的普通石碑配置即使没有 `active-block`，也会默认推导为 `<blockId>_active`）。

默认配置示例（节选）：

```yaml
waystones:
  waystones:andesite_waystone:
    type: normal
    name: "传送石碑"
    icon: "waystones:andesite_waystone"
  waystones:copper_sharestone:
    type: family
    family: "copper"
    name: "铜制共享石碑"
    icon: "waystones:copper_sharestone"
```

- `type: normal`：普通石碑，需要个人解锁；右键打开时自动解锁自己。
- `type: family`：同族石碑，`family` 相同的全部互通；`family` 不填时默认等于方块 ID。
- `icon`：可以是原版材质名，也可以是 CraftEngine 自定义物品 ID；`icons.normal` / `icons.family` 同理。
- 方块/物品 ID 必须与 CraftEngine 中定义的完全一致（小写，带命名空间）。

5. `/waystone reload` 可重载 `config.yml` 和 `protection.yml`（不会重载数据库，也不需要重启以重读 `waystone.db` 中已有的记录，但如果改动了 `database-file` 路径需要重启）。

## 构建

本机环境：JDK 25，PowerShell。在本目录执行：

```powershell
.\build.ps1
```

产物位于 `build/libs/waystone-1.0.0.jar`。脚本直接用 `javac` 编译（避免本机 Gradle 的 native-platform 问题），编译依赖来自 `libs/`，并将 `sqlite-jdbc.jar` 解包合并进最终插件 jar。

## 已知限制（当前 MVP 范围）

1. **他人破坏的同步**：玩家通过 CraftEngine 方块破坏事件破坏时会同步删除；但爆炸、活塞、WorldEdit、结构替换、区块外编辑等非玩家事件不会监听。这类情况下数据库会留下“孤儿记录”，在有人尝试传送时会校验并自动清理；右键点击还会懒注册/覆盖缺失或不一致的石碑记录。
2. **普通石碑的解锁方式**：目前是“打开（右键交互）即解锁自己”；没有单独的发物品/解锁命令或消耗机制。
3. **名字**：每块石碑的名字在放置时取配置中该方块类型的 `name`，暂不支持单独改名（所有同类型石碑同名）。搜索同时支持世界、坐标、放置者和材质。
4. **数据库**：目前只实现 SQLite，适合单服；多服共享或 MySQL/MariaDB 需要另行扩展（表结构已经是单表 + 类型 + 解锁关系表，不按族分表）。
5. **界面**：箱子界面每页显示 `rows * 9 - 9` 项（默认 6 行即 45 项）；铁砧搜索依赖 Paper/Leaf `AnvilInventory#getRenameText()`，该 API 在 26.2 中标记为“待移除”，若未来版本删除需要改用其他输入方案。
6. **权限插件**：使用 Bukkit `hasPermission`，可与 LuckPerms 等权限插件配合；未实现与 Residence/WorldGuard 的联动钩子。
7. **导出的传送石碑模型与屏障**：视觉模型为单格方块渲染的 32 像素高模型，第二格碰撞通过插件放置的屏障实现；WorldEdit、结构生成、活塞等外部方式移除基石时可能留下屏障残留（玩家右键残留屏障或再次传送校验会尝试清理；爆炸事件已处理）。若需要两个真正独立的 CE 方块（例如上下半块分别可被保护插件识别），需要进一步扩展双方块逻辑。
8. **箱子界面与玩家背包**：原版箱子容器界面固定会在下方显示玩家背包区域；当前插件已取消底部背包的点击、拖拽和创造模式中键，但无法仅用服务端 API 视觉隐藏该区域。要做到完全不显示玩家背包，需要改用 Paper Dialog 等非容器界面（会失去箱子物品图标/命名牌/栓绳按钮形式）或客户端模组/资源包方案。
9. **符文状态**：未激活/已激活是整块石碑的全局视觉状态，不是原版模组那样按每个玩家客户端分别渲染不同符文颜色，属于 CraftEngine 静态模型下的近似实现。
10. **传送石物品长按与冷却**：使用 CE 物品的 `minecraft:consumable` 组件长时间维持“使用中”状态，插件在到达长按时长（`settings.hold-right-click-millis`，默认 2 秒）后调用 `clearActiveItem()` 并同步客户端退出使用状态、打开界面，物品不会被消耗，也不会在背包背景里继续显示传送石被使用。`consume_seconds`（导出脚本默认 5 秒）必须大于长按时长，且设置后需重新 `/ce reload` 并让客户端更新资源包。冷却只由插件配置 `settings.warp-stone-cooldown-seconds`（默认 300 秒）控制，并且只在从传送石列表**成功传送**后开始计时（只打开/关闭列表不进入冷却）；不要依赖 CE 的 `use_cooldown`（传送石消耗被插件取消，CE 冷却不会生效）。冷却期间不允许打开传送列表，并会提示剩余秒数。

## 已做的验证

- `javac --release 25` 编译通过（20 个源文件）。
- 产物 `waystone-1.0.0.jar` 包含 `plugin.yml`、配置、全部类与内嵌 SQLite JDBC（含 Windows/Linux/macOS 原生库）。
- 仓库层集成测试通过：普通石碑解锁关系、同族列表、同坐标替换、删除级联清理解锁记录；用打包后的 fat jar 单独运行也通过。
- 在独立的 Leaf 26.2 + CraftEngine 26.12-SNAPSHOT 测试服务器上启动成功：
  - 导出的 `waystone` 资源包被 CraftEngine 加载：`waystones` 包、28 个方块（18 基础 + 10 激活态）、20 个自定义物品（18 个石碑 + `warp_stone` + `search_icon`）和 21 条配方均无报错；
  - 通过 RCON 触发 `ce workflow default`，资源包生成、校验、压缩和上传全部成功；
  - 新增激活态方块（28 个方块）、搜索图标、`warp_stone` 不可堆叠与 consumable 长按组件后重新编译并在测试服加载通过：Waystone 正常启用并配置 18 种传送石碑方块，CraftEngine 加载 28 个方块、47 个物品（含默认物品）和 21 条配方；
  - Waystone 1.0.0 正常启用，日志显示“已配置 18 种传送石碑方块”；`depend: [CraftEngine]` 依赖解析、事件监听器注册和数据库初始化均无异常；
  - 已通过 RCON 执行 `waystone reload`，确认命令和配置重载正常；
  - 已生成首次运行的 `config.yml`、`protection.yml`、`waystone.db`。
- 传送石冷却修复：CE 的 `use_cooldown` 已移除，改为 `consume_seconds: 5.0` 仅维持使用状态；插件在长按满 2 秒时提前 `clearActiveItem()` 并同步客户端停止使用，冷却期间一检测到使用即停止并提示、不打开界面；冷却改为只有从传送石列表成功传送到目标后才开始计时（只看列表不传送不进入冷却），编译与资源包重新导出均通过。
- **尚未做**：连接真实客户端做“放置/合成方块 → 打开箱子界面 → 翻页/铁砧搜索 → 点击传送”的完整实机交互测试；以及验证两格碰撞屏障和 32 像素单格模型在游戏客户端里的实际观感（需要游戏客户端加载资源包）。
