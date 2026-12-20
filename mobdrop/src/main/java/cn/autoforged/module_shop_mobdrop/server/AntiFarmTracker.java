package cn.autoforged.module_shop_mobdrop.server;

import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.AntiFarmConfig;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * 多层防刷怪塔判定引擎与同区块滚动时间窗追踪器（纯 Java，便于单元测试）。
 *
 * <p>三层防刷：
 * <ol>
 *     <li>生成来源拦截（{@code SPAWNER} / {@code TRIAL_SPAWNER} / {@code DISPENSER} / {@code SPAWN_EGG} 等）；</li>
 *     <li>假人（FakePlayer）及非真实玩家直接致死（摔落/岩浆/窒息/实体挤压等）拦截；</li>
 *     <li>同区块（或 3×3 邻域）滚动时间窗频次递减与硬上限。</li>
 * </ol>
 * 当 {@code config.enabled == false} 或规则设置 {@code ruleBypassAntiFarm == true} 时自动放行。
 */
public final class AntiFarmTracker {
    public enum BlockReason {
        NONE,
        SPAWN_TYPE,
        FAKE_PLAYER,
        NON_PLAYER_KILL,
        CHUNK_LIMIT
    }

    public record KillContext(
            String dimensionId,
            int chunkX,
            int chunkZ,
            String spawnType,
            boolean fakePlayer,
            boolean directPlayerKill,
            boolean isBoss,
            boolean ruleBypassAntiFarm
    ) {
    }

    public record Verdict(
            boolean allowed,
            double rateMultiplier,
            BlockReason reason,
            int recentChunkKills
    ) {
        public static Verdict pass(double rate, int recentKills) {
            return new Verdict(true, rate, BlockReason.NONE, recentKills);
        }

        public static Verdict block(BlockReason reason, int recentKills) {
            return new Verdict(false, 0.0D, reason, recentKills);
        }
    }

    private record ChunkKey(String dimension, int cx, int cz) {
    }

    private final Map<ChunkKey, Deque<Long>> chunkKillTimes = new HashMap<>();
    private long lastPruneMs = 0L;

    public synchronized Verdict evaluate(KillContext ctx, AntiFarmConfig cfg, long nowMs) {
        if (cfg == null || !cfg.enabled || ctx.ruleBypassAntiFarm()) {
            return Verdict.pass(1.0D, 0);
        }

        // Layer 1: 生成来源（刷怪笼 / 试炼刷怪笼 / 刷怪蛋 / 发射器）
        if (cfg.blockSpawnerMobs && ctx.spawnType() != null && !ctx.spawnType().isBlank()) {
            String upper = ctx.spawnType().trim().toUpperCase(Locale.ROOT);
            if (cfg.blockedSpawnTypes != null) {
                for (String blocked : cfg.blockedSpawnTypes) {
                    if (blocked == null) {
                        continue;
                    }
                    String b = blocked.trim().toUpperCase(Locale.ROOT);
                    if (b.equals(upper)
                            || ("SPAWN_ITEM_USE".equals(upper) && "SPAWN_EGG".equals(b))
                            || ("SPAWN_EGG".equals(upper) && "SPAWN_ITEM_USE".equals(b))) {
                        return Verdict.block(BlockReason.SPAWN_TYPE, 0);
                    }
                }
            }
        }

        // Layer 2a: 假人拦截
        if (cfg.blockFakePlayers && ctx.fakePlayer()) {
            return Verdict.block(BlockReason.FAKE_PLAYER, 0);
        }

        // Layer 2b: 非真实玩家直接致死拦截
        if (cfg.requireDirectPlayerKill && !ctx.directPlayerKill()) {
            return Verdict.block(BlockReason.NON_PLAYER_KILL, 0);
        }

        // Layer 3: 同区块滚动时间窗递减与上限
        if (!cfg.chunkDiminishingEnabled || (ctx.isBoss() && cfg.exemptBossFromChunkLimit)) {
            return Verdict.pass(1.0D, 0);
        }

        long windowMs = Math.max(10L, cfg.chunkWindowSeconds) * 1000L;
        long cutoff = nowMs - windowMs;
        maybePruneStaleBuckets(cutoff, nowMs);

        int radius = Math.max(0, Math.min(2, cfg.chunkRadius));
        int countBefore = 0;
        String dim = ctx.dimensionId() == null ? "" : ctx.dimensionId();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                Deque<Long> q = chunkKillTimes.get(new ChunkKey(dim, ctx.chunkX() + dx, ctx.chunkZ() + dz));
                if (q != null) {
                    pruneQueue(q, cutoff);
                    countBefore += q.size();
                }
            }
        }

        // 记录本次击杀时间
        ChunkKey center = new ChunkKey(dim, ctx.chunkX(), ctx.chunkZ());
        Deque<Long> centerQueue = chunkKillTimes.computeIfAbsent(center, k -> new ArrayDeque<>());
        centerQueue.addLast(nowMs);
        int killNumber = countBefore + 1;

        int fullKills = Math.max(1, cfg.chunkFullKills);
        int maxKills = Math.max(fullKills, cfg.chunkMaxKills);
        if (killNumber <= fullKills) {
            return Verdict.pass(1.0D, killNumber);
        }
        if (killNumber > maxKills) {
            return Verdict.block(BlockReason.CHUNK_LIMIT, killNumber);
        }
        if (maxKills == fullKills) {
            return Verdict.pass(cfg.chunkMinRate, killNumber);
        }
        double minRate = Math.max(0.0D, Math.min(1.0D, cfg.chunkMinRate));
        double progress = (double) (killNumber - fullKills) / (double) (maxKills - fullKills);
        double rate = 1.0D - progress * (1.0D - minRate);
        return Verdict.pass(Math.max(minRate, Math.min(1.0D, rate)), killNumber);
    }

    public synchronized void clear() {
        chunkKillTimes.clear();
        lastPruneMs = 0L;
    }

    public synchronized int trackedBucketCount() {
        return chunkKillTimes.size();
    }

    private void maybePruneStaleBuckets(long cutoff, long nowMs) {
        if (nowMs - lastPruneMs < 30_000L) {
            return;
        }
        lastPruneMs = nowMs;
        Iterator<Map.Entry<ChunkKey, Deque<Long>>> it = chunkKillTimes.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Long> q = it.next().getValue();
            pruneQueue(q, cutoff);
            if (q.isEmpty()) {
                it.remove();
            }
        }
    }

    private static void pruneQueue(Deque<Long> q, long cutoff) {
        while (!q.isEmpty() && q.peekFirst() < cutoff) {
            q.removeFirst();
        }
    }
}
