package cn.autoforged.module_shop_mobdrop.server;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 短期打怪掉钱聚合结算器（纯 Java）：
 * 将玩家在聚合时间窗（默认 3 秒）内的多次击杀收益合批为一笔 {@code EconomyApi.addActive}，
 * 避免每杀一只怪就触发一次聊天提示、交易流水写入与全量快照广播。
 */
public final class PayoutAggregator {
    /** 单笔聚合达到该击杀数或金额安全阈值时可提前刷盘。 */
    private static final int MAX_PENDING_KILLS_PER_BATCH = 500;

    public record RecordSnapshot(long dropAmount, long pendingTotal, int pendingKills) {
    }

    public record ReadyPayout(UUID playerId, long totalAmount, int killCount, String reason) {
    }

    private static final class Bucket {
        long totalAmount;
        int killCount;
        long firstMs;
        long lastMs;
        final Map<String, Integer> mobCounts = new LinkedHashMap<>();

        Bucket(long nowMs) {
            this.firstMs = nowMs;
            this.lastMs = nowMs;
        }

        void add(long amount, String mobLabel, long nowMs) {
            this.totalAmount = safeAdd(this.totalAmount, amount);
            this.killCount++;
            this.lastMs = nowMs;
            if (mobLabel != null && !mobLabel.isBlank() && this.mobCounts.size() < 6) {
                this.mobCounts.merge(mobLabel, 1, Integer::sum);
            }
        }

        ReadyPayout toPayout(UUID playerId) {
            return new ReadyPayout(playerId, this.totalAmount, this.killCount, formatReason(this.mobCounts, this.killCount));
        }
    }

    private final Map<UUID, Bucket> buckets = new LinkedHashMap<>();

    public synchronized RecordSnapshot record(UUID playerId, long amount, String mobLabel, long nowMs) {
        if (playerId == null || amount <= 0L) {
            return new RecordSnapshot(0L, 0L, 0);
        }
        Bucket bucket = buckets.computeIfAbsent(playerId, k -> new Bucket(nowMs));
        bucket.add(amount, mobLabel, nowMs);
        return new RecordSnapshot(amount, bucket.totalAmount, bucket.killCount);
    }

    /** 取出已达到聚合窗口（或击杀数达批上限）的待结算队列。 */
    public synchronized List<ReadyPayout> pollReady(long nowMs, long windowMs) {
        if (buckets.isEmpty()) {
            return List.of();
        }
        long safeWindow = Math.max(0L, windowMs);
        List<ReadyPayout> ready = new ArrayList<>();
        Iterator<Map.Entry<UUID, Bucket>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Bucket> entry = it.next();
            Bucket b = entry.getValue();
            if (safeWindow <= 0L || (nowMs - b.firstMs) >= safeWindow || b.killCount >= MAX_PENDING_KILLS_PER_BATCH) {
                if (b.totalAmount > 0L) {
                    ready.add(b.toPayout(entry.getKey()));
                }
                it.remove();
            }
        }
        return ready;
    }

    /** 立即取出指定玩家的待结算收益（玩家离线 / 切维时调用）。 */
    public synchronized ReadyPayout drainPlayer(UUID playerId) {
        if (playerId == null) {
            return null;
        }
        Bucket b = buckets.remove(playerId);
        if (b == null || b.totalAmount <= 0L) {
            return null;
        }
        return b.toPayout(playerId);
    }

    /** 立即取出所有玩家的待结算收益（停服前调用，防止丢钱）。 */
    public synchronized List<ReadyPayout> drainAll() {
        if (buckets.isEmpty()) {
            return List.of();
        }
        List<ReadyPayout> all = new ArrayList<>(buckets.size());
        for (Map.Entry<UUID, Bucket> entry : buckets.entrySet()) {
            Bucket b = entry.getValue();
            if (b.totalAmount > 0L) {
                all.add(b.toPayout(entry.getKey()));
            }
        }
        buckets.clear();
        return all;
    }

    public synchronized int pendingPlayerCount() {
        return buckets.size();
    }

    public static String formatReason(Map<String, Integer> mobCounts, int totalKills) {
        if (mobCounts == null || mobCounts.isEmpty()) {
            return totalKills <= 1 ? "讨伐赏金" : "讨伐赏金 (×" + totalKills + ")";
        }
        if (mobCounts.size() == 1) {
            Map.Entry<String, Integer> only = mobCounts.entrySet().iterator().next();
            if (totalKills <= 1) {
                return "讨伐赏金：" + only.getKey();
            }
            return "讨伐赏金：" + only.getKey() + " ×" + totalKills;
        }
        String first = mobCounts.keySet().iterator().next();
        return "讨伐赏金：" + first + "等 ×" + totalKills;
    }

    private static long safeAdd(long a, long b) {
        long r = a + b;
        return ((a ^ r) & (b ^ r)) < 0L ? Long.MAX_VALUE : r;
    }
}
