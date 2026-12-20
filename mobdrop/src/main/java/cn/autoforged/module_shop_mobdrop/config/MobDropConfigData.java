package cn.autoforged.module_shop_mobdrop.config;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;

/**
 * 打怪掉钱附属配置数据模型（对应 {@code config/module_shop_mobdrop.json}）。
 *
 * <p>纯数据 + NBT 编解码 + 规范化校验，不依赖客户端类。
 */
public final class MobDropConfigData {
    public static final int CURRENT_SCHEMA = 1;
    public static final long DEFAULT_MAX_SINGLE_DROP = 1_000_000L;

    public int schemaVersion = CURRENT_SCHEMA;
    /** 打怪掉钱总开关。 */
    public boolean enabled = true;
    /** 短期聚合入账窗口（秒）：0 表示立即入账，默认 3 秒合批一次避免发包/聊天刷屏。 */
    public int aggregateWindowSeconds = 3;
    /** 击杀时是否通过轻量 ActionBar（不刷聊天栏）展示单次与待入账提示。 */
    public boolean showActionBar = true;
    /** 全局默认抢夺附魔每级增幅（0.15 = 每级 +15%，0 = 关闭）。 */
    public double defaultLootingBonusPerLevel = 0.15D;
    /** 单次掉落金额安全封顶。 */
    public long maxSingleDrop = DEFAULT_MAX_SINGLE_DROP;

    public AntiFarmConfig antiFarm = new AntiFarmConfig();
    public DeathLossConfig deathLoss = new DeathLossConfig();
    public List<MobDropRule> rules = new ArrayList<>();

    /** 玩家死亡掉落星币配置（默认关闭，支持百分比 / 固定数值 / 随机区间及多项自由化约束）。 */
    public static final class DeathLossConfig {
        /** 死亡掉落星币总开关（默认关闭）。 */
        public boolean enabled = false;
        /** 掉落模式：{@code PERCENT}（余额百分比）、{@code FIXED}（固定数值）、{@code RANGE}（随机数值区间）。 */
        public String mode = "PERCENT";
        /** 百分比模式下的掉落比例（0.0 ~ 100.0，支持小数，如 10.0 = 10%）。 */
        public double percent = 10.0D;
        /** 固定模式下的掉落星币数量。 */
        public long fixedAmount = 50L;
        /** PERCENT 模式作为最小保底（0 = 不设）；RANGE 模式作为随机下限。 */
        public long minLoss = 0L;
        /** PERCENT 模式作为单次封顶（0 = 不封顶）；RANGE 模式作为随机上限。 */
        public long maxLoss = 0L;
        /** 免扣保底余额：余额不超过该值时不掉钱，扣除后也绝不低于该值。 */
        public long protectedBalance = 0L;
        /** 是否遵循世界规则 {@code keepInventory}（开启后死亡不掉落时不扣星币）。 */
        public boolean respectKeepInventory = true;
        /** 是否仅 PvP（被其他玩家击杀）死亡时才触发掉钱。 */
        public boolean onlyPvp = false;
        /** PvP 击杀时是否将扣除的星币按 {@link #pvpTransferRatio} 比例转给击杀者（关闭则直接系统回收）。 */
        public boolean pvpTransferToKiller = false;
        /** PvP 转给击杀者的比例（0.0 ~ 1.0，默认 1.0 = 100%，低于 1.0 时差额由系统回收防对刷）。 */
        public double pvpTransferRatio = 1.0D;
        /** 创造 / 旁观模式免疫死亡掉钱。 */
        public boolean exemptCreativeSpectator = true;
        /** 管理员（OP 等级 2）免疫死亡掉钱。 */
        public boolean exemptOps = false;
        /** 防连死守尸连环扣款冷却（秒，0 = 关闭）。 */
        public int cooldownSeconds = 0;
        /** 扣除星币后是否向玩家发送聊天提示。 */
        public boolean sendChatNotice = true;
        /** 免疫死亡掉钱的维度 ID 列表（如 {@code minecraft:the_end}）。 */
        public List<String> exemptDimensions = new ArrayList<>();

        public DeathLossConfig copy() {
            DeathLossConfig c = new DeathLossConfig();
            c.enabled = this.enabled;
            c.mode = this.mode;
            c.percent = this.percent;
            c.fixedAmount = this.fixedAmount;
            c.minLoss = this.minLoss;
            c.maxLoss = this.maxLoss;
            c.protectedBalance = this.protectedBalance;
            c.respectKeepInventory = this.respectKeepInventory;
            c.onlyPvp = this.onlyPvp;
            c.pvpTransferToKiller = this.pvpTransferToKiller;
            c.pvpTransferRatio = this.pvpTransferRatio;
            c.exemptCreativeSpectator = this.exemptCreativeSpectator;
            c.exemptOps = this.exemptOps;
            c.cooldownSeconds = this.cooldownSeconds;
            c.sendChatNotice = this.sendChatNotice;
            c.exemptDimensions = new ArrayList<>(this.exemptDimensions == null ? List.of() : this.exemptDimensions);
            return c;
        }

        public void sanitize() {
            String m = this.mode == null ? "PERCENT" : this.mode.trim().toUpperCase(Locale.ROOT);
            if (!"PERCENT".equals(m) && !"FIXED".equals(m) && !"RANGE".equals(m)) {
                m = "PERCENT";
            }
            this.mode = m;
            if (Double.isNaN(this.percent) || Double.isInfinite(this.percent)) {
                this.percent = 10.0D;
            }
            this.percent = Math.max(0.0D, Math.min(100.0D, Math.round(this.percent * 100.0D) / 100.0D));
            this.fixedAmount = Math.max(0L, this.fixedAmount);
            this.minLoss = Math.max(0L, this.minLoss);
            this.maxLoss = Math.max(0L, this.maxLoss);
            if ("RANGE".equals(this.mode) && this.maxLoss < this.minLoss) {
                long tmp = this.minLoss;
                this.minLoss = this.maxLoss;
                this.maxLoss = tmp;
            } else if ("PERCENT".equals(this.mode) && this.maxLoss > 0L && this.maxLoss < this.minLoss) {
                this.maxLoss = this.minLoss;
            }
            this.protectedBalance = Math.max(0L, this.protectedBalance);
            if (Double.isNaN(this.pvpTransferRatio) || Double.isInfinite(this.pvpTransferRatio)) {
                this.pvpTransferRatio = 1.0D;
            }
            this.pvpTransferRatio = Math.max(0.0D, Math.min(1.0D, this.pvpTransferRatio));
            this.cooldownSeconds = Math.max(0, Math.min(86_400, this.cooldownSeconds));
            if (this.exemptDimensions == null) {
                this.exemptDimensions = new ArrayList<>();
            }
            Set<String> dims = new LinkedHashSet<>();
            for (String d : this.exemptDimensions) {
                if (d != null && !d.isBlank()) {
                    dims.add(d.trim().toLowerCase(Locale.ROOT));
                }
            }
            this.exemptDimensions = new ArrayList<>(dims);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("enabled", this.enabled);
            tag.putString("mode", this.mode);
            tag.putDouble("percent", this.percent);
            tag.putLong("fixedAmount", this.fixedAmount);
            tag.putLong("minLoss", this.minLoss);
            tag.putLong("maxLoss", this.maxLoss);
            tag.putLong("protectedBalance", this.protectedBalance);
            tag.putBoolean("respectKeepInventory", this.respectKeepInventory);
            tag.putBoolean("onlyPvp", this.onlyPvp);
            tag.putBoolean("pvpTransferToKiller", this.pvpTransferToKiller);
            tag.putDouble("pvpTransferRatio", this.pvpTransferRatio);
            tag.putBoolean("exemptCreativeSpectator", this.exemptCreativeSpectator);
            tag.putBoolean("exemptOps", this.exemptOps);
            tag.putInt("cooldownSeconds", this.cooldownSeconds);
            tag.putBoolean("sendChatNotice", this.sendChatNotice);
            ListTag dims = new ListTag();
            for (String d : this.exemptDimensions) {
                dims.add(StringTag.valueOf(d));
            }
            tag.put("exemptDimensions", dims);
            return tag;
        }

        public static DeathLossConfig fromTag(CompoundTag tag) {
            DeathLossConfig c = new DeathLossConfig();
            if (tag == null || tag.isEmpty()) {
                return c;
            }
            c.enabled = tag.getBooleanOr("enabled", false);
            if (tag.contains("mode")) {
                c.mode = tag.getStringOr("mode", "PERCENT");
            }
            if (tag.contains("percent")) {
                c.percent = tag.getDoubleOr("percent", 10.0D);
            }
            if (tag.contains("fixedAmount")) {
                c.fixedAmount = tag.getLongOr("fixedAmount", 50L);
            }
            c.minLoss = tag.getLongOr("minLoss", 0L);
            c.maxLoss = tag.getLongOr("maxLoss", 0L);
            c.protectedBalance = tag.getLongOr("protectedBalance", 0L);
            c.respectKeepInventory = tag.getBooleanOr("respectKeepInventory", true);
            c.onlyPvp = tag.getBooleanOr("onlyPvp", false);
            c.pvpTransferToKiller = tag.getBooleanOr("pvpTransferToKiller", false);
            c.pvpTransferRatio = tag.getDoubleOr("pvpTransferRatio", 1.0D);
            c.exemptCreativeSpectator = tag.getBooleanOr("exemptCreativeSpectator", true);
            c.exemptOps = tag.getBooleanOr("exemptOps", false);
            c.cooldownSeconds = tag.getIntOr("cooldownSeconds", 0);
            c.sendChatNotice = tag.getBooleanOr("sendChatNotice", true);
            if (tag.get("exemptDimensions") instanceof ListTag list) {
                c.exemptDimensions.clear();
                for (int i = 0; i < list.size(); i++) {
                    list.getString(i).ifPresent(c.exemptDimensions::add);
                }
            }
            c.sanitize();
            return c;
        }
    }

    /** 多层防刷怪塔保护配置（{@link #enabled} 为一键总开关）。 */
    public static final class AntiFarmConfig {
        /** 防刷怪塔总开关：关闭后跳过全部防刷拦截。 */
        public boolean enabled = true;
        /** 第 1 层：是否按生成来源拦截（刷怪笼、试炼刷怪笼、发射器、刷怪蛋等）。 */
        public boolean blockSpawnerMobs = true;
        public List<String> blockedSpawnTypes = new ArrayList<>(List.of(
                "SPAWNER", "TRIAL_SPAWNER", "DISPENSER", "SPAWN_EGG", "SPAWN_ITEM_USE"
        ));
        /** 第 2 层 A：拦截假人（FakePlayer / 机械手等自动化击杀）。 */
        public boolean blockFakePlayers = true;
        /** 第 2 层 B：要求真实玩家直接击杀（含玩家射出的投射物与驯服宠物；拦截摔死/岩浆/窒息/挤压等环境致死）。 */
        public boolean requireDirectPlayerKill = true;
        /** 第 3 层：同区块滚动时间窗频次递减与上限。 */
        public boolean chunkDiminishingEnabled = true;
        /** 滚动统计时间窗（秒），默认 300 秒（5 分钟）。 */
        public int chunkWindowSeconds = 300;
        /** 窗口内满额收益击杀数（前 N 杀 100%）。 */
        public int chunkFullKills = 20;
        /** 窗口内收益上限击杀数（超过后暂停本区块掉落；在 fullKills..maxKills 之间线性衰减至 chunkMinRate）。 */
        public int chunkMaxKills = 40;
        /** 衰减期保底系数（0.0 ~ 1.0，默认 0.20）。 */
        public double chunkMinRate = 0.20D;
        /** 区块统计半径（0 = 当前单区块 16×16，1 = 周围 3×3 区块，最大 2）。 */
        public int chunkRadius = 0;
        /** Boss 生物是否豁免同区块递减与上限。 */
        public boolean exemptBossFromChunkLimit = true;

        public AntiFarmConfig copy() {
            AntiFarmConfig c = new AntiFarmConfig();
            c.enabled = this.enabled;
            c.blockSpawnerMobs = this.blockSpawnerMobs;
            c.blockedSpawnTypes = new ArrayList<>(this.blockedSpawnTypes == null ? List.of() : this.blockedSpawnTypes);
            c.blockFakePlayers = this.blockFakePlayers;
            c.requireDirectPlayerKill = this.requireDirectPlayerKill;
            c.chunkDiminishingEnabled = this.chunkDiminishingEnabled;
            c.chunkWindowSeconds = this.chunkWindowSeconds;
            c.chunkFullKills = this.chunkFullKills;
            c.chunkMaxKills = this.chunkMaxKills;
            c.chunkMinRate = this.chunkMinRate;
            c.chunkRadius = this.chunkRadius;
            c.exemptBossFromChunkLimit = this.exemptBossFromChunkLimit;
            return c;
        }

        public void sanitize() {
            if (this.blockedSpawnTypes == null) {
                this.blockedSpawnTypes = new ArrayList<>();
            }
            Set<String> normalized = new LinkedHashSet<>();
            for (String s : this.blockedSpawnTypes) {
                if (s != null && !s.isBlank()) {
                    normalized.add(s.trim().toUpperCase(Locale.ROOT));
                }
            }
            this.blockedSpawnTypes = new ArrayList<>(normalized);
            this.chunkWindowSeconds = Math.max(10, Math.min(3600, this.chunkWindowSeconds));
            this.chunkFullKills = Math.max(1, Math.min(10000, this.chunkFullKills));
            this.chunkMaxKills = Math.max(this.chunkFullKills, Math.min(50000, this.chunkMaxKills));
            if (Double.isNaN(this.chunkMinRate) || Double.isInfinite(this.chunkMinRate)) {
                this.chunkMinRate = 0.20D;
            }
            this.chunkMinRate = Math.max(0.0D, Math.min(1.0D, this.chunkMinRate));
            this.chunkRadius = Math.max(0, Math.min(2, this.chunkRadius));
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("enabled", this.enabled);
            tag.putBoolean("blockSpawnerMobs", this.blockSpawnerMobs);
            ListTag spawnList = new ListTag();
            for (String s : this.blockedSpawnTypes) {
                spawnList.add(StringTag.valueOf(s));
            }
            tag.put("blockedSpawnTypes", spawnList);
            tag.putBoolean("blockFakePlayers", this.blockFakePlayers);
            tag.putBoolean("requireDirectPlayerKill", this.requireDirectPlayerKill);
            tag.putBoolean("chunkDiminishingEnabled", this.chunkDiminishingEnabled);
            tag.putInt("chunkWindowSeconds", this.chunkWindowSeconds);
            tag.putInt("chunkFullKills", this.chunkFullKills);
            tag.putInt("chunkMaxKills", this.chunkMaxKills);
            tag.putDouble("chunkMinRate", this.chunkMinRate);
            tag.putInt("chunkRadius", this.chunkRadius);
            tag.putBoolean("exemptBossFromChunkLimit", this.exemptBossFromChunkLimit);
            return tag;
        }

        public static AntiFarmConfig fromTag(CompoundTag tag) {
            AntiFarmConfig c = new AntiFarmConfig();
            if (tag == null) {
                return c;
            }
            c.enabled = tag.getBooleanOr("enabled", true);
            c.blockSpawnerMobs = tag.getBooleanOr("blockSpawnerMobs", true);
            if (tag.get("blockedSpawnTypes") instanceof ListTag list) {
                c.blockedSpawnTypes.clear();
                for (int i = 0; i < list.size(); i++) {
                    list.getString(i).ifPresent(c.blockedSpawnTypes::add);
                }
            }
            c.blockFakePlayers = tag.getBooleanOr("blockFakePlayers", true);
            c.requireDirectPlayerKill = tag.getBooleanOr("requireDirectPlayerKill", true);
            c.chunkDiminishingEnabled = tag.getBooleanOr("chunkDiminishingEnabled", true);
            c.chunkWindowSeconds = tag.getIntOr("chunkWindowSeconds", 300);
            c.chunkFullKills = tag.getIntOr("chunkFullKills", 20);
            c.chunkMaxKills = tag.getIntOr("chunkMaxKills", 40);
            c.chunkMinRate = tag.getDoubleOr("chunkMinRate", 0.20D);
            c.chunkRadius = tag.getIntOr("chunkRadius", 0);
            c.exemptBossFromChunkLimit = tag.getBooleanOr("exemptBossFromChunkLimit", true);
            c.sanitize();
            return c;
        }
    }

    /** 单条掉落规则。 */
    public static final class MobDropRule {
        /** 稳定唯一规则 ID（用于编辑/删除/去重）。 */
        public String id = "";
        /**
         * 匹配目标：
         * <ul>
         *     <li>精确实体 ID：{@code minecraft:zombie}</li>
         *     <li>实体标签：{@code #c:bosses} / {@code #minecraft:raiders}</li>
         *     <li>模组命名空间：{@code cataclysm:*}</li>
         *     <li>内置分类兜底：{@code @boss} / {@code @monster} / {@code @animal} / {@code @all}</li>
         * </ul>
         */
        public String target = "";
        /** 可选展示名（留空时客户端自动按实体名/规则文案显示）。 */
        public String displayName = "";
        public long minAmount = 1L;
        public long maxAmount = 5L;
        /** 掉落触发概率（0.0 ~ 1.0）。 */
        public double chance = 1.0D;
        /** 抢夺每级增幅：< 0 继承全局 {@code defaultLootingBonusPerLevel}，0 表示不受抢夺影响。 */
        public double lootingBonus = -1.0D;
        public boolean enabled = true;
        /** 是否豁免防刷怪塔拦截（例如世界 Boss）。 */
        public boolean bypassAntiFarm = false;
        /** 同匹配层级内的优先级（越高越先命中）。 */
        public int priority = 0;

        public MobDropRule() {
        }

        public MobDropRule(String id, String target, String displayName,
                           long minAmount, long maxAmount, double chance,
                           double lootingBonus, boolean enabled, boolean bypassAntiFarm, int priority) {
            this.id = id;
            this.target = target;
            this.displayName = displayName;
            this.minAmount = minAmount;
            this.maxAmount = maxAmount;
            this.chance = chance;
            this.lootingBonus = lootingBonus;
            this.enabled = enabled;
            this.bypassAntiFarm = bypassAntiFarm;
            this.priority = priority;
        }

        public MobDropRule copy() {
            return new MobDropRule(id, target, displayName, minAmount, maxAmount,
                    chance, lootingBonus, enabled, bypassAntiFarm, priority);
        }

        public void sanitize() {
            this.target = this.target == null ? "" : this.target.trim().toLowerCase(Locale.ROOT);
            this.displayName = this.displayName == null ? "" : this.displayName.trim();
            this.id = sanitizeRuleId(this.id, this.target);
            if (this.minAmount < 0L) {
                this.minAmount = 0L;
            }
            if (this.maxAmount < 0L) {
                this.maxAmount = 0L;
            }
            if (this.maxAmount < this.minAmount) {
                long tmp = this.minAmount;
                this.minAmount = this.maxAmount;
                this.maxAmount = tmp;
            }
            if (Double.isNaN(this.chance) || Double.isInfinite(this.chance)) {
                this.chance = 1.0D;
            }
            this.chance = Math.max(0.0D, Math.min(1.0D, this.chance));
            if (Double.isNaN(this.lootingBonus) || Double.isInfinite(this.lootingBonus)) {
                this.lootingBonus = -1.0D;
            }
            if (this.lootingBonus >= 0.0D) {
                this.lootingBonus = Math.min(5.0D, this.lootingBonus);
            } else {
                this.lootingBonus = -1.0D;
            }
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putString("id", this.id);
            tag.putString("target", this.target);
            tag.putString("displayName", this.displayName);
            tag.putLong("minAmount", this.minAmount);
            tag.putLong("maxAmount", this.maxAmount);
            tag.putDouble("chance", this.chance);
            tag.putDouble("lootingBonus", this.lootingBonus);
            tag.putBoolean("enabled", this.enabled);
            tag.putBoolean("bypassAntiFarm", this.bypassAntiFarm);
            tag.putInt("priority", this.priority);
            return tag;
        }

        public static MobDropRule fromTag(CompoundTag tag) {
            MobDropRule r = new MobDropRule();
            r.id = tag.getStringOr("id", "");
            r.target = tag.getStringOr("target", "");
            r.displayName = tag.getStringOr("displayName", "");
            r.minAmount = tag.getLongOr("minAmount", 0L);
            r.maxAmount = tag.getLongOr("maxAmount", 0L);
            r.chance = tag.getDoubleOr("chance", 1.0D);
            r.lootingBonus = tag.getDoubleOr("lootingBonus", -1.0D);
            r.enabled = tag.getBooleanOr("enabled", true);
            r.bypassAntiFarm = tag.getBooleanOr("bypassAntiFarm", false);
            r.priority = tag.getIntOr("priority", 0);
            r.sanitize();
            return r;
        }
    }

    public static String sanitizeRuleId(String rawId, String target) {
        String source = (rawId != null && !rawId.isBlank()) ? rawId : (target == null ? "rule" : target);
        String cleaned = source.trim().toLowerCase(Locale.ROOT)
                .replace('#', 't')
                .replace('@', 'c')
                .replace('*', 'x')
                .replaceAll("[^a-z0-9_.-]+", "_")
                .replaceAll("^_+|_+$", "");
        if (cleaned.isEmpty()) {
            cleaned = "rule";
        }
        return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
    }

    public MobDropConfigData copy() {
        MobDropConfigData copy = new MobDropConfigData();
        copy.schemaVersion = this.schemaVersion;
        copy.enabled = this.enabled;
        copy.aggregateWindowSeconds = this.aggregateWindowSeconds;
        copy.showActionBar = this.showActionBar;
        copy.defaultLootingBonusPerLevel = this.defaultLootingBonusPerLevel;
        copy.maxSingleDrop = this.maxSingleDrop;
        copy.antiFarm = this.antiFarm == null ? new AntiFarmConfig() : this.antiFarm.copy();
        copy.deathLoss = this.deathLoss == null ? new DeathLossConfig() : this.deathLoss.copy();
        copy.rules = new ArrayList<>();
        if (this.rules != null) {
            for (MobDropRule r : this.rules) {
                if (r != null) {
                    copy.rules.add(r.copy());
                }
            }
        }
        return copy;
    }

    public void sanitize() {
        this.schemaVersion = CURRENT_SCHEMA;
        this.aggregateWindowSeconds = Math.max(0, Math.min(60, this.aggregateWindowSeconds));
        if (Double.isNaN(this.defaultLootingBonusPerLevel) || Double.isInfinite(this.defaultLootingBonusPerLevel)) {
            this.defaultLootingBonusPerLevel = 0.15D;
        }
        this.defaultLootingBonusPerLevel = Math.max(0.0D, Math.min(5.0D, this.defaultLootingBonusPerLevel));
        if (this.maxSingleDrop <= 0L) {
            this.maxSingleDrop = DEFAULT_MAX_SINGLE_DROP;
        }
        if (this.antiFarm == null) {
            this.antiFarm = new AntiFarmConfig();
        }
        this.antiFarm.sanitize();
        if (this.deathLoss == null) {
            this.deathLoss = new DeathLossConfig();
        }
        this.deathLoss.sanitize();
        if (this.rules == null) {
            this.rules = new ArrayList<>();
        }
        List<MobDropRule> cleaned = new ArrayList<>();
        Set<String> usedIds = new LinkedHashSet<>();
        for (MobDropRule r : this.rules) {
            if (r == null) {
                continue;
            }
            r.sanitize();
            if (r.target.isEmpty()) {
                continue;
            }
            String baseId = r.id;
            String candidate = baseId;
            int suffix = 2;
            while (!usedIds.add(candidate)) {
                candidate = baseId + "_" + suffix++;
            }
            r.id = candidate;
            cleaned.add(r);
        }
        this.rules = cleaned;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("schemaVersion", this.schemaVersion);
        tag.putBoolean("enabled", this.enabled);
        tag.putInt("aggregateWindowSeconds", this.aggregateWindowSeconds);
        tag.putBoolean("showActionBar", this.showActionBar);
        tag.putDouble("defaultLootingBonusPerLevel", this.defaultLootingBonusPerLevel);
        tag.putLong("maxSingleDrop", this.maxSingleDrop);
        tag.put("antiFarm", this.antiFarm.toTag());
        tag.put("deathLoss", this.deathLoss.toTag());
        ListTag list = new ListTag();
        for (MobDropRule r : this.rules) {
            list.add(r.toTag());
        }
        tag.put("rules", list);
        return tag;
    }

    public static MobDropConfigData fromTag(CompoundTag tag) {
        MobDropConfigData cfg = new MobDropConfigData();
        if (tag == null) {
            return createDefault();
        }
        cfg.schemaVersion = tag.getIntOr("schemaVersion", CURRENT_SCHEMA);
        cfg.enabled = tag.getBooleanOr("enabled", true);
        cfg.aggregateWindowSeconds = tag.getIntOr("aggregateWindowSeconds", 3);
        cfg.showActionBar = tag.getBooleanOr("showActionBar", true);
        cfg.defaultLootingBonusPerLevel = tag.getDoubleOr("defaultLootingBonusPerLevel", 0.15D);
        cfg.maxSingleDrop = tag.getLongOr("maxSingleDrop", DEFAULT_MAX_SINGLE_DROP);
        cfg.antiFarm = AntiFarmConfig.fromTag(tag.getCompoundOrEmpty("antiFarm"));
        cfg.deathLoss = DeathLossConfig.fromTag(tag.getCompoundOrEmpty("deathLoss"));
        cfg.rules = new ArrayList<>();
        ListTag list = tag.getListOrEmpty("rules");
        for (int i = 0; i < list.size(); i++) {
            list.getCompound(i).ifPresent(item -> cfg.rules.add(MobDropRule.fromTag(item)));
        }
        cfg.sanitize();
        return cfg;
    }

    /** 开箱即用的默认配置：覆盖原版常见敌对生物、四大 Boss、`#c:bosses` 标签及全模组 `@monster` 兜底。 */
    public static MobDropConfigData createDefault() {
        MobDropConfigData cfg = new MobDropConfigData();
        cfg.rules.add(new MobDropRule("ender_dragon", "minecraft:ender_dragon", "", 500L, 800L, 1.0D, -1.0D, true, true, 100));
        cfg.rules.add(new MobDropRule("wither", "minecraft:wither", "", 400L, 650L, 1.0D, -1.0D, true, true, 95));
        cfg.rules.add(new MobDropRule("warden", "minecraft:warden", "", 260L, 420L, 1.0D, -1.0D, true, true, 90));
        cfg.rules.add(new MobDropRule("elder_guardian", "minecraft:elder_guardian", "", 180L, 300L, 1.0D, -1.0D, true, true, 85));
        cfg.rules.add(new MobDropRule("ravager", "minecraft:ravager", "", 35L, 60L, 1.0D, -1.0D, true, false, 40));
        cfg.rules.add(new MobDropRule("evoker", "minecraft:evoker", "", 25L, 45L, 0.90D, -1.0D, true, false, 35));
        cfg.rules.add(new MobDropRule("wither_skeleton", "minecraft:wither_skeleton", "", 15L, 28L, 0.85D, -1.0D, true, false, 30));
        cfg.rules.add(new MobDropRule("enderman", "minecraft:enderman", "", 12L, 24L, 0.80D, -1.0D, true, false, 25));
        cfg.rules.add(new MobDropRule("blaze", "minecraft:blaze", "", 10L, 20L, 0.80D, -1.0D, true, false, 20));
        cfg.rules.add(new MobDropRule("creeper", "minecraft:creeper", "", 8L, 16L, 0.75D, -1.0D, true, false, 15));
        cfg.rules.add(new MobDropRule("skeleton", "minecraft:skeleton", "", 5L, 12L, 0.70D, -1.0D, true, false, 10));
        cfg.rules.add(new MobDropRule("zombie", "minecraft:zombie", "", 4L, 10L, 0.65D, -1.0D, true, false, 10));
        cfg.rules.add(new MobDropRule("spider", "minecraft:spider", "", 4L, 9L, 0.60D, -1.0D, true, false, 10));
        cfg.rules.add(new MobDropRule("tag_bosses", "#c:bosses", "", 200L, 350L, 1.0D, -1.0D, true, true, 50));
        cfg.rules.add(new MobDropRule("default_monster", "@monster", "", 3L, 8L, 0.55D, -1.0D, true, false, 0));
        cfg.sanitize();
        return cfg;
    }
}
