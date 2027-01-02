package cn.autoforged.module_shop_stock.market.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.StockDef;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class RealFeedSafetyTest {
    @Test
    void scalesExternalPricesSafely() {
        // v3.0 fixed-point: priceMicro = rawPrice * priceScale * 10_000
        assertEquals(47_150_000L, RealFeedPolicy.scaleExternalPrice(47150.0D, 0.1D));
        assertEquals(1_348_500L, RealFeedPolicy.scaleExternalPrice(134.85D, 1.0D));
        assertEquals(3_245L, RealFeedPolicy.scaleExternalPrice(0.3245D, 1.0D));
        assertEquals(1L, RealFeedPolicy.scaleExternalPrice(0.000001D, 0.1D));
        assertEquals(1L, RealFeedPolicy.scaleExternalPrice(Double.NaN, 1.0D));
        assertEquals(1L, RealFeedPolicy.scaleExternalPrice(-50.0D, 1.0D));
        assertEquals(RealFeedPolicy.MAX_SCALED_PRICE, RealFeedPolicy.scaleExternalPrice(1_000_000_000.0D, 10.0D));
    }

    @Test
    void circuitBreakerTripsOnFailuresAndStalenessAndRecovers() {
        FeedCircuitBreaker breaker = new FeedCircuitBreaker();
        long t0 = 1_800_000_000L;

        // Before first quote -> STALE_PAUSED
        assertEquals(FeedStatus.STALE_PAUSED, breaker.evaluate("BTC", PriceSource.REAL_CRYPTO, t0, 5, 3));
        assertEquals(FeedStatus.SIMULATED, breaker.evaluate("FARM", PriceSource.SIMULATED, t0, 5, 3));

        // Fresh crypto quote -> LIVE
        ExternalQuote btcQuote = new ExternalQuote("BTC-USDT", 47150.0D, 47000.0D, 47000.0D,
                48000.0D, 46000.0D, 1000.0D, t0, t0, true, "OKX");
        breaker.recordSuccess("BTC", btcQuote, t0);
        assertEquals(FeedStatus.LIVE, breaker.evaluate("BTC", PriceSource.REAL_CRYPTO, t0 + 10L, 5, 3));

        // 2 failures (< maxFailures=3) still LIVE if snapshot fresh
        breaker.recordFailure("BTC", "timeout");
        breaker.recordFailure("BTC", "timeout");
        assertEquals(FeedStatus.LIVE, breaker.evaluate("BTC", PriceSource.REAL_CRYPTO, t0 + 15L, 5, 3));

        // 3rd consecutive failure -> STALE_PAUSED (blocks trading!)
        breaker.recordFailure("BTC", "timeout");
        assertEquals(FeedStatus.STALE_PAUSED, breaker.evaluate("BTC", PriceSource.REAL_CRYPTO, t0 + 16L, 5, 3));
        assertTrue(FeedStatus.STALE_PAUSED.blocksMarketOrder());
        assertTrue(FeedStatus.STALE_PAUSED.blocksLimitOrder());

        // Fresh success resets circuit breaker -> LIVE again
        breaker.recordSuccess("BTC", btcQuote, t0 + 20L);
        assertEquals(FeedStatus.LIVE, breaker.evaluate("BTC", PriceSource.REAL_CRYPTO, t0 + 21L, 5, 3));

        // Snapshot older than pollSeconds * 4 (20s) -> STALE_PAUSED even with 0 failures
        assertEquals(FeedStatus.STALE_PAUSED, breaker.evaluate("BTC", PriceSource.REAL_CRYPTO, t0 + 45L, 5, 3));

        // Real stock market closed -> MARKET_CLOSED (blocks market order, allows resting limit order)
        ExternalQuote closedNvda = new ExternalQuote("usNVDA", 134.85D, 136.67D, 135.45D,
                136.64D, 133.91D, 1000.0D, t0, t0, false, "Tencent");
        breaker.recordSuccess("NVDA", closedNvda, t0);
        assertEquals(FeedStatus.MARKET_CLOSED, breaker.evaluate("NVDA", PriceSource.REAL_STOCK, t0 + 5L, 5, 3));
        assertTrue(FeedStatus.MARKET_CLOSED.blocksMarketOrder());
        assertFalse(FeedStatus.MARKET_CLOSED.blocksLimitOrder());
    }

    @Test
    void enforcesAntiArbitrageHoldCooldownAndSpread() {
        StockDef realDef = new StockDef("BTC", "比特币", null, "加密", 4700L, 0.045D, 5000L,
                PriceSource.REAL_CRYPTO, "BTC-USDT", 0.1D, "auto");
        StockDef simDef = new StockDef("FARM", "丰穗农团", null, "农业", 100L, 0.018D, 4200L);

        Position pos = new Position();
        long openAt = 1_800_000_000_000L;
        pos.lastLongOpenAt = openAt;
        pos.lastShortOpenAt = openAt;

        // Simulated stock has zero cooldown
        assertEquals(0L, RealFeedPolicy.holdCooldownRemainingSeconds(simDef, pos, Order.Action.SELL, openAt + 1_000L, 30));

        // Opening BUY / SHORT has zero cooldown
        assertEquals(0L, RealFeedPolicy.holdCooldownRemainingSeconds(realDef, pos, Order.Action.BUY, openAt + 1_000L, 30));
        assertEquals(0L, RealFeedPolicy.holdCooldownRemainingSeconds(realDef, pos, Order.Action.SHORT, openAt + 1_000L, 30));

        // SELL & COVER blocked during 30s cooldown
        assertEquals(29L, RealFeedPolicy.holdCooldownRemainingSeconds(realDef, pos, Order.Action.SELL, openAt + 1_000L, 30));
        assertEquals(1L, RealFeedPolicy.holdCooldownRemainingSeconds(realDef, pos, Order.Action.COVER, openAt + 29_500L, 30));

        // Unlocked right at 30s
        assertEquals(0L, RealFeedPolicy.holdCooldownRemainingSeconds(realDef, pos, Order.Action.SELL, openAt + 30_000L, 30));
        assertEquals(0L, RealFeedPolicy.holdCooldownRemainingSeconds(realDef, pos, Order.Action.COVER, openAt + 30_000L, 30));

        // Spread enforcement on v3.0 priceMicro (574_700 = $57.47, 10 bps -> bid1 57.44 / ask1 57.50)
        long mid = 574_700L;
        long bid = RealFeedPolicy.realFeedBid1(mid, 10);
        long ask = RealFeedPolicy.realFeedAsk1(mid, 10);
        assertEquals(574_400L, bid);
        assertEquals(575_000L, ask);
        assertTrue(bid < mid && ask > mid);
        assertEquals(mid, RealFeedPolicy.realFeedBid1(mid, 0));
        assertEquals(mid, RealFeedPolicy.realFeedAsk1(mid, 0));
    }

    @Test
    void detectsExchangeSessionsAndHolidayStaleQuotes() {
        // A-share weekday morning (Thu 2026-12-31 10:00 CST)
        Instant cnOpen = LocalDateTime.of(2026, 12, 31, 10, 0).atZone(MarketSessionHelper.ZONE_CN).toInstant();
        assertTrue(MarketSessionHelper.isStockMarketOpen("sh600519", cnOpen, cnOpen.getEpochSecond() - 60, false));
        // Holiday check: weekday morning but quote timestamp is 24h old -> closed!
        assertFalse(MarketSessionHelper.isStockMarketOpen("sh600519", cnOpen, cnOpen.getEpochSecond() - 86_400, false));
        // Lunch break (12:15 CST) -> closed
        Instant cnLunch = LocalDateTime.of(2026, 12, 31, 12, 15).atZone(MarketSessionHelper.ZONE_CN).toInstant();
        assertFalse(MarketSessionHelper.isStockMarketOpen("sh600519", cnLunch, cnLunch.getEpochSecond() - 30, false));
        // Weekend (Sat 2027-01-02 10:00 CST) -> closed
        Instant cnSat = LocalDateTime.of(2027, 1, 2, 10, 0).atZone(MarketSessionHelper.ZONE_CN).toInstant();
        assertFalse(MarketSessionHelper.isStockMarketOpen("sh600519", cnSat, cnSat.getEpochSecond() - 10, false));

        // US weekday regular (Wed 2026-12-30 10:30 EST) -> open; 17:00 EST -> closed
        Instant usOpen = LocalDateTime.of(2026, 12, 30, 10, 30).atZone(MarketSessionHelper.ZONE_US).toInstant();
        assertTrue(MarketSessionHelper.isStockMarketOpen("usNVDA", usOpen, usOpen.getEpochSecond() - 30, false));
        Instant usAfter = LocalDateTime.of(2026, 12, 30, 17, 0).atZone(MarketSessionHelper.ZONE_US).toInstant();
        assertFalse(MarketSessionHelper.isStockMarketOpen("usNVDA", usAfter, usAfter.getEpochSecond() - 30, false));
    }

    @Test
    void parsesProxyAndRelayUrlCorrectly() {
        InetSocketAddress p1 = FeedHttpClient.parseProxyAddress("127.0.0.1:7890");
        assertNotNull(p1);
        assertEquals("127.0.0.1", p1.getHostString());
        assertEquals(7890, p1.getPort());

        InetSocketAddress p2 = FeedHttpClient.parseProxyAddress("http://proxy.local:8080/");
        assertNotNull(p2);
        assertEquals("proxy.local", p2.getHostString());
        assertEquals(8080, p2.getPort());

        assertNull(FeedHttpClient.parseProxyAddress(""));
        assertNull(FeedHttpClient.parseProxyAddress("invalid-no-port"));
        assertNull(FeedHttpClient.parseProxyAddress("host:99999"));

        assertEquals("https://qt.gtimg.cn/q=usNVDA",
                FeedHttpClient.rewriteUrl("https://qt.gtimg.cn/q=usNVDA", ""));
        assertEquals("https://relay.example.com/proxy?url=https%3A%2F%2Fqt.gtimg.cn%2Fq%3DusNVDA",
                FeedHttpClient.rewriteUrl("https://qt.gtimg.cn/q=usNVDA", "https://relay.example.com/proxy"));
        assertEquals("https://relay.example.com/p?target=https%3A%2F%2Fqt.gtimg.cn%2Fq%3DusNVDA&k=1",
                FeedHttpClient.rewriteUrl("https://qt.gtimg.cn/q=usNVDA", "https://relay.example.com/p?target={url}&k=1"));
    }
}
