package cn.autoforged.module_shop_stock.market.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RealFeedSavedCodecTest {
    private static final class MapTag implements RealFeedSavedCodec.TagReader, RealFeedSavedCodec.TagWriter {
        final Map<String, Object> map = new LinkedHashMap<>();

        @Override
        public boolean contains(String key) {
            return map.containsKey(key);
        }

        @Override
        public String getString(String key) {
            Object v = map.get(key);
            return v instanceof String s ? s : "";
        }

        @Override
        public long getLong(String key) {
            Object v = map.get(key);
            return v instanceof Number n ? n.longValue() : 0L;
        }

        @Override
        public double getDouble(String key) {
            Object v = map.get(key);
            return v instanceof Number n ? n.doubleValue() : 0.0D;
        }

        @Override
        public void putString(String key, String value) {
            map.put(key, value);
        }

        @Override
        public void putLong(String key, long value) {
            map.put(key, value);
        }

        @Override
        public void putDouble(String key, double value) {
            map.put(key, value);
        }
    }

    @Test
    void loadsLegacyZip22EntriesAsSimulatedWithSafeDefaults() {
        // Legacy zip-2.2 / 2.5 NBT contains none of the v2.6 real-feed keys
        MapTag legacyDefTag = new MapTag();
        StockDef def = new StockDef("FARM", "丰穗农团", "stock.module_shop_stock.farm", "农业", 100L, 0.018D, 4200L);
        RealFeedSavedCodec.readDefFields(legacyDefTag, def);

        assertEquals(PriceSource.SIMULATED, def.priceSource);
        assertEquals("", def.externalSymbol);
        assertEquals(1.0D, def.priceScale, 1e-9);
        assertEquals("auto", def.providerOverride);
        assertFalse(def.isRealFeed());

        MapTag legacyQuoteTag = new MapTag();
        Quote quote = new Quote(118L);
        RealFeedSavedCodec.readQuoteFields(legacyQuoteTag, def, quote);
        assertEquals(FeedStatus.SIMULATED, quote.feedStatus);
        assertEquals(0L, quote.lastFeedEpochSec);
        assertEquals(0.0D, quote.rawExternalPrice, 1e-9);
        assertEquals("", quote.feedProviderName);

        MapTag legacyPosTag = new MapTag();
        Position pos = new Position();
        RealFeedSavedCodec.readPositionFields(legacyPosTag, pos);
        assertEquals(0L, pos.lastLongOpenAt);
        assertEquals(0L, pos.lastShortOpenAt);

        // Simulated def/quote omit v2.6 extra keys when saving
        MapTag outDef = new MapTag();
        RealFeedSavedCodec.writeDefFields(def, outDef);
        assertTrue(outDef.map.isEmpty());
        MapTag outQuote = new MapTag();
        RealFeedSavedCodec.writeQuoteFields(def, quote, outQuote);
        assertTrue(outQuote.map.isEmpty());
    }

    @Test
    void roundTripsRealFeedDefQuoteAndPositionWithRestartStaleSafety() {
        StockDef btc = new StockDef("BTC", "比特币", null, "加密", 4715L, 0.045D, 5000L,
                PriceSource.REAL_CRYPTO, "BTC-USDT", 0.1D, "okx");
        MapTag defTag = new MapTag();
        RealFeedSavedCodec.writeDefFields(btc, defTag);

        StockDef loadedBtc = new StockDef("BTC", "比特币", null, "加密", 4715L, 0.045D, 5000L);
        RealFeedSavedCodec.readDefFields(defTag, loadedBtc);
        assertEquals(PriceSource.REAL_CRYPTO, loadedBtc.priceSource);
        assertEquals("BTC-USDT", loadedBtc.externalSymbol);
        assertEquals(0.1D, loadedBtc.priceScale, 1e-9);
        assertEquals("okx", loadedBtc.providerOverride);

        // Even if saved while LIVE, reloading MUST restore STALE_PAUSED until fresh live tick arrives!
        Quote quote = new Quote(4715L);
        quote.feedStatus = FeedStatus.LIVE;
        quote.lastFeedEpochSec = 1_798_863_588L;
        quote.rawExternalPrice = 47_150.0D;
        quote.feedProviderName = "OKX";
        quote.marketVolume = 678_010L;
        MapTag quoteTag = new MapTag();
        RealFeedSavedCodec.writeQuoteFields(btc, quote, quoteTag);

        Quote reloadedQuote = new Quote(4715L);
        RealFeedSavedCodec.readQuoteFields(quoteTag, loadedBtc, reloadedQuote);
        assertEquals(FeedStatus.STALE_PAUSED, reloadedQuote.feedStatus);
        assertEquals(1_798_863_588L, reloadedQuote.lastFeedEpochSec);
        assertEquals(47_150.0D, reloadedQuote.rawExternalPrice, 1e-6);
        assertEquals("OKX", reloadedQuote.feedProviderName);
        assertEquals(678_010L, reloadedQuote.marketVolume);

        // Position hold-cooldown timestamps persist across restarts
        Position pos = new Position();
        pos.lastLongOpenAt = 1_798_863_588_123L;
        pos.lastShortOpenAt = 1_798_863_589_456L;
        MapTag posTag = new MapTag();
        RealFeedSavedCodec.writePositionFields(pos, posTag);

        Position reloadedPos = new Position();
        RealFeedSavedCodec.readPositionFields(posTag, reloadedPos);
        assertEquals(1_798_863_588_123L, reloadedPos.lastLongOpenAt);
        assertEquals(1_798_863_589_456L, reloadedPos.lastShortOpenAt);
    }

    @Test
    void sanitizesCorruptedScaleAndNormalizesExternalSymbolOnLoad() {
        MapTag dirty = new MapTag();
        dirty.putString("priceSource", "REAL_STOCK");
        dirty.putString("externalSymbol", "600519.SS");
        dirty.putDouble("priceScale", -5.0D);
        dirty.putString("providerOverride", "  ");

        StockDef def = new StockDef("MOUTAI", "贵州茅台", null, "A股", 1568L, 0.02D, 5000L);
        RealFeedSavedCodec.readDefFields(dirty, def);
        assertEquals(PriceSource.REAL_STOCK, def.priceSource);
        assertEquals("sh600519", def.externalSymbol);
        assertEquals(1.0D, def.priceScale, 1e-9);
        assertEquals("auto", def.providerOverride);
    }
}
