package cn.autoforged.module_shop_stock.market.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FeedParsersTest {
    @Test
    void parsesTencentBatchAndMarketOpenState() {
        String payload = """
                v_sh600519="1~贵州茅台~600519~1568.00~1565.00~1567.90~28825~15288~13537~1568.00~3~1567.85~1~1567.79~1~1567.68~1~1567.66~3~1568.12~2~1568.18~3~1569.03~1~1569.12~1~1569.88~1~~20261231103000~3.00~0.19~1576.00~1555.88~1568.00/28825/4513419388~28825~451342~0.23~23.86~~1576.00~1555.88";
                v_hk00700="100~腾讯控股~00700~350.600~352.800~350.000~11393768.0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~~2026/12/31 10:30:05~-2.200~-0.62~354.400~346.400~0~11393768.0~0~0~0~~0~0";
                v_usNVDA="200~英伟达~NVDA.OQ~134.85~136.67~135.45~141320351~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~0~~2026-12-30 16:00:01~-1.82~-1.33~136.64~133.91~0~141320351~0~0~0~~27.52~";
                v_pv_none_match="1";
                """;
        // Thursday 2026-12-31 10:31:00 CST (Asia/Shanghai) -> A-share & HK open, US closed (21:31 EST previous night)
        Instant now = LocalDateTime.of(2026, 12, 31, 10, 31, 0)
                .atZone(MarketSessionHelper.ZONE_CN).toInstant();
        Map<String, ExternalQuote> map = FeedParsers.parseTencentQuotes(payload, now);

        assertEquals(3, map.size());
        ExternalQuote moutai = map.get("sh600519");
        assertNotNull(moutai);
        assertEquals(1568.0D, moutai.price(), 1e-6);
        assertEquals(1565.0D, moutai.prevClose(), 1e-6);
        assertEquals(1576.0D, moutai.dayHigh(), 1e-6);
        assertEquals(1555.88D, moutai.dayLow(), 1e-6);
        assertEquals("Tencent", moutai.providerName());
        assertEquals("贵州茅台", moutai.displayName());
        assertEquals(2_882_500L, moutai.marketVolumeLong()); // A-share lots (28825) * 100
        assertTrue(moutai.marketOpen());

        ExternalQuote tencent = map.get("hk00700");
        assertNotNull(tencent);
        assertEquals(350.6D, tencent.price(), 1e-6);
        assertEquals("腾讯控股", tencent.displayName());
        assertEquals(11_393_768L, tencent.marketVolumeLong());
        assertTrue(tencent.marketOpen());

        ExternalQuote nvda = map.get("usNVDA");
        assertNotNull(nvda);
        assertEquals(134.85D, nvda.price(), 1e-6);
        assertEquals(136.67D, nvda.prevClose(), 1e-6);
        assertEquals("英伟达", nvda.displayName());
        assertEquals(141_320_351L, nvda.marketVolumeLong());
        assertFalse(nvda.marketOpen());
    }

    @Test
    void detectsTencentSuspendedStockAsClosed() {
        StringBuilder sb = new StringBuilder("v_sh600519=\"");
        String[] fields = new String[45];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = "";
        }
        fields[0] = "1";
        fields[1] = "贵州茅台";
        fields[2] = "600519";
        fields[3] = "1568.00";
        fields[4] = "1568.00";
        fields[5] = "1568.00";
        fields[6] = "0";
        fields[30] = "20261231103000";
        fields[33] = "1568.00";
        fields[34] = "1568.00";
        fields[40] = "S"; // Suspended
        sb.append(String.join("~", fields)).append("\";");

        Instant now = LocalDateTime.of(2026, 12, 31, 10, 31, 0)
                .atZone(MarketSessionHelper.ZONE_CN).toInstant();
        ExternalQuote q = FeedParsers.parseTencentQuotes(sb.toString(), now).get("sh600519");
        assertNotNull(q);
        assertFalse(q.marketOpen());
    }

    @Test
    void parsesEastmoneyQuoteAndKlines() {
        String quoteJson = """
                {"rc":0,"data":{"f43":156800,"f44":157600,"f45":155588,"f46":156790,"f47":28825,"f57":"600519","f58":"贵州茅台","f59":2,"f60":156500,"f292":13}}
                """;
        ExternalQuote closed = FeedParsers.parseEastmoneyQuote("sh600519", quoteJson, Instant.ofEpochSecond(1_798_863_600L));
        assertNotNull(closed);
        assertEquals(1568.0D, closed.price(), 1e-6);
        assertEquals(1565.0D, closed.prevClose(), 1e-6);
        assertEquals("Eastmoney", closed.providerName());
        assertEquals("贵州茅台", closed.displayName());
        assertEquals(2_882_500L, closed.marketVolumeLong());
        assertFalse(closed.marketOpen());

        ExternalQuote open = FeedParsers.parseEastmoneyQuote("sh600519",
                quoteJson.replace("\"f292\":13", "\"f292\":2"), Instant.ofEpochSecond(1_798_863_600L));
        assertNotNull(open);
        assertTrue(open.marketOpen());

        String klineJson = """
                {"rc":0,"data":{"code":"600519","klines":["2026-12-31 09:31,1567.90,1573.00,1576.00,1565.02,1009","2026-12-31 09:32,1574.33,1567.89,1574.50,1567.89,233"]}}
                """;
        List<ExternalCandle> candles = FeedParsers.parseEastmoneyKlines("sh600519", klineJson);
        assertEquals(2, candles.size());
        assertEquals(1567.90D, candles.get(0).open(), 1e-6);
        assertEquals(1576.00D, candles.get(0).high(), 1e-6);
        assertEquals(1565.02D, candles.get(0).low(), 1e-6);
        assertEquals(1573.00D, candles.get(0).close(), 1e-6);
    }

    @Test
    void parsesYahooQuoteAndCandles() {
        String json = """
                {
                  "chart": {
                    "result": [{
                      "meta": {
                        "shortName": "NVIDIA Corporation",
                        "regularMarketPrice": 134.85,
                        "chartPreviousClose": 136.67,
                        "regularMarketDayHigh": 136.64,
                        "regularMarketDayLow": 133.91,
                        "regularMarketVolume": 141320351,
                        "regularMarketTime": 1798735000,
                        "currentTradingPeriod": {
                          "regular": {"start": 1798727400, "end": 1798750800}
                        }
                      },
                      "timestamp": [1798727400, 1798727700, 1798728000],
                      "indicators": {
                        "quote": [{
                          "open": [135.45, null, 135.60],
                          "high": [135.90, null, 135.85],
                          "low": [135.10, null, 135.40],
                          "close": [135.83, null, 135.80],
                          "volume": [1000, null, 1200]
                        }]
                      }
                    }]
                  }
                }
                """;
        ExternalQuote live = FeedParsers.parseYahooQuote("usNVDA", json, Instant.ofEpochSecond(1798735100L));
        assertNotNull(live);
        assertEquals(134.85D, live.price(), 1e-6);
        assertEquals(136.67D, live.prevClose(), 1e-6);
        assertEquals(135.45D, live.dayOpen(), 1e-6);
        assertTrue(live.marketOpen());
        assertEquals("Yahoo", live.providerName());
        assertEquals("NVIDIA Corporation", live.displayName());
        assertEquals(141_320_351L, live.marketVolumeLong());

        ExternalQuote afterClose = FeedParsers.parseYahooQuote("usNVDA", json, Instant.ofEpochSecond(1798760000L));
        assertNotNull(afterClose);
        assertFalse(afterClose.marketOpen());

        List<ExternalCandle> candles = FeedParsers.parseYahooCandles(json);
        assertEquals(2, candles.size());
        assertEquals(135.45D, candles.get(0).open(), 1e-6);
        assertEquals(135.80D, candles.get(1).close(), 1e-6);
    }

    @Test
    void parsesTencentDailyKlines() {
        String json = """
                {"code":0,"data":{"usNVDA.OQ":{"qfqday":[["2026-12-17","130.41","137.77","138.46","130.35","391140005.00"]]}}}
                """;
        List<ExternalCandle> candles = FeedParsers.parseTencentDailyKlines("usNVDA", json);
        assertEquals(1, candles.size());
        assertEquals(130.41D, candles.get(0).open(), 1e-6);
        assertEquals(138.46D, candles.get(0).high(), 1e-6);
        assertEquals(130.35D, candles.get(0).low(), 1e-6);
        assertEquals(137.77D, candles.get(0).close(), 1e-6);
    }

    @Test
    void parsesOkxGateAndBinanceCryptoFeeds() {
        Instant now = Instant.ofEpochSecond(1_798_863_600L);

        // OKX
        String okxTicker = """
                {"code":"0","data":[{"instId":"BTC-USDT","last":"47150","open24h":"49250.5","high24h":"49657.1","low24h":"46397.8","vol24h":"6627.03","ts":"1798863588567"}],"msg":""}
                """;
        ExternalQuote okx = FeedParsers.parseOkxTicker("BTC-USDT", okxTicker, now);
        assertNotNull(okx);
        assertEquals(47150.0D, okx.price(), 1e-6);
        assertEquals(49250.5D, okx.prevClose(), 1e-6);
        assertTrue(okx.marketOpen());
        assertEquals("OKX", okx.providerName());
        assertEquals("BTC", okx.displayName());
        assertEquals(6627L, okx.marketVolumeLong());

        String okxCandles = """
                {"code":"0","data":[["1798863540000","47186.5","47190","47150","47150","11.5"],["1798863480000","47185.8","47196.8","47182.6","47186.5","0.75"]]}
                """;
        List<ExternalCandle> okxList = FeedParsers.parseOkxCandles(okxCandles);
        assertEquals(2, okxList.size());
        assertTrue(okxList.get(0).epochSec() < okxList.get(1).epochSec()); // sorted ascending

        // Gate.io
        String gateTicker = """
                [{"currency_pair":"BTC_USDT","last":"47148.6","change_percentage":"-4.26","base_volume":"9738.05","high_24h":"49652.3","low_24h":"46407.4"}]
                """;
        ExternalQuote gate = FeedParsers.parseGateTicker("BTC-USDT", gateTicker, now);
        assertNotNull(gate);
        assertEquals(47148.6D, gate.price(), 1e-6);
        assertEquals(47148.6D / (1.0D - 0.0426D), gate.prevClose(), 0.05D);
        assertTrue(gate.marketOpen());
        assertEquals("Gate", gate.providerName());

        String gateCandles = """
                [["1798863420","405249.15","47188","47200","47157.3","47171.1","8.59","true"]]
                """;
        List<ExternalCandle> gateList = FeedParsers.parseGateCandles(gateCandles);
        assertEquals(1, gateList.size());
        assertEquals(47171.1D, gateList.get(0).open(), 1e-6);
        assertEquals(47200.0D, gateList.get(0).high(), 1e-6);
        assertEquals(47157.3D, gateList.get(0).low(), 1e-6);
        assertEquals(47188.0D, gateList.get(0).close(), 1e-6);

        // Binance 24hr + price-only fallback + klines
        String bin24 = """
                {"symbol":"BTCUSDT","prevClosePrice":"49248.91","lastPrice":"47134.19","openPrice":"49248.91","highPrice":"49657.06","lowPrice":"46411.19","volume":"18551.6","closeTime":1798863592003}
                """;
        ExternalQuote bin = FeedParsers.parseBinanceTicker("BTC-USDT", bin24, now);
        assertNotNull(bin);
        assertEquals(47134.19D, bin.price(), 1e-6);
        assertEquals("Binance", bin.providerName());
        assertTrue(bin.marketOpen());

        ExternalQuote binSimple = FeedParsers.parseBinanceTicker("BTC-USDT",
                "{\"symbol\":\"BTCUSDT\",\"price\":\"47200.50\"}", now);
        assertNotNull(binSimple);
        assertEquals(47200.50D, binSimple.price(), 1e-6);

        String binKlines = """
                [[1798863420000,"47172.58","47181.21","47151.90","47181.21","6.61",1798863479999]]
                """;
        List<ExternalCandle> binList = FeedParsers.parseBinanceKlines(binKlines);
        assertEquals(1, binList.size());
        assertEquals(47172.58D, binList.get(0).open(), 1e-6);
        assertEquals(47181.21D, binList.get(0).close(), 1e-6);
    }

    @Test
    void handlesMalformedPayloadsGracefully() {
        Instant now = Instant.now();
        assertTrue(FeedParsers.parseTencentQuotes("garbage", now).isEmpty());
        assertNull(FeedParsers.parseEastmoneyQuote("sh600519", "{bad json", now));
        assertNull(FeedParsers.parseYahooQuote("usNVDA", "{\"chart\":{\"result\":[]}}", now));
        assertNull(FeedParsers.parseOkxTicker("BTC-USDT", "{\"code\":\"51001\",\"data\":[]}", now));
        assertNull(FeedParsers.parseGateTicker("BTC-USDT", "[]", now));
        assertNull(FeedParsers.parseBinanceTicker("BTC-USDT", "{\"code\":-1121}", now));
    }
}
