package cn.autoforged.module_shop_quest.client;

import cn.autoforged.module_shop_quest.config.ConfigModels.OnlineRewardsConfig;
import cn.autoforged.module_shop_quest.config.ConfigModels.QuestPoolsConfig;
import cn.autoforged.module_shop_quest.config.ConfigModels.SeasonPassConfig;
import cn.autoforged.module_shop_quest.config.QuestDataConfig;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;

/**
 * 客户端快照缓存与 OP 可视化配置工作区副本。
 */
public final class QuestClientState {
    public record RewardView(long money, long points, List<ItemStack> items, List<Integer> itemCounts) {
        public static final RewardView EMPTY = new RewardView(0L, 0L, List.of(), List.of());

        public RewardView(long money, long points, List<ItemStack> items) {
            this(money, points, items, defaultCounts(items));
        }

        private static List<Integer> defaultCounts(List<ItemStack> items) {
            if (items == null || items.isEmpty()) {
                return List.of();
            }
            List<Integer> counts = new ArrayList<>(items.size());
            for (ItemStack st : items) {
                counts.add(st == null ? 1 : Math.max(1, st.getCount()));
            }
            return Collections.unmodifiableList(counts);
        }

        public int countAt(int index) {
            if (itemCounts != null && index >= 0 && index < itemCounts.size()) {
                return Math.max(1, itemCounts.get(index));
            }
            if (items != null && index >= 0 && index < items.size()) {
                return Math.max(1, items.get(index).getCount());
            }
            return 1;
        }

        public boolean hasAny() {
            return money > 0L || points > 0L || !items.isEmpty();
        }
    }

    public record PassRow(
            int level,
            long reqPoints,
            boolean highlight,
            boolean freeClaimed,
            boolean premClaimed,
            RewardView freeReward,
            RewardView premReward
    ) {
    }

    public record TargetProgress(
            String target,
            String label,
            int progress,
            int count,
            boolean completed
    ) {
    }

    public record QuestRow(
            String id,
            String period,
            String title,
            String desc,
            String category,
            String requiredMod,
            String taskType,
            boolean canSubmit,
            int progress,
            int target,
            boolean invalidated,
            boolean claimed,
            List<TargetProgress> targets,
            RewardView reward
    ) {
        public boolean completed() {
            return !invalidated && progress >= Math.max(1, target);
        }

        public boolean claimable() {
            return completed() && !claimed;
        }
    }

    public record OnlineRow(
            String id,
            String period,
            String title,
            int currentMin,
            int reqMin,
            boolean claimed,
            RewardView reward
    ) {
        public boolean completed() {
            return currentMin >= Math.max(1, reqMin);
        }

        public boolean claimable() {
            return completed() && !claimed;
        }
    }

    private static volatile boolean received = false;
    private static long serverNowSec = 0L;
    private static long clientRecvSec = 0L;
    private static String zoneId = "Asia/Shanghai";
    private static long nextDailyResetSec = 0L;
    private static long nextWeeklyResetSec = 0L;
    private static boolean isOp = false;
    private static long walletBalance = 0L;
    private static String currencyName = "星币";

    private static String seasonId = "";
    private static String seasonName = "";
    private static long seasonEndSec = 0L;
    private static long seasonPoints = 0L;
    private static int currentLevel = 0;
    private static int maxLevel = 30;
    private static long levelPrevReq = 0L;
    private static long levelNextReq = 100L;

    private static String freeTrackName = "";
    private static boolean premiumEnabled = true;
    private static String premiumTrackName = "";
    private static long premiumUnlockCost = 2880L;
    private static long premiumBonusPoints = 200L;
    private static boolean premiumUnlocked = false;

    private static boolean deluxeEnabled = true;
    private static String deluxeTrackName = "典藏通行证";
    private static long deluxeUnlockCost = 4880L;
    private static long deluxeOrigCost = 5880L;
    private static int deluxeBonusLevels = 10;
    private static boolean deluxeUnlocked = false;
    private static RewardView deluxeReward = RewardView.EMPTY;

    private static boolean allowBuyLevels = true;
    private static long buyLevelCost = 150L;

    private static int rolloverPercent = 30;
    private static long rolloverCap = 600L;
    private static int prevSeasonUnclaimed = 0;
    private static long prevSeasonGraceUntilSec = 0L;

    private static int dailyMinutes = 0;
    private static int weeklyMinutes = 0;
    private static boolean afkPaused = false;
    private static boolean showAfkHint = true;
    private static int totalClaimable = 0;

    private static List<PassRow> passRows = List.of();
    private static List<QuestRow> dailyRows = List.of();
    private static List<QuestRow> weeklyRows = List.of();
    private static List<OnlineRow> onlineRows = List.of();

    // OP 游戏内可视化编辑器工作副本
    private static volatile boolean adminLoaded = false;
    private static int adminRevision = 0;
    private static SeasonPassConfig editPass;
    private static QuestPoolsConfig editPools;
    private static OnlineRewardsConfig editOnline;
    private static List<String> syncedBiomes = List.of();
    private static List<String> syncedStructures = List.of();
    private static List<String> syncedEntityTags = List.of();
    private static int worldRegistryRevision = 0;

    private static String bannerMessage = "";
    private static boolean bannerOk = true;
    private static long bannerExpireMs = 0L;
    private static int snapshotRevision = 0;

    private QuestClientState() {
    }

    public static synchronized void reset() {
        received = false;
        adminLoaded = false;
        editPass = null;
        editPools = null;
        editOnline = null;
        syncedBiomes = List.of();
        syncedStructures = List.of();
        syncedEntityTags = List.of();
        worldRegistryRevision++;
        passRows = List.of();
        dailyRows = List.of();
        weeklyRows = List.of();
        onlineRows = List.of();
        deluxeReward = RewardView.EMPTY;
        totalClaimable = 0;
        currencyName = "星币";
        bannerMessage = "";
        bannerExpireMs = 0L;
    }

    public static synchronized void applyAdminConfig(String passJson, String poolsJson, String onlineJson) {
        editPass = QuestDataConfig.parseSeasonPassJson(passJson);
        editPools = QuestDataConfig.parseQuestPoolsJson(poolsJson);
        editOnline = QuestDataConfig.parseOnlineRewardsJson(onlineJson);
        adminLoaded = true;
        adminRevision++;
    }

    public static synchronized void applyAdminConfig(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        applyAdminConfig(
                tag.getStringOr("passJson", ""),
                tag.getStringOr("poolsJson", ""),
                tag.getStringOr("onlineJson", "")
        );
        applyAdminRegistries(tag);
    }

    public static synchronized void applyAdminRegistries(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        boolean changed = false;
        if (tag.contains("biomeIds") || tag.contains("biomeTags")) {
            List<String> biomes = new ArrayList<>();
            readStringList(tag, "biomeIds", biomes);
            readStringList(tag, "biomeTags", biomes);
            syncedBiomes = Collections.unmodifiableList(biomes);
            changed = true;
        }
        if (tag.contains("structureIds") || tag.contains("structureTags")) {
            List<String> structs = new ArrayList<>();
            readStringList(tag, "structureIds", structs);
            readStringList(tag, "structureTags", structs);
            syncedStructures = Collections.unmodifiableList(structs);
            changed = true;
        }
        if (tag.contains("entityTags")) {
            List<String> eTags = new ArrayList<>();
            readStringList(tag, "entityTags", eTags);
            syncedEntityTags = Collections.unmodifiableList(eTags);
            changed = true;
        }
        if (changed) {
            worldRegistryRevision++;
        }
    }

    private static void readStringList(CompoundTag tag, String key, List<String> out) {
        if (!(tag.get(key) instanceof ListTag list)) {
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            String s = list.getStringOr(i, "");
            if (!s.isBlank()) {
                out.add(s.trim());
            }
        }
    }

    public static boolean adminLoaded() { return adminLoaded; }
    public static int adminRevision() { return adminRevision; }
    public static SeasonPassConfig editPass() { return editPass; }
    public static QuestPoolsConfig editPools() { return editPools; }
    public static OnlineRewardsConfig editOnline() { return editOnline; }
    public static List<String> syncedBiomes() { return syncedBiomes; }
    public static List<String> syncedStructures() { return syncedStructures; }
    public static List<String> syncedEntityTags() { return syncedEntityTags; }
    public static int worldRegistryRevision() { return worldRegistryRevision; }

    public static synchronized void applySnapshot(CompoundTag root) {
        if (root == null || root.isEmpty()) {
            return;
        }
        HolderLookup.Provider regs = Minecraft.getInstance().level != null
                ? Minecraft.getInstance().level.registryAccess()
                : null;

        received = true;
        snapshotRevision++;
        serverNowSec = root.getLongOr("serverNowSec", 0L);
        clientRecvSec = System.currentTimeMillis() / 1000L;
        zoneId = root.getStringOr("zoneId", "Asia/Shanghai");
        nextDailyResetSec = root.getLongOr("nextDailyResetSec", 0L);
        nextWeeklyResetSec = root.getLongOr("nextWeeklyResetSec", 0L);
        isOp = root.getBooleanOr("isOp", false);
        walletBalance = root.getLongOr("walletBalance", 0L);
        String cName = root.getStringOr("currencyName", "");
        currencyName = cName.isBlank() ? "星币" : cName;

        seasonId = root.getStringOr("seasonId", "");
        seasonName = root.getStringOr("seasonName", "");
        seasonEndSec = root.getLongOr("seasonEndSec", 0L);
        seasonPoints = root.getLongOr("seasonPoints", 0L);
        currentLevel = root.getIntOr("currentLevel", 0);
        maxLevel = Math.max(1, root.getIntOr("maxLevel", 30));
        levelPrevReq = root.getLongOr("levelPrevReq", 0L);
        levelNextReq = root.getLongOr("levelNextReq", 0L);

        freeTrackName = root.getStringOr("freeTrackName", "");
        premiumEnabled = root.getBooleanOr("premiumEnabled", false);
        premiumTrackName = root.getStringOr("premiumTrackName", "");
        premiumUnlockCost = root.getLongOr("premiumUnlockCost", 0L);
        premiumBonusPoints = root.getLongOr("premiumBonusPoints", 0L);
        premiumUnlocked = root.getBooleanOr("premiumUnlocked", false);

        deluxeEnabled = !root.contains("deluxeEnabled") || root.getBooleanOr("deluxeEnabled", true);
        String dName = root.getStringOr("deluxeTrackName", "");
        deluxeTrackName = dName.isBlank() ? "典藏通行证" : dName;
        deluxeUnlockCost = root.contains("deluxeUnlockCost") ? root.getLongOr("deluxeUnlockCost", 4880L) : 4880L;
        deluxeOrigCost = root.contains("deluxeOrigCost") ? root.getLongOr("deluxeOrigCost", 5880L) : 5880L;
        deluxeBonusLevels = root.contains("deluxeBonusLevels") ? root.getIntOr("deluxeBonusLevels", 10) : 10;
        deluxeUnlocked = root.getBooleanOr("deluxeUnlocked", false);
        deluxeReward = decodeReward(root.getCompoundOrEmpty("deluxeReward"), regs);

        allowBuyLevels = !root.contains("allowBuyLevels") || root.getBooleanOr("allowBuyLevels", true);
        buyLevelCost = root.contains("buyLevelCost") ? Math.max(1L, root.getLongOr("buyLevelCost", 150L)) : 150L;

        rolloverPercent = root.getIntOr("rolloverPercent", 0);
        rolloverCap = root.getLongOr("rolloverCap", 0L);
        prevSeasonUnclaimed = root.getIntOr("prevSeasonUnclaimed", 0);
        prevSeasonGraceUntilSec = root.getLongOr("prevSeasonGraceUntilSec", 0L);

        dailyMinutes = root.getIntOr("dailyMinutes", 0);
        weeklyMinutes = root.getIntOr("weeklyMinutes", 0);
        afkPaused = root.getBooleanOr("afkPaused", false);
        showAfkHint = root.getBooleanOr("showAfkHint", true);
        totalClaimable = root.getIntOr("totalClaimable", 0);

        ListTag passTag = root.getListOrEmpty("passLevels");
        List<PassRow> pList = new ArrayList<>(passTag.size());
        for (int i = 0; i < passTag.size(); i++) {
            CompoundTag t = passTag.getCompoundOrEmpty(i);
            pList.add(new PassRow(
                    t.getIntOr("level", 0),
                    t.getLongOr("reqPoints", 0L),
                    t.getBooleanOr("highlight", false),
                    t.getBooleanOr("freeClaimed", false),
                    t.getBooleanOr("premClaimed", false),
                    decodeReward(t.getCompoundOrEmpty("freeReward"), regs),
                    decodeReward(t.getCompoundOrEmpty("premReward"), regs)
            ));
        }
        passRows = Collections.unmodifiableList(pList);

        dailyRows = decodeQuestList(root.getListOrEmpty("dailyQuests"), regs);
        weeklyRows = decodeQuestList(root.getListOrEmpty("weeklyQuests"), regs);

        ListTag onlineTag = root.getListOrEmpty("onlineMilestones");
        List<OnlineRow> oList = new ArrayList<>(onlineTag.size());
        for (int i = 0; i < onlineTag.size(); i++) {
            CompoundTag t = onlineTag.getCompoundOrEmpty(i);
            oList.add(new OnlineRow(
                    t.getStringOr("id", ""),
                    t.getStringOr("period", ""),
                    t.getStringOr("title", ""),
                    t.getIntOr("currentMin", 0),
                    t.getIntOr("reqMin", 0),
                    t.getBooleanOr("claimed", false),
                    decodeReward(t.getCompoundOrEmpty("reward"), regs)
            ));
        }
        onlineRows = Collections.unmodifiableList(oList);
    }

    public static synchronized void applyOnlineDelta(CompoundTag delta) {
        if (!received || delta == null) {
            return;
        }
        dailyMinutes = delta.getIntOr("dailyMinutes", 0);
        weeklyMinutes = delta.getIntOr("weeklyMinutes", 0);
        afkPaused = delta.getBooleanOr("afkPaused", false);
        totalClaimable = delta.getIntOr("claimableCount", 0);

        List<OnlineRow> updated = new ArrayList<>(onlineRows.size());
        for (OnlineRow r : onlineRows) {
            int cur = "weekly".equals(r.period())
                    ? Math.min(weeklyMinutes, r.reqMin())
                    : ("daily".equals(r.period()) ? Math.min(dailyMinutes, r.reqMin()) : r.currentMin());
            updated.add(new OnlineRow(r.id(), r.period(), r.title(), cur, r.reqMin(), r.claimed(), r.reward()));
        }
        onlineRows = Collections.unmodifiableList(updated);
    }

    public static synchronized void postBanner(boolean ok, String text) {
        bannerOk = ok;
        bannerMessage = text == null ? "" : text;
        bannerExpireMs = System.currentTimeMillis() + 3600L;
    }

    private static List<QuestRow> decodeQuestList(ListTag tag, HolderLookup.Provider regs) {
        List<QuestRow> list = new ArrayList<>(tag.size());
        for (int i = 0; i < tag.size(); i++) {
            CompoundTag t = tag.getCompoundOrEmpty(i);
            List<TargetProgress> targets = new ArrayList<>();
            if (t.get("targets") instanceof ListTag tList) {
                for (int k = 0; k < tList.size(); k++) {
                    CompoundTag tt = tList.getCompoundOrEmpty(k);
                    int cnt = Math.max(1, tt.getIntOr("count", 1));
                    int prog = Math.max(0, tt.getIntOr("progress", 0));
                    boolean comp = tt.getBooleanOr("completed", false) || prog >= cnt;
                    targets.add(new TargetProgress(
                            tt.getStringOr("target", ""),
                            tt.getStringOr("label", ""),
                            prog,
                            cnt,
                            comp
                    ));
                }
            }
            list.add(new QuestRow(
                    t.getStringOr("id", ""),
                    t.getStringOr("period", ""),
                    t.getStringOr("title", ""),
                    t.getStringOr("desc", ""),
                    t.getStringOr("category", ""),
                    t.getStringOr("requiredMod", ""),
                    t.getStringOr("type", ""),
                    t.getBooleanOr("canSubmit", false),
                    t.getIntOr("progress", 0),
                    t.getIntOr("target", 1),
                    t.getBooleanOr("invalidated", false),
                    t.getBooleanOr("claimed", false),
                    Collections.unmodifiableList(targets),
                    decodeReward(t.getCompoundOrEmpty("reward"), regs)
            ));
        }
        return Collections.unmodifiableList(list);
    }

    private static RewardView decodeReward(CompoundTag t, HolderLookup.Provider regs) {
        if (t == null || t.isEmpty()) {
            return RewardView.EMPTY;
        }
        long money = t.getLongOr("money", 0L);
        long points = t.getLongOr("points", 0L);
        ListTag itemsTag = t.getListOrEmpty("items");
        List<ItemStack> stacks = new ArrayList<>(itemsTag.size());
        List<Integer> counts = new ArrayList<>(itemsTag.size());
        if (regs != null) {
            for (int i = 0; i < itemsTag.size(); i++) {
                CompoundTag entry = itemsTag.getCompoundOrEmpty(i);
                ItemStack parsed;
                int realCount;
                if (entry.get("stack") instanceof CompoundTag stackTag) {
                    parsed = QuestDataConfig.decodeItemStack(regs, stackTag);
                    realCount = Math.max(1, entry.contains("realCount") ? entry.getIntOr("realCount", parsed.getCount()) : parsed.getCount());
                } else {
                    parsed = QuestDataConfig.decodeItemStack(regs, entry);
                    realCount = Math.max(1, parsed.getCount());
                }
                if (!parsed.isEmpty()) {
                    stacks.add(parsed);
                    counts.add(realCount);
                }
            }
        }
        return new RewardView(money, points, Collections.unmodifiableList(stacks), Collections.unmodifiableList(counts));
    }

    public static boolean received() { return received; }
    public static int snapshotRevision() { return snapshotRevision; }
    public static String zoneId() { return zoneId; }
    public static boolean isOp() { return isOp; }
    public static long walletBalance() { return walletBalance; }
    public static String currencyName() { return currencyName; }
    public static String seasonId() { return seasonId; }
    public static String seasonName() { return seasonName; }
    public static long seasonPoints() { return seasonPoints; }
    public static int currentLevel() { return currentLevel; }
    public static int maxLevel() { return maxLevel; }
    public static long levelPrevReq() { return levelPrevReq; }
    public static long levelNextReq() { return levelNextReq; }
    public static String freeTrackName() { return freeTrackName; }
    public static boolean premiumEnabled() { return premiumEnabled; }
    public static String premiumTrackName() { return premiumTrackName; }
    public static long premiumUnlockCost() { return premiumUnlockCost; }
    public static long premiumBonusPoints() { return premiumBonusPoints; }
    public static boolean premiumUnlocked() { return premiumUnlocked; }

    public static boolean deluxeEnabled() { return deluxeEnabled; }
    public static String deluxeTrackName() { return deluxeTrackName; }
    public static long deluxeUnlockCost() { return deluxeUnlockCost; }
    public static long deluxeOrigCost() { return deluxeOrigCost; }
    public static int deluxeBonusLevels() { return deluxeBonusLevels; }
    public static boolean deluxeUnlocked() { return deluxeUnlocked; }
    public static RewardView deluxeReward() { return deluxeReward; }
    public static long deluxeEffectiveCost() {
        return premiumUnlocked ? Math.max(0L, deluxeUnlockCost - premiumUnlockCost) : deluxeUnlockCost;
    }

    public static boolean allowBuyLevels() { return allowBuyLevels; }
    public static long buyLevelCost() { return buyLevelCost; }

    public static int rolloverPercent() { return rolloverPercent; }
    public static long rolloverCap() { return rolloverCap; }
    public static int prevSeasonUnclaimed() { return prevSeasonUnclaimed; }
    public static int dailyMinutes() { return dailyMinutes; }
    public static int weeklyMinutes() { return weeklyMinutes; }
    public static boolean afkPaused() { return afkPaused; }
    public static boolean showAfkHint() { return showAfkHint; }
    public static int totalClaimable() { return totalClaimable; }

    public static List<PassRow> passRows() { return passRows; }
    public static List<QuestRow> dailyRows() { return dailyRows; }
    public static List<QuestRow> weeklyRows() { return weeklyRows; }
    public static List<OnlineRow> onlineRows() { return onlineRows; }

    public static String activeBanner() {
        return System.currentTimeMillis() < bannerExpireMs ? bannerMessage : "";
    }

    public static boolean bannerOk() { return bannerOk; }

    public static long estimatedServerNowSec() {
        if (serverNowSec <= 0L) {
            return System.currentTimeMillis() / 1000L;
        }
        long elapsed = Math.max(0L, (System.currentTimeMillis() / 1000L) - clientRecvSec);
        return serverNowSec + elapsed;
    }

    public static long secondsUntilDailyReset() {
        return Math.max(0L, nextDailyResetSec - estimatedServerNowSec());
    }

    public static long secondsUntilWeeklyReset() {
        return Math.max(0L, nextWeeklyResetSec - estimatedServerNowSec());
    }

    public static long secondsUntilSeasonEnd() {
        return Math.max(0L, seasonEndSec - estimatedServerNowSec());
    }

    public static int countPassClaimable() {
        int c = prevSeasonUnclaimed;
        for (PassRow r : passRows) {
            if (seasonPoints < r.reqPoints()) {
                break;
            }
            if (!r.freeClaimed() && (r.freeReward().money() > 0L || !r.freeReward().items().isEmpty())) {
                c++;
            }
            if (premiumEnabled && premiumUnlocked && !r.premClaimed()
                    && (r.premReward().money() > 0L || !r.premReward().items().isEmpty())) {
                c++;
            }
        }
        return c;
    }

    public static int countQuestClaimable(List<QuestRow> rows) {
        int c = 0;
        for (QuestRow r : rows) {
            if (r.claimable()) {
                c++;
            }
        }
        return c;
    }

    public static int countOnlineClaimable() {
        int c = 0;
        for (OnlineRow r : onlineRows) {
            if (r.claimable()) {
                c++;
            }
        }
        return c;
    }

    public static String formatCountdown(long seconds) {
        if (seconds <= 0L) {
            return "00:00";
        }
        long days = seconds / 86400L;
        long hrs = (seconds % 86400L) / 3600L;
        long mins = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;
        if (days > 0L) {
            return days + "天 " + hrs + "小时";
        }
        if (hrs > 0L) {
            return String.format("%02d:%02d:%02d", hrs, mins, secs);
        }
        return String.format("%02d:%02d", mins, secs);
    }
}
