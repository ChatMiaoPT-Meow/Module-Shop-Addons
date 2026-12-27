package cn.autoforged.module_shop_mobdrop.server;

import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * 玩家死亡掉落星币判定与计算引擎（纯 Java，零 Minecraft 运行时依赖，便于单元测试）。
 *
 * <p>支持三种自由配置模式：
 * <ul>
 *     <li>{@link LossMode#PERCENT}：按余额百分比扣除（支持小数百分比 + 可选最小保底与最大封顶）；</li>
 *     <li>{@link LossMode#FIXED}：每次死亡扣除固定数值；</li>
 *     <li>{@link LossMode#RANGE}：在 {@code [minLoss, maxLoss]} 区间随机扣除。</li>
 * </ul>
 * 所有模式均受「保底免扣余额 {@code protectedBalance}」保护，绝不会扣超可用余额。
 */
public final class DeathLossEngine {
    public enum LossMode {
        PERCENT,
        FIXED,
        RANGE;

        public static LossMode parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return PERCENT;
            }
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "FIXED" -> FIXED;
                case "RANGE" -> RANGE;
                default -> PERCENT;
            };
        }
    }

    public enum SkipReason {
        NONE,
        DISABLED,
        GAMEMODE_EXEMPT,
        OP_EXEMPT,
        KEEP_INVENTORY,
        NOT_PVP,
        DIMENSION_EXEMPT,
        COOLDOWN,
        ZERO_LOSS
    }

    public record DeathContext(
            UUID victimId,
            long currentBalance,
            String dimensionId,
            boolean keepInventory,
            boolean creativeOrSpectator,
            boolean victimIsOp,
            UUID pvpKillerId,
            boolean killerIsFake
    ) {
        public boolean isPvpKill() {
            return pvpKillerId != null && !pvpKillerId.equals(victimId);
        }
    }

    public record Result(
            boolean triggered,
            long lossAmount,
            long pvpTransferAmount,
            SkipReason skipReason
    ) {
        public static Result skip(SkipReason reason) {
            return new Result(false, 0L, 0L, reason);
        }

        public static Result deduct(long loss, long pvpTransfer) {
            return new Result(true, loss, pvpTransfer, SkipReason.NONE);
        }
    }

    private final Map<UUID, Long> lastPenaltyMs = new HashMap<>();

    /**
     * 完整评估一次玩家死亡是否触发星币扣除、应扣多少、以及 PvP 转移多少给击杀者。
     */
    public synchronized Result evaluate(DeathContext ctx, DeathLossConfig cfg, long nowMs, RandomGenerator rng) {
        if (ctx == null || cfg == null || !cfg.enabled) {
            return Result.skip(SkipReason.DISABLED);
        }
        if (cfg.exemptCreativeSpectator && ctx.creativeOrSpectator()) {
            return Result.skip(SkipReason.GAMEMODE_EXEMPT);
        }
        if (cfg.exemptOps && ctx.victimIsOp()) {
            return Result.skip(SkipReason.OP_EXEMPT);
        }
        if (cfg.respectKeepInventory && ctx.keepInventory()) {
            return Result.skip(SkipReason.KEEP_INVENTORY);
        }
        if (cfg.onlyPvp && !ctx.isPvpKill()) {
            return Result.skip(SkipReason.NOT_PVP);
        }
        if (isDimensionExempt(ctx.dimensionId(), cfg)) {
            return Result.skip(SkipReason.DIMENSION_EXEMPT);
        }
        if (cfg.cooldownSeconds > 0 && ctx.victimId() != null) {
            Long prev = lastPenaltyMs.get(ctx.victimId());
            if (prev != null && (nowMs - prev) < cfg.cooldownSeconds * 1000L) {
                return Result.skip(SkipReason.COOLDOWN);
            }
        }

        long loss = calculateLoss(ctx.currentBalance(), cfg, rng);
        if (loss <= 0L) {
            return Result.skip(SkipReason.ZERO_LOSS);
        }

        if (ctx.victimId() != null) {
            lastPenaltyMs.put(ctx.victimId(), nowMs);
        }

        long pvpTransfer = 0L;
        if (cfg.pvpTransferToKiller && ctx.isPvpKill() && !ctx.killerIsFake()) {
            double ratio = Math.max(0.0D, Math.min(1.0D, cfg.pvpTransferRatio));
            pvpTransfer = Math.min(loss, Math.max(0L, Math.round(loss * ratio)));
        }
        return Result.deduct(loss, pvpTransfer);
    }

    /**
     * 纯计算：给定当前余额与配置，算出本次应扣除的星币数（已施加保底余额保护与上下限钳制）。
     */
    public static long calculateLoss(long currentBalance, DeathLossConfig cfg, RandomGenerator rng) {
        if (cfg == null || currentBalance <= 0L) {
            return 0L;
        }
        long protectedBal = Math.max(0L, cfg.protectedBalance);
        long available = currentBalance - protectedBal;
        if (available <= 0L) {
            return 0L;
        }

        LossMode mode = LossMode.parse(cfg.mode);
        long raw;
        switch (mode) {
            case FIXED -> raw = Math.max(0L, cfg.fixedAmount);
            case RANGE -> {
                long lo = Math.max(0L, Math.min(cfg.minLoss, cfg.maxLoss));
                long hi = Math.max(lo, Math.max(cfg.minLoss, cfg.maxLoss));
                if (hi <= 0L) {
                    raw = 0L;
                } else if (lo == hi) {
                    raw = lo;
                } else {
                    long span = hi - lo;
                    raw = span == Long.MAX_VALUE ? lo + Math.abs(rng.nextLong()) : lo + rng.nextLong(span + 1L);
                }
            }
            case PERCENT -> {
                double pct = Math.max(0.0D, Math.min(100.0D, cfg.percent));
                raw = Math.round(currentBalance * (pct / 100.0D));
                if (cfg.minLoss > 0L) {
                    raw = Math.max(cfg.minLoss, raw);
                }
                if (cfg.maxLoss > 0L) {
                    raw = Math.min(cfg.maxLoss, raw);
                }
            }
            default -> raw = 0L;
        }

        return Math.min(available, Math.max(0L, raw));
    }

    /**
     * 试算预览：给定示例余额，返回当前草稿规则下的展示区间 {@code [min, max]}（客户端管理页实时预览用）。
     */
    public static long[] previewRange(long sampleBalance, DeathLossConfig cfg) {
        if (cfg == null || sampleBalance <= 0L) {
            return new long[]{0L, 0L};
        }
        long available = Math.max(0L, sampleBalance - Math.max(0L, cfg.protectedBalance));
        if (available <= 0L) {
            return new long[]{0L, 0L};
        }
        LossMode mode = LossMode.parse(cfg.mode);
        if (mode == LossMode.RANGE) {
            long lo = Math.min(available, Math.max(0L, Math.min(cfg.minLoss, cfg.maxLoss)));
            long hi = Math.min(available, Math.max(lo, Math.max(cfg.minLoss, cfg.maxLoss)));
            return new long[]{lo, hi};
        }
        long exact = calculateLoss(sampleBalance, cfg, new java.util.Random(0L));
        return new long[]{exact, exact};
    }

    public synchronized void clear() {
        lastPenaltyMs.clear();
    }

    public synchronized void clearPlayer(UUID playerId) {
        if (playerId != null) {
            lastPenaltyMs.remove(playerId);
        }
    }

    private static boolean isDimensionExempt(String dimId, DeathLossConfig cfg) {
        if (dimId == null || dimId.isBlank() || cfg.exemptDimensions == null || cfg.exemptDimensions.isEmpty()) {
            return false;
        }
        String norm = dimId.trim().toLowerCase(Locale.ROOT);
        for (String item : cfg.exemptDimensions) {
            if (item != null && item.trim().toLowerCase(Locale.ROOT).equals(norm)) {
                return true;
            }
        }
        return false;
    }
}
