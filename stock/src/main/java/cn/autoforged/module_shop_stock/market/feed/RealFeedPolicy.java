package cn.autoforged.module_shop_stock.market.feed;

import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.StockDef;

/**
 * 实盘防套利与高精度价格折算策略（纯 Java，无 Minecraft 依赖）：
 * <ul>
 *   <li>外部浮点价格 × {@code priceScale} → v3.0 定点 {@code priceMicro}（{@code × 10_000}，零小数截断）</li>
 *   <li>最小持仓冷静期（防提前看外盘闪电买入秒卖套利）</li>
 *   <li>自适应小数档位实盘买卖点差（如 SOL 57.47 → 买一 57.44 / 卖一 57.50，杜绝 56/58 粗糙假价差）</li>
 * </ul>
 */
public final class RealFeedPolicy {
    public static final long MAX_SCALED_PRICE = PriceMath.MAX_PRICE_MICRO;

    private RealFeedPolicy() {
    }

    /** 把外部原价按倍率折算为 v3.0 定点价格（priceMicro，× 10_000），安全截断至 [1, MAX_PRICE_MICRO]。 */
    public static long scaleExternalPrice(double rawPrice, double priceScale) {
        if (!Double.isFinite(rawPrice) || rawPrice <= 0.0D) {
            return 1L;
        }
        return PriceMath.fromDouble(rawPrice * StockDef.sanitizeScale(priceScale));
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

    /** 实盘买一价（priceMicro，按总点差的一半向下偏移并对齐自适应小数 tick）。 */
    public static long realFeedBid1(long midPriceMicro, int spreadBps) {
        long mid = Math.max(1L, midPriceMicro);
        if (spreadBps <= 0) {
            return mid;
        }
        long half = halfSpreadMicro(mid, spreadBps);
        long tick = PriceMath.adaptiveTickMicro(mid);
        long raw = Math.max(1L, mid - half);
        long aligned = PriceMath.alignDown(raw, tick);
        if (aligned >= mid) {
            aligned = Math.max(1L, mid - Math.min(tick, Math.max(1L, mid - 1L)));
        }
        return Math.max(1L, aligned);
    }

    /** 实盘卖一价（priceMicro，按总点差的一半向上偏移并对齐自适应小数 tick）。 */
    public static long realFeedAsk1(long midPriceMicro, int spreadBps) {
        long mid = Math.max(1L, midPriceMicro);
        if (spreadBps <= 0) {
            return mid;
        }
        long half = halfSpreadMicro(mid, spreadBps);
        long tick = PriceMath.adaptiveTickMicro(mid);
        long raw = Math.min(MAX_SCALED_PRICE, mid + half);
        long aligned = PriceMath.alignUp(raw, tick);
        if (aligned <= mid) {
            aligned = Math.min(MAX_SCALED_PRICE, mid + tick);
        }
        return Math.min(MAX_SCALED_PRICE, aligned);
    }

    /** 单边半价差（priceMicro）。spreadBps 为总点差（如 10 bps = 0.10%），单边 = spreadBps / 20000。 */
    public static long halfSpreadMicro(long midPriceMicro, int spreadBps) {
        if (spreadBps <= 0) {
            return 0L;
        }
        double raw = Math.max(1L, midPriceMicro) * (spreadBps / 20_000.0D);
        return Math.max(1L, Math.round(raw));
    }

    /** 兼容旧方法名。 */
    public static long halfSpreadCoins(long midPriceMicro, int spreadBps) {
        return halfSpreadMicro(midPriceMicro, spreadBps);
    }

    /**
     * 解析编辑/新增标的时的有效 {@code priceScale}：
     * 若表单未显式携带 {@code priceScale}（3.0 精简表单默认省略），则保留旧标的已有倍率，
     * 防止编辑旧 v2.6 迁移标的的名称/板块时意外把 {@code 0.1}/{@code 0.01} 覆盖为 {@code 1.0} 引发百倍跳价。
     */
    public static double preservePriceScaleOnEdit(boolean hasExplicitScale, double explicitScale,
            double existingScale) {
        if (hasExplicitScale && Double.isFinite(explicitScale) && explicitScale > 0.0D) {
            return StockDef.sanitizeScale(explicitScale);
        }
        return StockDef.sanitizeScale(existingScale);
    }
}
