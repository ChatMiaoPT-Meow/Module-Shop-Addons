package cn.autoforged.module_shop_stock.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_stock.StockMarket;
import cn.autoforged.module_shop_stock.market.bars.BarCodec;
import cn.autoforged.module_shop_stock.market.bars.BarPeriod;
import cn.autoforged.module_shop_stock.market.bars.BarSeries;
import cn.autoforged.module_shop_stock.market.feed.ExternalCandle;
import cn.autoforged.module_shop_stock.market.feed.FeedSymbolNormalizer;
import cn.autoforged.module_shop_stock.market.feed.RealFeedPolicy;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class PriceMathAndV3Test {

    @Test
    void buyRoundsUpAndSellRoundsDownPreventingAnyFractionalMoneyPrinting() {
        // Tiny fractional trade at SOL $57.47 (574_700 micro) for 0.0001 share (1 micro)
        long solPrice = PriceMath.fromDouble(57.47D);
        assertEquals(574_700L, solPrice);
        assertEquals(1L, PriceMath.buyCoinsCeil(solPrice, 1L)); // ceil(0.005747) = 1 coin
        assertEquals(0L, PriceMath.sellCoinsFloor(solPrice, 1L)); // floor(0.005747) = 0 -> rejected on SELL!

        // Exhaustive anti-exploit sweep across sub-dollar, mid-price, and BTC-scale prices
        long[] prices = {
                PriceMath.fromDouble(0.0005D),
                PriceMath.fromDouble(0.1842D),
                PriceMath.fromDouble(0.3245D),
                PriceMath.fromDouble(2.15D),
                PriceMath.fromDouble(57.47D),
                PriceMath.fromDouble(337.33D),
                PriceMath.fromDouble(1568.00D),
                PriceMath.fromDouble(46_902.50D),
                PriceMath.fromDouble(125_000.75D)
        };
        long[] qtys = {1L, 2L, 5L, 10L, 21L, 99L, 100L, 333L, 1_000L, 2_500L, 5_000L, 10_000L, 123_456L};
        int[] spreads = {0, 10, 30};
        int[] fees = {0, 30};

        for (long mid : prices) {
            for (int spread : spreads) {
                long ask = RealFeedPolicy.realFeedAsk1(mid, spread);
                long bid = RealFeedPolicy.realFeedBid1(mid, spread);
                assertTrue(ask >= mid && bid <= mid);
                for (long q : qtys) {
                    long buyGross = PriceMath.buyCoinsCeil(ask, q);
                    long sellGross = PriceMath.sellCoinsFloor(bid, q);
                    assertTrue(buyGross >= 1L, "buy must always cost >= 1 coin");
                    assertTrue(buyGross >= sellGross,
                            "buyCeil must never be below sellFloor: mid=" + mid + " q=" + q);
                    for (int feeBps : fees) {
                        long minFee = feeBps > 0 ? 1L : 0L;
                        long buyPaid = buyGross + PriceMath.fee(buyGross, feeBps, minFee);
                        long sellReceived = Math.max(0L, sellGross - PriceMath.fee(sellGross, feeBps, minFee));
                        assertTrue(buyPaid >= sellReceived,
                                "round-trip loop must never generate profit");
                        if (spread > 0 || feeBps > 0) {
                            assertTrue(buyPaid > sellReceived || sellReceived == 0L,
                                    "spread/fee must enforce strict friction");
                        }
                    }
                }
            }
        }
    }

    @Test
    void bigIntegerMathHandlesExtremeValuesWithoutOverflow() {
        // $10,000,000 per share * 100,000 shares = 1_000_000_000_000 coins (fits in long safely)
        long highPrice = PriceMath.fromDouble(10_000_000.0D);
        long bigQty = PriceMath.qtyFromDouble(100_000.0D);
        assertEquals(1_000_000_000_000L, PriceMath.buyCoinsCeil(highPrice, bigQty));
        assertEquals(1_000_000_000_000L, PriceMath.sellCoinsFloor(highPrice, bigQty));

        // Invalid inputs
        assertEquals(-1L, PriceMath.buyCoinsCeil(0L, 10_000L));
        assertEquals(-1L, PriceMath.buyCoinsCeil(10_000L, 0L));
        assertEquals(0L, PriceMath.sellCoinsFloor(0L, 10_000L));
        assertEquals(0L, PriceMath.sellCoinsFloor(10_000L, 0L));
    }

    @Test
    void maxQtyForBudgetSolvesExactMaxAffordableFractionalShares() {
        // 100 coins at BTC $46,902.50 with 30 bps fee (minFee=1) -> ~0.0021 BTC (21 micro)
        long btcPrice = PriceMath.fromDouble(46_902.50D);
        long btcQty = PriceMath.maxQtyForBudget(100L, btcPrice, 30, 1L);
        assertTrue(btcQty >= 20L && btcQty <= 22L, "expected ~0.0021 BTC, got " + btcQty);
        long btcCost = PriceMath.buyCoinsCeil(btcPrice, btcQty);
        assertTrue(btcCost + PriceMath.fee(btcCost, 30, 1L) <= 100L);
        long btcNextCost = PriceMath.buyCoinsCeil(btcPrice, btcQty + 1L);
        assertTrue(btcNextCost + PriceMath.fee(btcNextCost, 30, 1L) > 100L, "must be maximal");

        // 100 coins at AAPL $337.33 -> ~0.29 shares
        long aaplPrice = PriceMath.fromDouble(337.33D);
        long aaplQty = PriceMath.maxQtyForBudget(100L, aaplPrice, 30, 1L);
        assertTrue(aaplQty >= 2900L && aaplQty <= 3000L);
        long aaplCost = PriceMath.buyCoinsCeil(aaplPrice, aaplQty);
        assertTrue(aaplCost + PriceMath.fee(aaplCost, 30, 1L) <= 100L);
        long aaplNext = PriceMath.buyCoinsCeil(aaplPrice, aaplQty + 1L);
        assertTrue(aaplNext + PriceMath.fee(aaplNext, 30, 1L) > 100L);

        // 1 coin budget at BTC $46,902.50 -> 0.0001 BTC costs ceil(4.69) = 5 coins -> unaffordable (0L)
        assertEquals(0L, PriceMath.maxQtyForBudget(1L, btcPrice, 30, 1L));
        // 100 coins at DOGE $0.1842 -> ~537 shares
        long dogePrice = PriceMath.fromDouble(0.1842D);
        long dogeQty = PriceMath.maxQtyForBudget(100L, dogePrice, 30, 1L);
        assertTrue(dogeQty > 5_000_000L);
        long dogeCost = PriceMath.buyCoinsCeil(dogePrice, dogeQty);
        assertTrue(dogeCost + PriceMath.fee(dogeCost, 30, 1L) <= 100L);
    }

    @Test
    void decimalKlinePrecisionPreservesSubIntegerCandlesAndHighPriceAssets() {
        // SOL 1m candles oscillating within $57.41 .. $57.52 must NOT flatten into 57 <-> 58 steps!
        List<ExternalCandle> solCandles = List.of(
                new ExternalCandle(1_800_000_000L, 57.47D, 57.52D, 57.41D, 57.49D, 12_540.0D),
                new ExternalCandle(1_800_000_060L, 57.49D, 57.55D, 57.44D, 57.46D, 9_820.0D),
                // Sub-dollar DOGE candle
                new ExternalCandle(1_800_000_120L, 0.3245D, 0.3289D, 0.3210D, 0.3267D, 1_500_000.0D),
                // Ultra-high BTC / BRK.A candle exceeding 32-bit int max (> $214,748.36)
                new ExternalCandle(1_800_000_180L, 315_420.55D, 316_000.00D, 314_888.25D, 315_900.10D, 450.0D)
        );
        BarSeries src = new BarSeries(64);
        for (ExternalCandle c : solCandles) {
            src.add(c.toBar(1.0D));
        }
        BarSeries dst = new BarSeries(64);
        BarCodec.unpack(BarCodec.pack(src), dst);

        assertEquals(4, dst.size());
        Bar b0 = dst.get(0);
        assertEquals(574_700L, b0.open);
        assertEquals(575_200L, b0.high);
        assertEquals(574_100L, b0.low);
        assertEquals(574_900L, b0.close);
        assertEquals(12_540L, b0.volume);

        Bar b2 = dst.get(2);
        assertEquals(3_245L, b2.open);
        assertEquals(3_289L, b2.high);
        assertEquals(3_210L, b2.low);
        assertEquals(3_267L, b2.close);

        Bar b3 = dst.get(3);
        assertEquals(3_154_205_500L, b3.open);
        assertEquals(3_160_000_000L, b3.high);
        assertEquals(3_148_882_500L, b3.low);
        assertEquals(3_159_001_000L, b3.close);
    }

    @Test
    void realisticDecimalOrderbookSpreadsHaveTightAdaptiveTicks() {
        // SOL 57.47 with 10 bps spread -> ~57.44 / 57.50 (NOT 56 / 58!)
        long sol = PriceMath.fromDouble(57.47D);
        long solBid = RealFeedPolicy.realFeedBid1(sol, 10);
        long solAsk = RealFeedPolicy.realFeedAsk1(sol, 10);
        assertEquals(574_400L, solBid);
        assertEquals(575_000L, solAsk);
        assertTrue((solAsk - solBid) / (double) sol < 0.002D, "spread must stay tight (~0.10%)");

        // AAPL 337.33 with 10 bps spread -> 337.15 / 337.50
        long aapl = PriceMath.fromDouble(337.33D);
        assertEquals(3_371_500L, RealFeedPolicy.realFeedBid1(aapl, 10));
        assertEquals(3_375_000L, RealFeedPolicy.realFeedAsk1(aapl, 10));

        // DOGE 0.3245 with 10 bps spread -> 0.3243 / 0.3247
        long doge = PriceMath.fromDouble(0.3245D);
        assertEquals(3_243L, RealFeedPolicy.realFeedBid1(doge, 10));
        assertEquals(3_247L, RealFeedPolicy.realFeedAsk1(doge, 10));
    }

    @Test
    void seedsAll26RealWorldPresetsAcross4SectorsAt1To1Scale() {
        assertEquals(26, RealFeedPresets.ALL.size());
        assertEquals(26, StockMarket.SEED.size());

        Map<String, Long> bySector = RealFeedPresets.ALL.stream()
                .collect(Collectors.groupingBy(RealFeedPresets.Preset::sector, Collectors.counting()));
        assertEquals(8L, bySector.get("加密"));
        assertEquals(8L, bySector.get("美股"));
        assertEquals(6L, bySector.get("A股"));
        assertEquals(4L, bySector.get("港股"));

        Set<String> seenSymbols = new HashSet<>();
        Set<String> seenExternals = new HashSet<>();
        for (StockDef def : StockMarket.SEED) {
            assertTrue(StockMarket.isValidSymbol(def.symbol), "invalid symbol " + def.symbol);
            assertTrue(seenSymbols.add(def.symbol), "duplicate symbol " + def.symbol);
            assertTrue(seenExternals.add(def.externalSymbol), "duplicate external " + def.externalSymbol);
            assertTrue(def.isRealFeed(), def.symbol + " must be real feed");
            assertEquals(1.0D, def.priceScale, 1e-9, def.symbol + " must be 1:1 true price");
            assertTrue(def.basePrice >= 1L);
        }
    }

    @Test
    void migratesLegacyV2DataLosslesslyToV3FixedPoint() {
        StockDef def = new StockDef("FARM", "丰穗农团", "stock.module_shop_stock.farm", "农业", 100L, 0.018D, 4200L);
        Quote quote = new Quote(125L);
        quote.prevClose = 120L;
        quote.dayOpen = 121L;
        quote.dayHigh = 130L;
        quote.dayLow = 118L;
        quote.bars.add(new Bar(1_800_000_000L, 121L, 130L, 118L, 125L, 500L));
        quote.book.backfillFromSource();

        Position pos = new Position();
        pos.quantity = 50L;
        pos.locked = 10L;
        pos.cost = 6_000L; // avg cost = 120.00
        pos.shortQuantity = 20L;
        pos.shortLocked = 5L;
        pos.shortProceeds = 2_600L; // avg short = 130.00
        pos.shortMargin = 2_600L;

        Order buyOrder = new Order();
        buyOrder.action = Order.Action.BUY;
        buyOrder.price = 120L;
        buyOrder.quantity = 10L;
        buyOrder.filled = 2L;
        buyOrder.escrow = 960L; // coins — MUST NOT be scaled!
        buyOrder.traded = 240L; // coins — MUST NOT be scaled!

        Order sellOrder = new Order();
        sellOrder.action = Order.Action.SELL;
        sellOrder.price = 135L;
        sellOrder.quantity = 10L;
        sellOrder.filled = 0L;
        sellOrder.escrow = 10L; // shares — MUST be scaled x10_000!

        LegacyMigration.migrateAll(List.of(def), List.of(quote), List.of(pos), List.of(buyOrder, sellOrder));

        assertEquals(1_000_000L, def.basePrice);
        assertEquals(1_250_000L, quote.price);
        assertEquals(1_200_000L, quote.prevClose);
        assertEquals(1_300_000L, quote.bars.get(0).high);
        assertEquals(1_250_000L, quote.book.series(BarPeriod.D1).get(0).close);
        assertEquals(500L, quote.bars.get(0).volume); // bar volume unchanged

        assertEquals(500_000L, pos.quantity);
        assertEquals(100_000L, pos.locked);
        assertEquals(6_000L, pos.cost);
        assertEquals(1_200_000L, pos.averageCost()); // 120.00 preserved!
        assertEquals(200_000L, pos.shortQuantity);
        assertEquals(50_000L, pos.shortLocked);
        assertEquals(2_600L, pos.shortProceeds);
        assertEquals(1_300_000L, pos.averageShortPrice()); // 130.00 preserved!
        // Portfolio valuation matches original 50 * 125 = 6250 coins!
        assertEquals(6_250L, PriceMath.sellCoinsFloor(quote.price, pos.quantity));

        assertEquals(1_200_000L, buyOrder.price);
        assertEquals(100_000L, buyOrder.quantity);
        assertEquals(20_000L, buyOrder.filled);
        assertEquals(960L, buyOrder.escrow); // coins untouched
        assertEquals(240L, buyOrder.traded); // coins untouched

        assertEquals(1_350_000L, sellOrder.price);
        assertEquals(100_000L, sellOrder.quantity);
        assertEquals(100_000L, sellOrder.escrow); // locked shares scaled x10_000
    }

    @Test
    void autoDetectsSingleFieldRealSymbolsCleanly() {
        var amd = FeedSymbolNormalizer.detect("AMD");
        assertNotNull(amd);
        assertEquals(PriceSource.REAL_STOCK, amd.priceSource());
        assertEquals("usAMD", amd.externalSymbol());
        assertEquals("AMD", amd.suggestedSymbol());
        assertEquals("美股", amd.sector());

        var moutai = FeedSymbolNormalizer.detect("600519");
        assertNotNull(moutai);
        assertEquals(PriceSource.REAL_STOCK, moutai.priceSource());
        assertEquals("sh600519", moutai.externalSymbol());
        assertEquals("MOUTAI", moutai.suggestedSymbol());
        assertEquals("A股", moutai.sector());

        var customA = FeedSymbolNormalizer.detect("sh600036");
        assertNotNull(customA);
        assertEquals(PriceSource.REAL_STOCK, customA.priceSource());
        assertEquals("sh600036", customA.externalSymbol());
        assertEquals("SH600036", customA.suggestedSymbol());
        assertEquals("A股", customA.sector());

        var hk = FeedSymbolNormalizer.detect("0700.HK");
        assertNotNull(hk);
        assertEquals(PriceSource.REAL_STOCK, hk.priceSource());
        assertEquals("hk00700", hk.externalSymbol());
        assertEquals("TENCENT", hk.suggestedSymbol());
        assertEquals("港股", hk.sector());

        var pepe = FeedSymbolNormalizer.detect("pepe-usdt");
        assertNotNull(pepe);
        assertEquals(PriceSource.REAL_CRYPTO, pepe.priceSource());
        assertEquals("PEPE-USDT", pepe.externalSymbol());
        assertEquals("PEPE", pepe.suggestedSymbol());
        assertEquals("加密", pepe.sector());

        var sui = FeedSymbolNormalizer.detect("SUI");
        assertNotNull(sui);
        assertEquals(PriceSource.REAL_CRYPTO, sui.priceSource());
        assertEquals("SUI-USDT", sui.externalSymbol());
        assertEquals("SUI", sui.suggestedSymbol());
        assertEquals("加密", sui.sector());

        var brk = FeedSymbolNormalizer.detect("BRK.B");
        assertNotNull(brk);
        assertEquals(PriceSource.REAL_STOCK, brk.priceSource());
        assertEquals("usBRK.B", brk.externalSymbol());
        assertEquals("BRKB", brk.suggestedSymbol());
        assertTrue(StockMarket.isValidSymbol(brk.suggestedSymbol()));

        assertNull(FeedSymbolNormalizer.detect("   "));
    }

    @Test
    void formatsAndParsesDecimalPricesAndFractionalQuantities() {
        assertEquals("46,902.50", PriceMath.formatPrice(469_025_000L));
        assertEquals("57.47", PriceMath.formatPrice(574_700L));
        assertEquals("0.3245", PriceMath.formatPrice(3_245L));

        assertEquals("0.0025", PriceMath.formatQty(25L));
        assertEquals("0.5", PriceMath.formatQty(5_000L));
        assertEquals("2", PriceMath.formatQty(20_000L));
        assertEquals("100", PriceMath.formatQty(1_000_000L));

        assertEquals(574_700L, PriceMath.parsePriceMicro("57.47"));
        assertEquals(469_025_000L, PriceMath.parsePriceMicro("46,902.50"));
        assertEquals(-1L, PriceMath.parsePriceMicro("-5"));
        assertEquals(25L, PriceMath.parseQtyMicro("0.0025"));
        assertEquals(10_000L, PriceMath.parseQtyMicro("1"));
        assertEquals(-1L, PriceMath.parseQtyMicro("0"));
    }

    @Test
    void preservesLegacyPriceScaleWhenAdminEditOmitsPriceScale() {
        // Migrated v2.6 stock with priceScale=0.01 edited in 3.0 simplified AdminView (no priceScale sent)
        assertEquals(0.01D, RealFeedPolicy.preservePriceScaleOnEdit(false, Double.NaN, 0.01D), 1e-9D);
        assertEquals(0.1D, RealFeedPolicy.preservePriceScaleOnEdit(false, 0.0D, 0.1D), 1e-9D);
        // Explicit valid scale overrides
        assertEquals(0.5D, RealFeedPolicy.preservePriceScaleOnEdit(true, 0.5D, 0.01D), 1e-9D);
        // Brand-new stock without prior scale defaults to 1.0
        assertEquals(1.0D, RealFeedPolicy.preservePriceScaleOnEdit(false, Double.NaN, 1.0D), 1e-9D);
    }
}
