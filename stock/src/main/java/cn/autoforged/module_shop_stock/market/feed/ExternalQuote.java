package cn.autoforged.module_shop_stock.market.feed;

/**
 * 外部数据源返回的一次原始行情快照（不可变纯 Java DTO）。
 */
public record ExternalQuote(
        String externalSymbol,
        double price,
        double prevClose,
        double dayOpen,
        double dayHigh,
        double dayLow,
        double volume,
        long quoteEpochSec,
        long fetchedEpochSec,
        boolean marketOpen,
        String providerName) {

    public boolean isValid() {
        return externalSymbol != null && !externalSymbol.isEmpty()
                && Double.isFinite(price) && price > 0.0D;
    }

    public long scaledPrice(double priceScale) {
        return RealFeedPolicy.scaleExternalPrice(this.price, priceScale);
    }

    public long scaledPrevClose(double priceScale, long fallback) {
        return this.prevClose > 0.0D && Double.isFinite(this.prevClose)
                ? RealFeedPolicy.scaleExternalPrice(this.prevClose, priceScale)
                : fallback;
    }

    public long scaledDayOpen(double priceScale, long fallback) {
        return this.dayOpen > 0.0D && Double.isFinite(this.dayOpen)
                ? RealFeedPolicy.scaleExternalPrice(this.dayOpen, priceScale)
                : fallback;
    }

    public long scaledDayHigh(double priceScale, long fallback) {
        return this.dayHigh > 0.0D && Double.isFinite(this.dayHigh)
                ? RealFeedPolicy.scaleExternalPrice(this.dayHigh, priceScale)
                : fallback;
    }

    public long scaledDayLow(double priceScale, long fallback) {
        return this.dayLow > 0.0D && Double.isFinite(this.dayLow)
                ? RealFeedPolicy.scaleExternalPrice(this.dayLow, priceScale)
                : fallback;
    }
}
