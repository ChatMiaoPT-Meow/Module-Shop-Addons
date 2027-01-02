package cn.autoforged.module_shop_stock.market.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_stock.market.PriceSource;
import org.junit.jupiter.api.Test;

class FeedSymbolNormalizerTest {
    @Test
    void normalizesCryptoVariantsAndProviderMappings() {
        assertEquals("BTC-USDT", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "BTC"));
        assertEquals("BTC-USDT", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "btcusdt"));
        assertEquals("BTC-USDT", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "BTC/USDT"));
        assertEquals("BTC-USDT", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "btc_usdt"));
        assertEquals("BTC-USDT", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, " BTC-USDT "));
        assertEquals("ETH-USDC", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "ETHUSDC"));
        assertEquals("SOL-USDT", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "sol"));
        assertEquals("", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, ""));
        assertEquals("", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "A"));
        assertEquals("", FeedSymbolNormalizer.normalize(PriceSource.REAL_CRYPTO, "BTC-USDT-PERP"));

        assertEquals("BTC-USDT", FeedSymbolNormalizer.toOkxInstId("BTC-USDT"));
        assertEquals("BTC_USDT", FeedSymbolNormalizer.toGatePair("BTC-USDT"));
        assertEquals("BTCUSDT", FeedSymbolNormalizer.toBinanceSymbol("BTC-USDT"));
    }

    @Test
    void normalizesStockVariantsAndProviderMappings() {
        // A-share
        assertEquals("sh600519", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "sh600519"));
        assertEquals("sh600519", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "SH600519"));
        assertEquals("sh600519", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "600519.SH"));
        assertEquals("sh600519", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "600519.SS"));
        assertEquals("sh600519", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "600519"));
        assertEquals("sz000001", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "000001"));
        assertEquals("sz300750", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "300750.SZ"));
        assertEquals("bj430047", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "430047"));

        // HK
        assertEquals("hk00700", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "hk00700"));
        assertEquals("hk00700", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "0700.HK"));
        assertEquals("hk00700", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "700.HK"));

        // US (including tickers starting with "US" like USB / USFD and class shares like BRK.B)
        assertEquals("usNVDA", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "usNVDA"));
        assertEquals("usNVDA", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "usnvda"));
        assertEquals("usNVDA", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "NVDA"));
        assertEquals("usNVDA", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "NVDA.OQ"));
        assertEquals("usAAPL", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "US.AAPL"));
        assertEquals("usAAPL", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "AAPL.US"));
        assertEquals("usUSB", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "USB"));
        assertEquals("usUSFD", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "USFD"));
        assertEquals("usSHOP", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "SHOP"));
        assertEquals("usSHAK", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "SHAK"));
        assertEquals("usHKD", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "HKD"));
        assertEquals("usBJ", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "BJ"));
        assertEquals("usBRK.B", FeedSymbolNormalizer.normalize(PriceSource.REAL_STOCK, "BRK.B"));

        assertFalse(FeedSymbolNormalizer.isValid(PriceSource.REAL_STOCK, "   "));
        assertFalse(FeedSymbolNormalizer.isValid(PriceSource.REAL_STOCK, "sh123"));
        assertFalse(FeedSymbolNormalizer.isValid(PriceSource.REAL_STOCK, "hk123456"));
        assertTrue(FeedSymbolNormalizer.isValid(PriceSource.SIMULATED, ""));

        // Yahoo & Eastmoney conversions
        assertEquals("600519.SS", FeedSymbolNormalizer.toYahooSymbol("sh600519"));
        assertEquals("000001.SZ", FeedSymbolNormalizer.toYahooSymbol("sz000001"));
        assertEquals("0700.HK", FeedSymbolNormalizer.toYahooSymbol("hk00700"));
        assertEquals("NVDA", FeedSymbolNormalizer.toYahooSymbol("usNVDA"));
        assertEquals("BRK-B", FeedSymbolNormalizer.toYahooSymbol("usBRK.B"));

        assertEquals("1.600519", FeedSymbolNormalizer.toEastmoneySecId("sh600519"));
        assertEquals("0.000001", FeedSymbolNormalizer.toEastmoneySecId("sz000001"));
        assertEquals("116.00700", FeedSymbolNormalizer.toEastmoneySecId("hk00700"));
    }
}
