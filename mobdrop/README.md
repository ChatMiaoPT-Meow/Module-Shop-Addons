# Module-Shop Mob Drop v1.1.0（打怪掉钱 & 死亡掉星币附属）

[模块商店（Module Shop）](https://github.com/Ar-Zhe/Module-Shop) 独立附属模组，Minecraft `1.21.1` · NeoForge `21.1.x`（依赖 `Module-Shop >= 2.1.0` / 公共 API `1.9.0`，支持液态玻璃 UI 与首页小组件）。

## 功能亮点

- **自定义区间随机掉落**：支持按精确实体 ID（`minecraft:zombie`）、实体标签（`#c:bosses`）、模组命名空间（`cataclysm:*`）及生物分类兜底（`@boss` / `@monster` / `@animal` / `@all`）配置掉落区间 `[min, max]`、概率、抢夺附魔加成与优先级。
- **短期聚合入账 + 轻量 ActionBar**：默认将玩家 `3` 秒内的击杀收益合批后调用一次 `EconomyApi.addActive`，既自动兼容虚拟主货币与实体货币附属默认档位，又彻底避免高频刷怪时的聊天刷屏、流水队列塞满与全量快照风暴；玩家离线、切维或停服时自动立即结算不丢钱。
- **多层防刷怪塔保护（支持一键总开关）**：
  1. 监听 `FinalizeSpawnEvent` 标记生成来源，默认拦截 `SPAWNER`、`TRIAL_SPAWNER`、`DISPENSER`、`SPAWN_EGG`；
  2. 拦截 `FakePlayer` 以及摔死/岩浆/窒息/挤压等非真实玩家直接致死；
  3. 同区块滚动时间窗递减上限（默认 5 分钟内前 20 杀满额、21–40 杀线性衰减至 20%、超 40 杀暂停掉落，Boss 默认豁免）。
- **玩家死亡掉落星币（默认关闭，高度可自由定制）**：
  - 支持在商店侧栏「死亡掉落」管理页或指令中一键开关，自由选择 **百分比（支持小数，带可选最小保底与最大封顶）**、**固定数值**、**随机数值区间** 三种模式；
  - 支持免扣保底余额（新手保护线）、是否遵循 `keepInventory`、仅 PvP 触发、PvP 战利品按比例转给击杀者、创造/旁观/OP 免疫、免疫维度列表以及防连死冷却，并在管理界面提供实时试算预览。
- **商店侧栏可视化界面**：内置 UI v2 全皮肤自适应页面（玩家可查掉落规则与个人收益统计，OP 可直接在游戏内调整打怪掉钱、防刷怪塔、死亡掉落星币配置与重载 JSON），无 AtomLib 环境自动切回原版回退界面。

## 配置文件与指令

配置文件位于 `config/module_shop_mobdrop.json`，支持热重载。

### 打怪掉钱指令
- `/mobdrop stats`：查看个人今日/累计打怪收益统计
- `/mobdrop status`：查看当前总开关、防刷状态与聚合窗口
- `/mobdrop rules`：查看生效中的掉落规则摘要
- `/mobdrop toggle [true|false]`（OP）：开关打怪掉钱总开关
- `/mobdrop antifarm [true|false]`（OP）：一键开关防刷怪塔保护
- `/mobdrop set <target> <min> <max> [chance]`（OP）：快速添加/更新规则
- `/mobdrop remove <ruleId>`（OP）：删除指定规则
- `/mobdrop reload`（OP）：热重载 JSON 配置并同步至全体在线玩家
- `/mobdrop reset`（OP）：恢复默认配置

### 死亡掉落星币指令
- `/mobdrop death status`：查看当前死亡掉落星币规则
- `/mobdrop death toggle [true|false]`（OP）：一键开关死亡掉落星币
- `/mobdrop death mode percent <percent> [minLoss] [maxLoss]`（OP）：设为百分比掉落（可填小数及保底/封顶）
- `/mobdrop death mode fixed <amount>`（OP）：设为固定数值掉落
- `/mobdrop death mode range <minLoss> <maxLoss>`（OP）：设为随机区间掉落
- `/mobdrop death protect <balance>`（OP）：设置免扣保底余额
- `/mobdrop death pvp <true|false> [ratioPercent]`（OP）：设置 PvP 掉落星币是否转给击杀者及转移比例
- `/mobdrop death onlypvp <true|false>`（OP）：设置是否仅 PvP 死亡触发
- `/mobdrop death keepinv <true|false>`（OP）：设置是否遵循 `keepInventory`
- `/mobdrop death cooldown <seconds>`（OP）：设置连死保护冷却秒数

## 构建

```powershell
.\gradlew.bat test build -Pmodule_shop_root=../../Module-Shop
# 产物：build/libs/Module-Shop-MobDrop-1.1.0-for-NeoForge-1.21.1.jar
```
