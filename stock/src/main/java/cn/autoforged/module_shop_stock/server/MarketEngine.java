package cn.autoforged.module_shop_stock.server;

import cn.autoforged.module_shop_stock.StockMarketConfig;
import cn.autoforged.module_shop_stock.data.StockMarketSavedData;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import cn.autoforged.module_shop_stock.market.feed.ExternalQuote;
import cn.autoforged.module_shop_stock.market.feed.RealFeedPolicy;
import cn.autoforged.module_shop_stock.market.model.ImpactModel;
import cn.autoforged.module_shop_stock.market.model.PriceModelV3;
import cn.autoforged.module_shop_stock.market.model.PriceParams;
import cn.autoforged.module_shop_stock.market.model.VolatilityMigration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Random;
import net.minecraft.server.MinecraftServer;

/**
 * 行情时钟：日切、高波动价格演化、做市商订单簿刷新、多空限价单撮合、空单强平巡检与指数重算。
 */
public final class MarketEngine {
    private static final Random RANDOM = new Random();
    private static long nextUpdateAt;

    private MarketEngine() {
    }

    public static void reset() {
        nextUpdateAt = 0L;
        LiveFeedService.reset();
    }

    public static void tick(MinecraftServer server) {
        NewsEngine.tick(server);

        long now = System.currentTimeMillis();
        long interval = StockMarketConfig.UPDATE_INTERVAL_SECONDS.get() * 1000L;
        if (nextUpdateAt == 0L) {
            nextUpdateAt = now + interval;
            return;
        }
        if (now < nextUpdateAt) {
            return;
        }
        nextUpdateAt = now + interval;

        StockMarketSavedData data = StockMarketSavedData.get(server);
        rollDayIfNeeded(data);
        StockMarketConfig.syncBarLimits(data.quotes().values());
        LiveFeedService.syncTargets(data.defs().values());

        long nowSecond = now / 1000L;
        int barSeconds = StockMarketConfig.BAR_SECONDS.get();
        int barLimit = StockMarketConfig.BAR_LIMIT.get();
        boolean open = sessionOpen();

        boolean v3 = isV3();
        PriceParams params = v3 ? StockMarketConfig.priceParams() : null;
        for (StockDef def : data.defs().values()) {
            Quote quote = quoteOf(data, def);
            if (def.isRealFeed()) {
                tickRealFeed(server, data, def, quote, nowSecond, barSeconds, barLimit);
                continue;
            }
            quote.feedStatus = FeedStatus.SIMULATED;
            if (!open || !def.enabled || def.halted) {
                quote.sample(nowSecond, barSeconds, barLimit);
                MarketMakerEngine.rebuildOrderBook(data, def, quote);
                continue;
            }
            if (v3) {
                evolveAndSampleV3(params, data, def, quote, nowSecond, barSeconds, barLimit);
            } else {
                evolveAndSample(data, def, quote, nowSecond, barSeconds, barLimit);
            }
        }

        TradeService.matchAll(server, data);
        TradeService.checkShortLiquidations(server, data);
        TradeService.expireOrders(server, data);
        TradeService.retryPendingPayouts(data);
        recomputeIndex(data);

        data.revision++;
        data.markDirty();
        StockServer.broadcastMarket(server, data);
    }

    static void evolveAndSample(StockMarketSavedData data, StockDef def, Quote quote, long nowSecond,
            int barSeconds, int barLimit) {
        double mult = StockMarketConfig.VOLATILITY_MULTIPLIER.get();
        double baseSigma = Math.max(0.004D, legacyVolatility(def) * mult * 0.55D);

        if (RANDOM.nextDouble() < 0.14D) {
            quote.trend = (RANDOM.nextDouble() - 0.5D) * baseSigma * 0.95D;
        } else {
            quote.trend = quote.trend * 0.86D + RANDOM.nextGaussian() * baseSigma * 0.18D;
        }

        double deviation = (def.basePrice - quote.price) / (double) Math.max(1L, def.basePrice);
        double revertStrength = StockMarketConfig.MEAN_REVERSION_BPS.get() / 10_000.0D;
        if (Math.abs(deviation) > 0.60D) {
            revertStrength *= 2.4D;
        }
        double revert = deviation * revertStrength;

        double effVol = baseSigma * (1.0D + Math.min(2.5D, Math.max(0.0D, quote.volCluster))
                + Math.max(0.0D, quote.newsBoost));

        double tailFactor = RANDOM.nextDouble() < 0.09D ? (2.1D + RANDOM.nextDouble() * 0.7D) : 1.0D;
        double shock = RANDOM.nextGaussian() * effVol * tailFactor;
        double move = shock + quote.trend + revert;

        long prev = quote.price;
        long rawNext = Math.round(prev * (1.0D + move));
        if (rawNext == prev && Math.abs(move) > 0.003D) {
            rawNext = prev + (move > 0.0D ? 1L : -1L);
        }
        long next = clamp(def, quote, rawNext);
        quote.moveTo(next);

        long hiBase = Math.max(prev, next);
        long loBase = Math.min(prev, next);
        long wickUp = Math.max(0L, Math.round(prev * effVol * (0.20D + Math.abs(RANDOM.nextGaussian()) * 0.65D)));
        long wickDn = Math.max(0L, Math.round(prev * effVol * (0.20D + Math.abs(RANDOM.nextGaussian()) * 0.65D)));
        long wickHigh = clamp(def, quote, hiBase + wickUp);
        long wickLow = clamp(def, quote, Math.max(1L, loBase - wickDn));
        long simVolume = Math.max(5L, Math.round((25.0D + Math.abs(move) * 1800.0D) * (0.6D + RANDOM.nextDouble() * 0.8D)));

        quote.sampleWithWick(nowSecond, barSeconds, barLimit, wickHigh, wickLow, simVolume);
        MarketMakerEngine.rebuildOrderBook(data, def, quote);

        double realizedRatio = Math.abs(move) / Math.max(0.002D, baseSigma);
        quote.volCluster = Math.min(2.5D, quote.volCluster * 0.78D + Math.max(0.0D, realizedRatio - 0.75D) * 0.38D);
        quote.newsBoost *= 0.86D;
        if (quote.newsBoost < 0.01D) {
            quote.newsBoost = 0.0D;
        }
    }

    // ------------------------------------------------------------------ 价格模型 v3

    /** 当前是否走 v3 价格模型（priceModelVersion >= 3）。 */
    public static boolean isV3() {
        return StockMarketConfig.priceModelVersion() >= 3;
    }

    /** 个股的 v3 基础小时波动 = 标定波动 x 全局倍率。 */
    static double sigmaBase(StockDef def) {
        return Math.max(1e-4D, def.volatility * StockMarketConfig.priceModelVolatilityMultiplier());
    }

    /** v2 回滚口径：把 2.3 起的小时波动还原成旧的 tick 级波动。 */
    public static double legacyVolatility(StockDef def) {
        return def.volatility / VolatilityMigration.FACTOR;
    }

    static PriceModelV3.Env envOf(PriceParams params, StockDef def, Quote quote, double session) {
        PriceModelV3.Env env = new PriceModelV3.Env();
        env.sigmaBase = sigmaBase(def);
        env.basePrice = def.basePrice;
        env.depth = def.depth;
        env.dayRef = quote.prevClose > 0L ? quote.prevClose : quote.dayOpen;
        env.lower = lowerBound(def, quote);
        env.upper = upperBound(def, quote);
        env.session = session;
        return env;
    }

    static double sessionFactorNow(PriceParams params) {
        if (!params.sessionProfileEnabled) {
            return 1.0D;
        }
        LocalTime now = LocalTime.now();
        return PriceModelV3.sessionFactor(params, now.getHour() * 60 + now.getMinute(),
                StockMarketConfig.SESSION_OPEN_MINUTE.get(), StockMarketConfig.SESSION_CLOSE_MINUTE.get());
    }

    static PriceModelV3.State stateOf(Quote quote) {
        PriceModelV3.State s = new PriceModelV3.State();
        s.price = Math.abs(quote.exact - quote.price) <= 0.5000001D && quote.exact > 0.0D ? quote.exact : quote.price;
        s.fair = quote.fairPrice > 0.0D ? quote.fairPrice : s.price;
        s.sigma = quote.sigma;
        s.mu = quote.mu;
        s.newsBoost = quote.newsBoost;
        return s;
    }

    static void writeBack(Quote quote, PriceModelV3.State s) {
        quote.moveToExact(s.price);
        quote.fairPrice = s.fair;
        quote.sigma = s.sigma;
        quote.mu = s.mu;
        quote.newsBoost = s.newsBoost;
    }

    static void evolveAndSampleV3(PriceParams params, StockMarketSavedData data, StockDef def, Quote quote,
            long nowSecond, int barSeconds, int barLimit) {
        PriceModelV3.Env env = envOf(params, def, quote, sessionFactorNow(params));
        PriceModelV3.State state = stateOf(quote);
        PriceModelV3.StepOut out = new PriceModelV3.StepOut();
        long prev = quote.price;
        PriceModelV3.step(params, env, state, RANDOM, out);
        writeBack(quote, state);
        long next = quote.price;

        long hiBase = Math.max(prev, next);
        long loBase = Math.min(prev, next);
        long wickHigh = clamp(def, quote, Math.max(hiBase, Math.round(out.wickHigh)));
        long wickLow = clamp(def, quote, Math.max(1L, Math.min(loBase, Math.round(out.wickLow))));
        long simVolume = Math.max(1L, Math.round(out.simVolume));

        quote.sampleWithWick(nowSecond, barSeconds, barLimit, wickHigh, wickLow, simVolume);
        MarketMakerEngine.rebuildOrderBook(data, def, quote);
    }

    /** 实盘标的每个行情 tick 仅做 O(1) 无锁快照同步 + 历史回填消费 + 异动快讯检测，严禁主线程网络阻塞。 */
    static void tickRealFeed(MinecraftServer server, StockMarketSavedData data, StockDef def, Quote quote,
            long nowSecond, int barSeconds, int barLimit) {
        LiveFeedService.consumeBackfill(def, quote);
        LiveFeedService.requestBackfillIfNeeded(def, quote);

        LiveFeedService.SnapshotView snap = LiveFeedService.snapshotOf(def, nowSecond);
        quote.feedStatus = snap.status();
        if (snap.lastSuccessEpochSec() > 0L) {
            quote.lastFeedEpochSec = snap.lastSuccessEpochSec();
        }
        ExternalQuote eq = snap.quote();
        if (eq != null && eq.isValid()) {
            boolean firstRealQuote = quote.rawExternalPrice <= 0.0D;
            long prevMarketVol = quote.marketVolume;
            quote.rawExternalPrice = eq.price();
            quote.feedProviderName = eq.providerName();
            long nextMarketVol = eq.marketVolumeLong();
            if (nextMarketVol > 0L) {
                quote.marketVolume = nextMarketVol;
            }

            long nextPrice = eq.scaledPrice(def.priceScale);
            long scaledPrevClose = eq.scaledPrevClose(def.priceScale, nextPrice);
            long scaledDayOpen = eq.scaledDayOpen(def.priceScale, nextPrice);
            long scaledDayHigh = Math.max(nextPrice, eq.scaledDayHigh(def.priceScale, nextPrice));
            long scaledDayLow = Math.max(1L, Math.min(nextPrice, eq.scaledDayLow(def.priceScale, nextPrice)));

            if (firstRealQuote) {
                def.basePrice = Math.max(1L, scaledPrevClose);
                quote.price = nextPrice;
                quote.prevPrice = nextPrice;
                quote.exact = nextPrice;
                quote.fairPrice = nextPrice;
            } else {
                quote.moveTo(nextPrice);
                quote.fairPrice = nextPrice;
            }
            quote.prevClose = scaledPrevClose;
            quote.dayOpen = scaledDayOpen;
            quote.dayHigh = scaledDayHigh;
            quote.dayLow = scaledDayLow;

            long deltaBarVol = (prevMarketVol > 0L && nextMarketVol > prevMarketVol)
                    ? Math.min(100_000_000L, nextMarketVol - prevMarketVol)
                    : 0L;
            if (snap.status() == FeedStatus.LIVE || quote.bars.isEmpty()) {
                quote.sampleWithWick(nowSecond, barSeconds, barLimit, nextPrice, nextPrice, deltaBarVol);
            }
            if (!firstRealQuote && server != null) {
                NewsEngine.checkRealMover(server, data, def, quote);
            }
        }
        MarketMakerEngine.rebuildOrderBook(data, def, quote);
    }

    static void applyImpact(StockMarketSavedData data, StockDef def, Quote quote, long qtyMicro, boolean buySide) {
        if (qtyMicro <= 0L) {
            return;
        }
        // 实盘标的价格由真实外盘驱动，玩家成交不人为扭曲外盘基准价，仅刷新盘口
        if (def.isRealFeed()) {
            MarketMakerEngine.rebuildOrderBook(data, def, quote);
            return;
        }
        double shares = PriceMath.qtyToDouble(qtyMicro);
        if (isV3()) {
            applyImpactV3(data, def, quote, shares, buySide);
            return;
        }
        double depth = Math.max(1.0D, def.depth);
        double impact = Math.min(0.045D, shares / depth * 0.012D);
        long next = Math.round(quote.price * (buySide ? 1.0D + impact : 1.0D - impact));
        quote.moveTo(clamp(def, quote, next));
        quote.trend += (buySide ? 1.0D : -1.0D) * impact * 0.25D;
        MarketMakerEngine.rebuildOrderBook(data, def, quote);
    }

    static void applyImpactV3(StockMarketSavedData data, StockDef def, Quote quote, double shares, boolean buySide) {
        PriceParams params = StockMarketConfig.priceParams();
        PriceModelV3.Env env = envOf(params, def, quote, 1.0D);
        PriceModelV3.State state = stateOf(quote);
        double sigmaNow = state.sigma > 0.0D ? state.sigma : env.sigmaBase;
        double impact = ImpactModel.magnitude(params, shares, def.depth, sigmaNow);
        double spot = ImpactModel.apply(params, state, impact, buySide, env.sigmaBase);
        double[] band = PriceModelV3.band(params, env, state.price);
        state.price = PriceModelV3.clamp(spot, band[0], band[1]);
        writeBack(quote, state);
        MarketMakerEngine.rebuildOrderBook(data, def, quote);
    }

    static long clamp(StockDef def, Quote quote, long price) {
        long min = lowerBound(def, quote);
        long max = upperBound(def, quote);
        return Math.max(min, Math.min(max, Math.max(1L, price)));
    }

    static long lowerBound(StockDef def, Quote quote) {
        if (def != null && def.isRealFeed()) {
            // 实盘标的允许低至 $0.0001（支持 DOGE / SHIB 等低价币），绝不硬截断到 1.00
            return 1L;
        }
        return Math.max(1L, Math.max(StockMarketConfig.minPriceMicro(), def.basePrice / 4L));
    }

    static long upperBound(StockDef def, Quote quote) {
        if (def != null && def.isRealFeed()) {
            long ref = quote != null ? Math.max(quote.price, def.basePrice) : def.basePrice;
            long dynamicMax = Math.min(RealFeedPolicy.MAX_SCALED_PRICE,
                    Math.max(StockMarketConfig.maxPriceMicro(), ref > PriceMath.MAX_PRICE_MICRO / 2L
                            ? PriceMath.MAX_PRICE_MICRO : ref * 2L));
            return Math.max(lowerBound(def, quote), dynamicMax);
        }
        long max = Math.min(StockMarketConfig.maxPriceMicro(), def.basePrice * 4L);
        return Math.max(lowerBound(def, quote), max);
    }

    public static Quote quoteOf(StockMarketSavedData data, StockDef def) {
        return data.ensureQuote(def, StockMarketConfig.minPriceMicro(), StockMarketConfig.maxPriceMicro());
    }

    static void rollDayIfNeeded(StockMarketSavedData data) {
        long today = LocalDate.now().toEpochDay();
        if (data.dayKey == today) {
            return;
        }
        data.dayKey = today;
        for (Quote quote : data.quotes().values()) {
            quote.rollDay();
        }
        data.markDirty();
    }

    public static boolean sessionOpen() {
        if (StockMarketConfig.SESSION_ALWAYS_OPEN.get()) {
            return true;
        }
        int minute = LocalTime.now().getHour() * 60 + LocalTime.now().getMinute();
        int open = StockMarketConfig.SESSION_OPEN_MINUTE.get();
        int close = StockMarketConfig.SESSION_CLOSE_MINUTE.get();
        if (open <= close) {
            return minute >= open && minute < close;
        }
        return minute >= open || minute < close;
    }

    static void recomputeIndex(StockMarketSavedData data) {
        long sum = 0L;
        int count = 0;
        for (StockDef def : data.defs().values()) {
            if (!def.enabled) {
                continue;
            }
            Quote quote = data.quote(def.symbol);
            if (quote == null) {
                continue;
            }
            sum += quote.price * 10_000L / Math.max(1L, def.basePrice);
            count++;
        }
        if (count == 0) {
            data.index = 1000L;
            return;
        }
        data.index = Math.max(1L, sum / count * 1000L / 10_000L);
        data.pushIndex(data.index, 90);
    }

    static boolean canMatch() {
        return StockMarketConfig.ENABLED.get() && sessionOpen();
    }

    /** 实时读取标的当前熔断状态并同步回 quote.feedStatus（O(1) 无锁，消除行情周期内陈旧价套利窗口）。 */
    static FeedStatus liveFeedStatus(StockDef def, Quote quote) {
        if (def == null || !def.isRealFeed()) {
            if (quote != null) {
                quote.feedStatus = FeedStatus.SIMULATED;
            }
            return FeedStatus.SIMULATED;
        }
        FeedStatus status = LiveFeedService.snapshotOf(def, nowMillis() / 1000L).status();
        if (quote != null) {
            quote.feedStatus = status;
        }
        return status;
    }

    /** 按单只标的判定当前是否允许订单簿撮合（加密货币 7×24、真实股市看实时开市状态、熔断禁撮合）。 */
    static boolean canMatch(StockDef def, Quote quote) {
        if (!StockMarketConfig.ENABLED.get() || def == null || !def.enabled || def.halted || quote == null) {
            return false;
        }
        if (def.isRealFeed()) {
            return StockMarketConfig.realFeedEnabled() && liveFeedStatus(def, quote) == FeedStatus.LIVE;
        }
        return sessionOpen();
    }

    public static long nowMillis() {
        return System.currentTimeMillis();
    }

    static int openOrderCount(StockMarketSavedData data, String symbol) {
        int count = 0;
        for (Order order : data.orders()) {
            if (order.state == Order.State.OPEN && order.symbol.equals(symbol)) {
                count++;
            }
        }
        return count;
    }
}
