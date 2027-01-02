package cn.autoforged.module_shop_stock.server;

import cn.autoforged.module_shop_stock.StockMarketConfig;
import cn.autoforged.module_shop_stock.data.StockMarketSavedData;
import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import cn.autoforged.module_shop_stock.market.feed.RealFeedPolicy;
import cn.autoforged.module_shop_stock.market.model.BookMath;
import cn.autoforged.module_shop_stock.market.model.PriceParams;
import java.util.List;
import java.util.Random;

/**
 * 模拟做市商（Market Maker）与五档限价订单簿（Order Book）合成引擎（v3.0 定点小数版）。
 *
 * <p>v3.0 价格单位为 {@code priceMicro}（×10_000），挂单量单位为 {@code qtyMicro}（×10_000）。
 * 实盘标的采用自适应小数步长 + 紧密点差（默认 10 bps = 0.10%），彻底消除旧版 56/57/58 的粗糙 2% 假价差。
 */
public final class MarketMakerEngine {
    private static final Random RANDOM = new Random();

    private MarketMakerEngine() {
    }

    /** 重建单只股票的五档买卖盘口（做市商流动性 + 玩家真实限价单聚合）。 */
    public static void rebuildOrderBook(StockMarketSavedData data, StockDef def, Quote quote) {
        long mid = Math.max(1L, quote.price);
        boolean realFeed = def != null && def.isRealFeed();
        boolean v3 = MarketEngine.isV3();
        PriceParams params = v3 ? StockMarketConfig.priceParams() : null;
        long step;
        double skewBidMul;
        double skewAskMul;
        long realBid1 = 0L;
        long realAsk1 = 0L;
        if (realFeed) {
            int spreadBps = StockMarketConfig.realFeedSpreadBps();
            realBid1 = RealFeedPolicy.realFeedBid1(mid, spreadBps);
            realAsk1 = RealFeedPolicy.realFeedAsk1(mid, spreadBps);
            long tick = PriceMath.adaptiveTickMicro(mid);
            long rawStep = Math.max(tick, Math.round(mid * 0.0005D));
            step = Math.max(tick, PriceMath.alignUp(rawStep, tick));
            skewBidMul = 1.0D;
            skewAskMul = 1.0D;
        } else if (v3) {
            double sigma = quote.sigma > 0.0D ? quote.sigma : MarketEngine.sigmaBase(def);
            long tick = PriceMath.adaptiveTickMicro(mid);
            step = Math.max(tick, BookMath.step(params, mid, sigma));
            double fair = quote.fairPrice > 0.0D ? quote.fairPrice : quote.price;
            double skew = BookMath.skew(params, quote.mu, quote.price, fair);
            skewBidMul = 1.0D + skew;
            skewAskMul = 1.0D - skew;
        } else {
            long tick = PriceMath.adaptiveTickMicro(mid);
            step = Math.max(tick, Math.round(mid * Math.max(0.004D, MarketEngine.legacyVolatility(def) * 0.14D)));
            skewBidMul = quote.trend >= 0.0D ? 1.18D : 0.86D;
            skewAskMul = quote.trend < 0.0D ? 1.18D : 0.86D;
        }
        // 深度换算为 qtyMicro：对高价资产（如 BTC 85000）按价格自适应调整可视化盘口挂单股数，避免显示假天文数字
        double priceCoins = Math.max(0.0001D, PriceMath.toDouble(mid));
        double baseDepthShares = realFeed
                ? Math.max(0.5D, Math.min(50_000.0D, 50_000.0D / Math.max(1.0D, priceCoins)))
                : Math.max(25.0D, def.depth / 22.0D);
        List<Order> openOrders = data == null ? List.of() : data.openOrdersOf(def.symbol);

        for (int i = 0; i < Quote.BOOK_LEVELS; i++) {
            long bidP;
            long askP;
            if (realFeed && i == 0) {
                bidP = realBid1;
                askP = realAsk1;
            } else if (realFeed) {
                bidP = Math.max(1L, realBid1 - i * step);
                askP = Math.min(PriceMath.MAX_PRICE_MICRO, realAsk1 + i * step);
            } else {
                bidP = Math.max(1L, mid - (i + 1L) * step);
                askP = Math.min(PriceMath.MAX_PRICE_MICRO, Math.max(mid + 1L, mid + (i + 1L) * step));
            }
            if (i > 0 && bidP >= quote.bidPrices[i - 1]) {
                bidP = Math.max(1L, quote.bidPrices[i - 1] - 1L);
            }
            if (i > 0 && askP <= quote.askPrices[i - 1]) {
                askP = Math.min(PriceMath.MAX_PRICE_MICRO, quote.askPrices[i - 1] + 1L);
            }
            quote.bidPrices[i] = bidP;
            quote.askPrices[i] = askP;

            double levelWeight = 0.75D + i * 0.22D + RANDOM.nextDouble() * 0.35D;
            long mmBidVol = Math.max(100L, PriceMath.qtyFromDouble(baseDepthShares * levelWeight * skewBidMul));
            long mmAskVol = Math.max(100L, PriceMath.qtyFromDouble(baseDepthShares * levelWeight * skewAskMul));

            long playerBidVol = 0L;
            long playerAskVol = 0L;
            for (Order order : openOrders) {
                if (order.state != Order.State.OPEN) {
                    continue;
                }
                long rem = order.remaining();
                if (rem <= 0L) {
                    continue;
                }
                if (order.isBidOrder()) {
                    if (Math.abs(order.price - bidP) <= Math.max(0L, step / 2L)) {
                        playerBidVol += rem;
                    }
                } else {
                    if (Math.abs(order.price - askP) <= Math.max(0L, step / 2L)) {
                        playerAskVol += rem;
                    }
                }
            }
            quote.bidVolumes[i] = mmBidVol + playerBidVol;
            quote.askVolumes[i] = mmAskVol + playerAskVol;
        }
    }

    /** 市价买单/平空单：返回定点成交价（priceMicro）。quantity 为 qtyMicro。 */
    public static long bestExecutionPrice(Quote quote, boolean buying, long qtyMicro) {
        return bestExecutionPrice(null, quote, buying, qtyMicro);
    }

    /** 实盘感知版市价成交价（priceMicro）：实盘标的强制按含防套利点差的买一/卖一起步加权成交，杜绝零点差套利。 */
    public static long bestExecutionPrice(StockDef def, Quote quote, boolean buying, long qtyMicro) {
        if (def != null && def.isRealFeed()) {
            long[] prices = buying ? quote.askPrices : quote.bidPrices;
            long[] volumes = buying ? quote.askVolumes : quote.bidVolumes;
            int spreadBps = StockMarketConfig.realFeedSpreadBps();
            long top = prices[0] > 0L
                    ? prices[0]
                    : (buying ? RealFeedPolicy.realFeedAsk1(quote.price, spreadBps)
                            : RealFeedPolicy.realFeedBid1(quote.price, spreadBps));
            PriceParams params = StockMarketConfig.priceParams();
            return BookMath.weightedFill(params, top, prices, volumes, buying, qtyMicro);
        }
        if (MarketEngine.isV3()) {
            PriceParams params = StockMarketConfig.priceParams();
            return buying
                    ? BookMath.weightedFill(params, quote.price, quote.askPrices, quote.askVolumes, true, qtyMicro)
                    : BookMath.weightedFill(params, quote.price, quote.bidPrices, quote.bidVolumes, false, qtyMicro);
        }
        if (buying) {
            long ask1 = quote.askPrices[0] > 0L ? quote.askPrices[0] : quote.price;
            long ask1Vol = Math.max(1L, quote.askVolumes[0]);
            if (qtyMicro <= ask1Vol) {
                return quote.price;
            }
            long ask2 = quote.askPrices[1] > 0L ? quote.askPrices[1] : ask1 + PriceMath.adaptiveTickMicro(ask1);
            return Math.max(quote.price, (ask1 + ask2) / 2L);
        } else {
            long bid1 = quote.bidPrices[0] > 0L ? quote.bidPrices[0] : quote.price;
            long bid1Vol = Math.max(1L, quote.bidVolumes[0]);
            if (qtyMicro <= bid1Vol) {
                return quote.price;
            }
            long bid2 = quote.bidPrices[1] > 0L ? quote.bidPrices[1]
                    : Math.max(1L, bid1 - PriceMath.adaptiveTickMicro(bid1));
            return Math.min(quote.price, (bid1 + bid2) / 2L);
        }
    }
}
