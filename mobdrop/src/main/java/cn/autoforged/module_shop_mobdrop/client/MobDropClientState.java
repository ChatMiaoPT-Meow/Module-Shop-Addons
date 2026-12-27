package cn.autoforged.module_shop_mobdrop.client;

import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import cn.autoforged.module_shop_mobdrop.data.MobDropSavedData.PlayerDropStats;
import cn.autoforged.module_shop_mobdrop.network.MobDropNetwork;
import java.util.List;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;

/**
 * 客户端共享状态（跨商店界面重建与缩放常驻）。
 */
public final class MobDropClientState {
    public static boolean received;
    public static boolean isAdmin;
    public static String currencyName = "星币";
    public static String starCurrencyName = "星币";
    public static MobDropConfigData config = MobDropConfigData.createDefault();
    public static PlayerDropStats stats = new PlayerDropStats();

    /** 0 = 掉落总览，1 = 打怪配置（仅 OP），2 = 死亡掉落（仅 OP）。 */
    public static int activeTab = 0;
    public static String searchQuery = "";

    // 打怪掉钱管理草稿
    public static boolean draftDirty = false;
    public static boolean draftEnabled = true;
    public static boolean draftAntiFarmEnabled = true;
    public static boolean draftBlockSpawner = true;
    public static boolean draftBlockFake = true;
    public static boolean draftDirectKill = true;
    public static boolean draftChunkLimit = true;
    public static boolean draftBossExempt = true;
    public static boolean draftActionBar = true;
    public static String draftAggSec = "3";
    public static String draftLootingPct = "15";
    public static String draftChunkWindow = "300";
    public static String draftChunkFull = "20";
    public static String draftChunkMax = "40";

    // 死亡掉落星币管理草稿
    public static boolean deathDraftDirty = false;
    public static boolean deathDraftEnabled = false;
    public static String deathDraftMode = "PERCENT";
    public static String deathDraftPercent = "10";
    public static String deathDraftFixed = "50";
    public static String deathDraftMin = "0";
    public static String deathDraftMax = "0";
    public static String deathDraftProtected = "0";
    public static boolean deathDraftKeepInv = true;
    public static boolean deathDraftOnlyPvp = false;
    public static boolean deathDraftPvpTransfer = false;
    public static String deathDraftPvpRatioPct = "100";
    public static boolean deathDraftExemptCreative = true;
    public static boolean deathDraftExemptOp = false;
    public static String deathDraftCooldownSec = "0";
    public static boolean deathDraftChatNotice = true;

    // 管理端单条规则编辑表单状态
    public static String editingRuleId = "";
    public static String ruleTarget = "";
    public static String ruleMin = "5";
    public static String ruleMax = "15";
    public static String ruleChancePct = "100";
    public static boolean ruleBypassAntiFarm = false;

    // 最近一次操作提示（绿色成功 / 红色失败）
    public static String noticeText = "";
    public static boolean noticeOk = true;
    public static long noticeTimeMs = 0L;

    private MobDropClientState() {
    }

    /** 退出世界/切服时清理全部客户端缓存与草稿，防止串显上一台服务器数据。 */
    public static void reset() {
        received = false;
        isAdmin = false;
        currencyName = "星币";
        starCurrencyName = "星币";
        config = MobDropConfigData.createDefault();
        stats = new PlayerDropStats();
        activeTab = 0;
        searchQuery = "";
        noticeText = "";
        noticeOk = true;
        noticeTimeMs = 0L;
        clearRuleForm();
        loadDraftFromConfig();
        loadDeathDraftFromConfig();
    }

    public static void applySnapshot(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        received = true;
        isAdmin = tag.getBooleanOr("isAdmin", false);
        if (!isAdmin && activeTab > 0) {
            activeTab = 0;
        }
        String cur = tag.getStringOr("currencyName", "");
        if (!cur.isBlank()) {
            currencyName = cur;
        }
        String star = tag.getStringOr("starCurrencyName", "");
        if (!star.isBlank()) {
            starCurrencyName = star;
        }
        if (tag.contains("config")) {
            config = MobDropConfigData.fromTag(tag.getCompoundOrEmpty("config"));
            if (!draftDirty) {
                loadDraftFromConfig();
            }
            if (!deathDraftDirty) {
                loadDeathDraftFromConfig();
            }
        }
        if (tag.contains("stats")) {
            stats = PlayerDropStats.fromTag(tag.getCompoundOrEmpty("stats"));
        }
    }

    public static void applyNotice(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        noticeOk = tag.getBooleanOr("ok", false);
        noticeText = tag.getStringOr("text", "");
        noticeTimeMs = System.currentTimeMillis();
        if (noticeOk) {
            draftDirty = false;
            deathDraftDirty = false;
            loadDraftFromConfig();
            loadDeathDraftFromConfig();
        }
    }

    public static void setLocalNotice(boolean ok, String text) {
        noticeOk = ok;
        noticeText = text == null ? "" : text;
        noticeTimeMs = System.currentTimeMillis();
    }

    public static String activeNotice() {
        if (noticeText == null || noticeText.isEmpty()) {
            return "";
        }
        if (System.currentTimeMillis() - noticeTimeMs > 8_000L) {
            return "";
        }
        return noticeText;
    }

    public static void loadDraftFromConfig() {
        MobDropConfigData c = config == null ? MobDropConfigData.createDefault() : config;
        draftEnabled = c.enabled;
        draftAntiFarmEnabled = c.antiFarm.enabled;
        draftBlockSpawner = c.antiFarm.blockSpawnerMobs;
        draftBlockFake = c.antiFarm.blockFakePlayers;
        draftDirectKill = c.antiFarm.requireDirectPlayerKill;
        draftChunkLimit = c.antiFarm.chunkDiminishingEnabled;
        draftBossExempt = c.antiFarm.exemptBossFromChunkLimit;
        draftActionBar = c.showActionBar;
        draftAggSec = String.valueOf(c.aggregateWindowSeconds);
        draftLootingPct = String.valueOf(Math.round(c.defaultLootingBonusPerLevel * 100.0D));
        draftChunkWindow = String.valueOf(c.antiFarm.chunkWindowSeconds);
        draftChunkFull = String.valueOf(c.antiFarm.chunkFullKills);
        draftChunkMax = String.valueOf(c.antiFarm.chunkMaxKills);
        draftDirty = false;
    }

    public static void loadDeathDraftFromConfig() {
        DeathLossConfig dl = (config == null || config.deathLoss == null)
                ? new DeathLossConfig() : config.deathLoss;
        deathDraftEnabled = dl.enabled;
        deathDraftMode = dl.mode == null ? "PERCENT" : dl.mode;
        deathDraftPercent = formatPercent(dl.percent);
        deathDraftFixed = String.valueOf(dl.fixedAmount);
        deathDraftMin = String.valueOf(dl.minLoss);
        deathDraftMax = String.valueOf(dl.maxLoss);
        deathDraftProtected = String.valueOf(dl.protectedBalance);
        deathDraftKeepInv = dl.respectKeepInventory;
        deathDraftOnlyPvp = dl.onlyPvp;
        deathDraftPvpTransfer = dl.pvpTransferToKiller;
        deathDraftPvpRatioPct = String.valueOf(Math.round(dl.pvpTransferRatio * 100.0D));
        deathDraftExemptCreative = dl.exemptCreativeSpectator;
        deathDraftExemptOp = dl.exemptOps;
        deathDraftCooldownSec = String.valueOf(dl.cooldownSeconds);
        deathDraftChatNotice = dl.sendChatNotice;
        deathDraftDirty = false;
    }

    /** 根据当前草稿构造临时 DeathLossConfig（用于界面实时试算预览）。 */
    public static DeathLossConfig buildDeathDraftPreview() {
        DeathLossConfig dl = new DeathLossConfig();
        dl.enabled = deathDraftEnabled;
        dl.mode = deathDraftMode;
        dl.percent = safeDouble(deathDraftPercent, 10.0D);
        dl.fixedAmount = safeLong(deathDraftFixed, 50L);
        dl.minLoss = safeLong(deathDraftMin, 0L);
        dl.maxLoss = safeLong(deathDraftMax, 0L);
        dl.protectedBalance = safeLong(deathDraftProtected, 0L);
        dl.respectKeepInventory = deathDraftKeepInv;
        dl.onlyPvp = deathDraftOnlyPvp;
        dl.pvpTransferToKiller = deathDraftPvpTransfer;
        dl.pvpTransferRatio = safeDouble(deathDraftPvpRatioPct, 100.0D) / 100.0D;
        dl.exemptCreativeSpectator = deathDraftExemptCreative;
        dl.exemptOps = deathDraftExemptOp;
        dl.cooldownSeconds = (int) Math.min(86_400L, safeLong(deathDraftCooldownSec, 0L));
        dl.sendChatNotice = deathDraftChatNotice;
        dl.sanitize();
        return dl;
    }

    public static String formatPercent(double pct) {
        if (Math.abs(pct - Math.rint(pct)) < 1e-6) {
            return String.valueOf((long) Math.rint(pct));
        }
        return String.format(Locale.ROOT, "%.2f", pct).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static double safeDouble(String s, double fallback) {
        if (s == null || s.isBlank() || ".".equals(s.trim())) {
            return fallback;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long safeLong(String s, long fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static void startEditRule(MobDropRule rule) {
        if (rule == null) {
            clearRuleForm();
            return;
        }
        editingRuleId = rule.id == null ? "" : rule.id;
        ruleTarget = rule.target == null ? "" : rule.target;
        ruleMin = String.valueOf(rule.minAmount);
        ruleMax = String.valueOf(rule.maxAmount);
        ruleChancePct = String.valueOf(Math.round(rule.chance * 100.0D));
        ruleBypassAntiFarm = rule.bypassAntiFarm;
    }

    public static void clearRuleForm() {
        editingRuleId = "";
        ruleTarget = "";
        ruleMin = "5";
        ruleMax = "15";
        ruleChancePct = "100";
        ruleBypassAntiFarm = false;
    }

    public static List<MobDropRule> rules() {
        return config == null || config.rules == null ? List.of() : config.rules;
    }

    // ---------------------------------------------------------------- 网络发送

    public static void requestSync() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "sync");
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendToggleEnabled() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "toggle_enabled");
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendToggleAntiFarm() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "toggle_antifarm");
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendToggleDeathLoss() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "toggle_death_loss");
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendReload() {
        draftDirty = false;
        deathDraftDirty = false;
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "reload");
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendReset() {
        draftDirty = false;
        deathDraftDirty = false;
        clearRuleForm();
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "reset");
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendToggleRule(String ruleId) {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "toggle_rule");
        tag.putString("ruleId", ruleId);
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendDeleteRule(String ruleId) {
        if (ruleId != null && ruleId.equals(editingRuleId)) {
            clearRuleForm();
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "delete_rule");
        tag.putString("ruleId", ruleId);
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendSaveSettings(int aggSec, double lootingPerLevel, int chunkWin, int chunkFull, int chunkMax) {
        draftDirty = false;
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "save_settings");
        tag.putBoolean("enabled", draftEnabled);
        tag.putBoolean("showActionBar", draftActionBar);
        tag.putInt("aggregateWindowSeconds", aggSec);
        tag.putDouble("defaultLootingBonusPerLevel", lootingPerLevel);
        tag.putBoolean("antiFarmEnabled", draftAntiFarmEnabled);
        tag.putBoolean("blockSpawnerMobs", draftBlockSpawner);
        tag.putBoolean("blockFakePlayers", draftBlockFake);
        tag.putBoolean("requireDirectPlayerKill", draftDirectKill);
        tag.putBoolean("chunkDiminishingEnabled", draftChunkLimit);
        tag.putBoolean("exemptBossFromChunkLimit", draftBossExempt);
        tag.putInt("chunkWindowSeconds", chunkWin);
        tag.putInt("chunkFullKills", chunkFull);
        tag.putInt("chunkMaxKills", chunkMax);
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendSaveDeathSettings(double percent, long fixedAmount, long minLoss, long maxLoss,
                                             long protectedBalance, double pvpTransferRatio, int cooldownSec) {
        deathDraftDirty = false;
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "save_death_settings");
        tag.putBoolean("enabled", deathDraftEnabled);
        tag.putString("mode", deathDraftMode);
        tag.putDouble("percent", percent);
        tag.putLong("fixedAmount", fixedAmount);
        tag.putLong("minLoss", minLoss);
        tag.putLong("maxLoss", maxLoss);
        tag.putLong("protectedBalance", protectedBalance);
        tag.putBoolean("respectKeepInventory", deathDraftKeepInv);
        tag.putBoolean("onlyPvp", deathDraftOnlyPvp);
        tag.putBoolean("pvpTransferToKiller", deathDraftPvpTransfer);
        tag.putDouble("pvpTransferRatio", pvpTransferRatio);
        tag.putBoolean("exemptCreativeSpectator", deathDraftExemptCreative);
        tag.putBoolean("exemptOps", deathDraftExemptOp);
        tag.putInt("cooldownSeconds", cooldownSec);
        tag.putBoolean("sendChatNotice", deathDraftChatNotice);
        MobDropNetwork.sendToServer(tag);
    }

    public static void sendUpsertRule(String editId, MobDropRule rule) {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "upsert_rule");
        tag.putString("editId", editId == null ? "" : editId);
        tag.put("rule", rule.toTag());
        MobDropNetwork.sendToServer(tag);
    }
}
