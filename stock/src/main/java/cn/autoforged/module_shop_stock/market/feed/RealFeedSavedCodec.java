package cn.autoforged.module_shop_stock.market.feed;

import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import javax.annotation.Nullable;

/**
 * 实盘扩展持久化字段的纯 Java 编解码器（供 {@code StockMarketSavedData} 直接委托调用，
 * 同时支持在无 Minecraft 依赖的 JUnit 环境中精确验证 zip-2.2 旧存档向后兼容性与 v2.6 往返序列化）。
 */
public final class RealFeedSavedCodec {
    public interface TagReader {
        boolean contains(String key);
        String getString(String key);
        long getLong(String key);
        double getDouble(String key);
    }

    public interface TagWriter {
        void putString(String key, String value);
        void putLong(String key, long value);
        void putDouble(String key, double value);
    }

    private RealFeedSavedCodec() {
    }

    /** 读取 StockDef 的 v2.6 实盘字段；旧存档缺失全部字段时安全回退为 SIMULATED。 */
    public static void readDefFields(TagReader in, StockDef def) {
        def.priceSource = in.contains("priceSource")
                ? PriceSource.parse(in.getString("priceSource"))
                : PriceSource.SIMULATED;
        if (def.isRealFeed()) {
            String rawExt = in.getString("externalSymbol");
            String normExt = FeedSymbolNormalizer.normalize(def.priceSource, rawExt);
            def.externalSymbol = normExt.isEmpty() ? (rawExt == null ? "" : rawExt.trim()) : normExt;
        } else {
            def.externalSymbol = "";
        }
        def.priceScale = in.contains("priceScale")
                ? StockDef.sanitizeScale(in.getDouble("priceScale"))
                : 1.0D;
        String override = in.contains("providerOverride") ? in.getString("providerOverride") : "auto";
        def.providerOverride = (override == null || override.isBlank()) ? "auto" : override.trim();
    }

    /** 写入 StockDef 的 v2.6 实盘字段；纯模拟盘保持精简不写多余键。 */
    public static void writeDefFields(StockDef def, TagWriter out) {
        if (!def.isRealFeed()) {
            return;
        }
        out.putString("priceSource", def.priceSource.name());
        out.putString("externalSymbol", def.externalSymbol == null ? "" : def.externalSymbol);
        out.putDouble("priceScale", StockDef.sanitizeScale(def.priceScale));
        out.putString("providerOverride",
                (def.providerOverride == null || def.providerOverride.isBlank()) ? "auto" : def.providerOverride);
    }

    /**
     * 读取 Quote 的 v2.6 实盘运行时字段。
     * <p>安全保证：重启读档时，实盘标的强制初始化为 {@link FeedStatus#STALE_PAUSED} 直至首次拉取到最新外盘报价，
     * 防止陈旧关服前价格被套利；模拟盘恒为 {@link FeedStatus#SIMULATED}。
     */
    public static void readQuoteFields(TagReader in, @Nullable StockDef def, Quote quote) {
        if (def != null && def.isRealFeed()) {
            quote.feedStatus = FeedStatus.STALE_PAUSED;
            quote.lastFeedEpochSec = Math.max(0L, in.getLong("lastFeedEpochSec"));
            double raw = in.getDouble("rawExternalPrice");
            quote.rawExternalPrice = Double.isFinite(raw) && raw > 0.0D ? raw : 0.0D;
            String prov = in.getString("feedProviderName");
            quote.feedProviderName = prov == null ? "" : prov;
            quote.marketVolume = Math.max(0L, in.getLong("marketVolume"));
        } else {
            quote.feedStatus = FeedStatus.SIMULATED;
            quote.lastFeedEpochSec = 0L;
            quote.rawExternalPrice = 0.0D;
            quote.feedProviderName = "";
            quote.marketVolume = 0L;
        }
    }

    public static void writeQuoteFields(@Nullable StockDef def, Quote quote, TagWriter out) {
        if (def == null || !def.isRealFeed()) {
            return;
        }
        FeedStatus status = quote.feedStatus == null ? FeedStatus.STALE_PAUSED : quote.feedStatus;
        out.putString("feedStatus", status.name());
        out.putLong("lastFeedEpochSec", Math.max(0L, quote.lastFeedEpochSec));
        out.putDouble("rawExternalPrice", Double.isFinite(quote.rawExternalPrice) ? quote.rawExternalPrice : 0.0D);
        out.putString("feedProviderName", quote.feedProviderName == null ? "" : quote.feedProviderName);
        if (quote.marketVolume > 0L) {
            out.putLong("marketVolume", quote.marketVolume);
        }
    }

    /** 读取 Position 的实盘开仓时间戳（防重登/重启绕过最小持仓冷静期）；旧档缺失默认 0。 */
    public static void readPositionFields(TagReader in, Position position) {
        position.lastLongOpenAt = Math.max(0L, in.getLong("lastLongOpenAt"));
        position.lastShortOpenAt = Math.max(0L, in.getLong("lastShortOpenAt"));
    }

    public static void writePositionFields(Position position, TagWriter out) {
        if (position.lastLongOpenAt > 0L) {
            out.putLong("lastLongOpenAt", position.lastLongOpenAt);
        }
        if (position.lastShortOpenAt > 0L) {
            out.putLong("lastShortOpenAt", position.lastShortOpenAt);
        }
    }
}
