package cn.autoforged.module_shop_stock.market.feed;

import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.StockDef;

/**
 * 实盘防套利与价格折算策略（纯 Java，无 Minecraft 依赖）：
 * <ul>
 *   <li>外部浮点价格 × {@code priceScale} → 安全范围游戏内整数价格</li>
 *   <li>最小持仓冷静期（防提前看外盘闪电买入秒卖套利）</li>
 *   <li>实盘买卖点差（防零点差无风险搬砖）</li>
 * </ul>
 */
public final class RealFeedPolicy {
    public static final long MAX_SCALED_PRICE = 100_000_000L;

    private RealFeedPolicy() {
    }

    /** 把外部原价按倍率折算为游戏币整数价，安全截断至 [1, 100_000_000]。 */
    public static long scaleExternalPrice(double rawPrice, double priceScale) {
        if (!Double.isFinite(rawPrice) || rawPrice <= 0.0D) {
            return 1L;
        }
        double scaled = rawPrice * StockDef.sanitizeScale(priceScale);
        if (!Double.isFinite(scaled) || scaled <= 1.0D) {
            return 1L;
        }
        if (scaled >= MAX_SCALED_PRICE) {
            return MAX_SCALED_PRICE;
        }
        return Math.max(1L, Math.round(scaled));
    }

    /**
     * 计算实盘标的平仓（SELL / COVER）剩余冷静期秒数；0 表示可正常平仓。
     */
    public static long holdCooldownRemainingSeconds(StockDef def, Position position, Order.Action action,
            long nowMillis, int minHoldSeconds) {
        if (def == null || !def.isRealFeed() || position == null || minHoldSeconds <= 0) {
            return 0L;
        }
        long openedAt;
        if (action == Order.Action.SELL) {
            openedAt = position.lastLongOpenAt;
        } else if (action == Order.Action.COVER) {
            openedAt = position.lastShortOpenAt;
        } else {
            return 0L;
        }
        if (openedAt <= 0L) {
            return 0L;
        }
        long unlockAt = openedAt + minHoldSeconds * 1000L;
        if (nowMillis >= unlockAt) {
            return 0L;
        }
        long remainingMs = unlockAt - nowMillis;
        return Math.max(1L, (remainingMs + 999L) / 1000L);
    }

    /** 实盘买一价（总点差 spreadBps 的一半向下偏移，玩家卖出/卖空时成交）。 */
    public static long realFeedBid1(long midPrice, int spreadBps) {
        long mid = Math.max(1L, midPrice);
        if (spreadBps <= 0) {
            return mid;
        }
        long half = halfSpreadCoins(mid, spreadBps);
        return Math.max(1L, mid - half);
    }

    /** 实盘卖一价（总点差 spreadBps 的一半向上偏移，玩家买入/平空时成交）。 */
    public static long realFeedAsk1(long midPrice, int spreadBps) {
        long mid = Math.max(1L, midPrice);
        if (spreadBps <= 0) {
            return mid;
        }
        long half = halfSpreadCoins(mid, spreadBps);
        return Math.min(MAX_SCALED_PRICE, mid + half);
    }

    public static long halfSpreadCoins(long midPrice, int spreadBps) {
        if (spreadBps <= 0) {
            return 0L;
        }
        // spreadBps 为总点差（如 30 bps = 0.30%），单边半价差 = spreadBps / 20000
        double raw = Math.max(1L, midPrice) * (spreadBps / 20_000.0D);
        return Math.max(1L, Math.round(raw));
    }
}
