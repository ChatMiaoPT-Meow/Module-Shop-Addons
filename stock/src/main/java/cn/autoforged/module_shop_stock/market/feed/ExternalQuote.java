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
        String providerName,
        String displayName) {

    public ExternalQuote {
        displayName = displayName == null ? "" : displayName.trim();
        providerName = providerName == null ? "" : providerName.trim();
    }

    /** 兼容 11 参构造（无自动抓取名称时默认为空字符串）。 */
    public ExternalQuote(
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
        this(externalSymbol, price, prevClose, dayOpen, dayHigh, dayLow, volume,
                quoteEpochSec, fetchedEpochSec, marketOpen, providerName, "");
    }

    public boolean isValid() {
        return externalSymbol != null && !externalSymbol.isEmpty()
                && Double.isFinite(price) && price > 0.0D;
    }

    /** 返回外部真实市场当日/24H 成交量（安全截断为非负整数）。 */
    public long marketVolumeLong() {
        if (!Double.isFinite(this.volume) || this.volume <= 0.0D) {
            return 0L;
        }
        if (this.volume >= 1_000_000_000_000_000.0D) {
            return 1_000_000_000_000_000L;
        }
        return Math.max(0L, Math.round(this.volume));
    }

    /** 换算为 v3.0 定点价格（priceMicro，× 10_000）。 */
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
