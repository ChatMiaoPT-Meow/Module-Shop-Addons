package cn.autoforged.module_shop_stock.market.feed;

import cn.autoforged.module_shop_stock.market.Bar;

/**
 * 外部历史 K 线单根柱（不可变纯 Java DTO）。
 */
public record ExternalCandle(
        long epochSec,
        double open,
        double high,
        double low,
        double close,
        double volume) {

    public boolean isValid() {
        return epochSec > 0L
                && Double.isFinite(open) && open > 0.0D
                && Double.isFinite(high) && high > 0.0D
                && Double.isFinite(low) && low > 0.0D
                && Double.isFinite(close) && close > 0.0D;
    }

    public Bar toBar(double priceScale) {
        long o = RealFeedPolicy.scaleExternalPrice(this.open, priceScale);
        long c = RealFeedPolicy.scaleExternalPrice(this.close, priceScale);
        long h = Math.max(Math.max(o, c), RealFeedPolicy.scaleExternalPrice(this.high, priceScale));
        long l = Math.max(1L, Math.min(Math.min(o, c), RealFeedPolicy.scaleExternalPrice(this.low, priceScale)));
        long v = Double.isFinite(this.volume) && this.volume > 0.0D
                ? Math.min(1_000_000_000_000L, Math.max(1L, Math.round(this.volume)))
                : 1L;
        Bar bar = new Bar(this.epochSec, o, h, l, c, v);
        bar.seeded = false;
        return bar;
    }
}
