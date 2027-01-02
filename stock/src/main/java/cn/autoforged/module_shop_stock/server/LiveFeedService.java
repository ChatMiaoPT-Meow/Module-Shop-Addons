package cn.autoforged.module_shop_stock.server;

import cn.autoforged.module_shop_stock.StockMarketConfig;
import cn.autoforged.module_shop_stock.market.Bar;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import cn.autoforged.module_shop_stock.market.bars.BarPeriod;
import cn.autoforged.module_shop_stock.market.bars.BarSeries;
import cn.autoforged.module_shop_stock.market.feed.ExternalCandle;
import cn.autoforged.module_shop_stock.market.feed.ExternalQuote;
import cn.autoforged.module_shop_stock.market.feed.FeedCircuitBreaker;
import cn.autoforged.module_shop_stock.market.feed.FeedHttpClient;
import cn.autoforged.module_shop_stock.market.feed.FeedSymbolNormalizer;
import cn.autoforged.module_shop_stock.market.feed.RealFeedPolicy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 服务端实盘行情后台调度与无锁快照缓存服务。
 *
 * <p>所有 HTTP 请求均在独立 daemon 线程池中异步执行，严禁阻塞 Minecraft 主线程 tick；
 * {@link MarketEngine#tick} 仅做 O(1) 内存读取与待回填 K 线消费。
 */
public final class LiveFeedService {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_stock/livefeed");
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(1);

    public record FeedTarget(
            String symbol,
            PriceSource priceSource,
            String externalSymbol,
            double priceScale,
            String providerOverride) {
    }

    public record SnapshotView(
            FeedStatus status,
            @Nullable ExternalQuote quote,
            long lastSuccessEpochSec,
            int consecutiveFailures) {
    }

    private static final FeedHttpClient HTTP = new FeedHttpClient();
    private static final FeedCircuitBreaker BREAKER = new FeedCircuitBreaker();
    private static final ConcurrentHashMap<String, FeedTarget> TARGETS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, List<ExternalCandle>> PENDING_BACKFILL = new ConcurrentHashMap<>();
    private static final Set<String> BACKFILL_REQUESTED = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean POLL_IN_FLIGHT = new AtomicBoolean(false);

    private static volatile ScheduledExecutorService scheduler;
    private static volatile long lastPollStartMs;

    private LiveFeedService() {
    }

    private static ScheduledExecutorService ensureScheduler() {
        ScheduledExecutorService exec = scheduler;
        if (exec != null && !exec.isShutdown()) {
            return exec;
        }
        synchronized (LiveFeedService.class) {
            if (scheduler == null || scheduler.isShutdown()) {
                scheduler = Executors.newScheduledThreadPool(2, runnable -> {
                    Thread t = new Thread(runnable, "module-shop-stock-feed-" + THREAD_SEQ.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                });
                scheduler.scheduleWithFixedDelay(LiveFeedService::scheduledTick, 1L, 1L, TimeUnit.SECONDS);
            }
            return scheduler;
        }
    }

    /** 服务端停止时彻底关闭后台线程并清理缓存。 */
    public static void reset() {
        ScheduledExecutorService exec;
        synchronized (LiveFeedService.class) {
            exec = scheduler;
            scheduler = null;
        }
        if (exec != null) {
            exec.shutdownNow();
        }
        TARGETS.clear();
        BREAKER.clear();
        PENDING_BACKFILL.clear();
        BACKFILL_REQUESTED.clear();
        POLL_IN_FLIGHT.set(false);
        lastPollStartMs = 0L;
    }

    /** 在主线程调用：把最新实盘标的列表同步给后台调度器（纯内存操作，永不阻塞）。 */
    public static void syncTargets(Collection<StockDef> defs) {
        if (!StockMarketConfig.realFeedEnabled()) {
            TARGETS.clear();
            return;
        }
        Map<String, FeedTarget> next = new LinkedHashMap<>();
        for (StockDef def : defs) {
            if (!def.isRealFeed() || !def.enabled) {
                continue;
            }
            String norm = FeedSymbolNormalizer.normalize(def.priceSource, def.externalSymbol);
            if (norm.isEmpty()) {
                continue;
            }
            FeedTarget target = new FeedTarget(def.symbol, def.priceSource, norm, def.priceScale, def.providerOverride);
            next.put(def.symbol, target);
            FeedTarget prev = TARGETS.put(def.symbol, target);
            if (prev == null
                    || prev.priceSource() != target.priceSource()
                    || !prev.externalSymbol().equals(target.externalSymbol())) {
                BREAKER.reset(def.symbol);
                BACKFILL_REQUESTED.remove(def.symbol);
                PENDING_BACKFILL.remove(def.symbol);
            }
        }
        TARGETS.keySet().removeIf(sym -> {
            if (!next.containsKey(sym)) {
                BREAKER.reset(sym);
                BACKFILL_REQUESTED.remove(sym);
                PENDING_BACKFILL.remove(sym);
                return true;
            }
            return false;
        });
        if (!TARGETS.isEmpty()) {
            ensureScheduler();
        }
    }

    /** 删除或重配标的时重置其熔断与回填状态。 */
    public static void invalidateSymbol(String symbol) {
        if (symbol == null) {
            return;
        }
        TARGETS.remove(symbol);
        BREAKER.reset(symbol);
        BACKFILL_REQUESTED.remove(symbol);
        PENDING_BACKFILL.remove(symbol);
    }

    /** 触发一次立即异步拉取（由管理台新增/编辑/手动刷新调用，不阻塞主线程）。 */
    public static void triggerImmediateRefresh(@Nullable String symbol) {
        if (!StockMarketConfig.realFeedEnabled()) {
            return;
        }
        ScheduledExecutorService exec = ensureScheduler();
        exec.execute(() -> {
            if (symbol == null || symbol.isBlank()) {
                pollTargets(new ArrayList<>(TARGETS.values()));
            } else {
                FeedTarget target = TARGETS.get(symbol);
                if (target != null) {
                    pollTargets(List.of(target));
                }
            }
        });
    }

    /** 直接向熔断器写入刚拉取到的新鲜实盘报价（供 autoAdd 一键秒生效，无首跳 STALE 闪烁）。 */
    public static void seedLiveQuote(String symbol, ExternalQuote quote) {
        if (symbol == null || quote == null || !quote.isValid()) {
            return;
        }
        long nowSec = quote.fetchedEpochSec() > 0L ? quote.fetchedEpochSec() : Instant.now().getEpochSecond();
        BREAKER.recordSuccess(symbol, quote, nowSec);
    }

    /** 异步测试单个外部代码是否可达（仅后台 HTTP，回调交付给主线程回包）。 */
    public static void testFeedAsync(PriceSource source, String canonicalExternalSymbol, double priceScale,
            String providerOverride, Consumer<FeedHttpClient.FetchResult> onComplete) {
        ScheduledExecutorService exec = ensureScheduler();
        FeedHttpClient.HttpSettings settings = currentHttpSettings();
        exec.execute(() -> {
            FeedHttpClient.FetchResult result = HTTP.fetchQuote(
                    source, canonicalExternalSymbol, providerOverride, settings, Instant.now());
            onComplete.accept(result);
        });
    }

    /** 若实盘标的还没有真实 K 线，异步请求历史 K 线回填（自动去重）。 */
    public static void requestBackfillIfNeeded(StockDef def, Quote quote) {
        if (!StockMarketConfig.realFeedEnabled() || !def.isRealFeed()) {
            return;
        }
        if (hasRealBars(quote)) {
            return;
        }
        String norm = FeedSymbolNormalizer.normalize(def.priceSource, def.externalSymbol);
        if (norm.isEmpty()) {
            return;
        }
        if (!BACKFILL_REQUESTED.add(def.symbol)) {
            return;
        }
        ScheduledExecutorService exec = ensureScheduler();
        FeedHttpClient.HttpSettings settings = currentHttpSettings();
        PriceSource source = def.priceSource;
        String override = def.providerOverride;
        String symbol = def.symbol;
        exec.execute(() -> {
            try {
                List<ExternalCandle> candles = HTTP.fetchHistoryCandles(source, norm, override, settings);
                if (!candles.isEmpty()) {
                    PENDING_BACKFILL.put(symbol, candles);
                    LOG.info("[实盘回填] {} ({}) 成功拉取 {} 根历史 K 线", symbol, norm, candles.size());
                } else {
                    // 回填失败允许稍后重新尝试
                    BACKFILL_REQUESTED.remove(symbol);
                }
            } catch (Exception e) {
                BACKFILL_REQUESTED.remove(symbol);
                LOG.debug("[实盘回填] {} ({}) 异常：{}", symbol, norm, e.getMessage());
            }
        });
    }

    /** 在主线程消费已就绪的历史 K 线回填；返回是否实际写入了柱。 */
    public static boolean consumeBackfill(StockDef def, Quote quote) {
        List<ExternalCandle> candles = PENDING_BACKFILL.remove(def.symbol);
        if (candles == null || candles.isEmpty()) {
            return false;
        }
        List<Bar> converted = new ArrayList<>(candles.size());
        for (ExternalCandle c : candles) {
            if (c.isValid()) {
                converted.add(c.toBar(def.priceScale));
            }
        }
        if (converted.isEmpty()) {
            return false;
        }
        // 判断这批 K 线是日线还是分钟线
        boolean daily = isDailySpacing(converted);
        if (daily) {
            BarSeries d1 = quote.book.series(BarPeriod.D1);
            if (!hasNonSeeded(d1)) {
                d1.clear();
                for (Bar b : converted) {
                    d1.add(b);
                }
            } else {
                long oldest = d1.get(0).time;
                List<Bar> older = converted.stream().filter(b -> b.time < oldest).toList();
                if (!older.isEmpty()) {
                    d1.prepend(older);
                }
            }
            if (!hasNonSeeded(quote.bars)) {
                Bar last = converted.get(converted.size() - 1);
                quote.bars.clear();
                quote.bars.add(new Bar(last.time, last.open, last.high, last.low, last.close, last.volume));
            }
            return true;
        }

        if (!hasNonSeeded(quote.bars)) {
            quote.bars.clear();
            for (Bar b : converted) {
                quote.bars.add(b);
            }
            for (BarPeriod p : BarPeriod.all()) {
                if (p != BarPeriod.M1) {
                    quote.book.series(p).clear();
                }
            }
            quote.book.backfillFromSource();
        } else {
            long oldest = quote.bars.get(0).time;
            List<Bar> older = converted.stream().filter(b -> b.time < oldest).toList();
            if (!older.isEmpty()) {
                quote.bars.prepend(older);
            }
        }
        return true;
    }

    /** 在主线程读取当前实盘快照与熔断状态（O(1) 无锁）。 */
    public static SnapshotView snapshotOf(StockDef def, long nowEpochSec) {
        if (def == null || !def.isRealFeed()) {
            return new SnapshotView(FeedStatus.SIMULATED, null, 0L, 0);
        }
        if (!StockMarketConfig.realFeedEnabled()) {
            return new SnapshotView(FeedStatus.STALE_PAUSED, null, 0L, 0);
        }
        int pollSec = StockMarketConfig.realFeedPollSeconds();
        int maxFail = StockMarketConfig.realFeedMaxFailures();
        FeedCircuitBreaker.Health health = BREAKER.peek(def.symbol);
        if (health == null) {
            return new SnapshotView(FeedStatus.STALE_PAUSED, null, 0L, 0);
        }
        FeedStatus status = health.evaluate(def.priceSource, nowEpochSec, pollSec, maxFail);
        return new SnapshotView(status, health.lastQuote(), health.lastSuccessEpochSec(), health.consecutiveFailures());
    }

    // ------------------------------------------------------------------ 后台定时拉取实现

    private static void scheduledTick() {
        if (!StockMarketConfig.realFeedEnabled() || TARGETS.isEmpty()) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        long intervalMs = StockMarketConfig.realFeedPollSeconds() * 1000L;
        if (nowMs - lastPollStartMs < intervalMs) {
            return;
        }
        if (!POLL_IN_FLIGHT.compareAndSet(false, true)) {
            return;
        }
        try {
            lastPollStartMs = nowMs;
            pollTargets(new ArrayList<>(TARGETS.values()));
        } catch (Throwable t) {
            LOG.warn("[实盘轮询] 未捕获异常：{}", t.getMessage());
        } finally {
            POLL_IN_FLIGHT.set(false);
        }
    }

    private static void pollTargets(List<FeedTarget> list) {
        if (list.isEmpty()) {
            return;
        }
        FeedHttpClient.HttpSettings settings = currentHttpSettings();
        Instant now = Instant.now();
        long nowSec = now.getEpochSecond();

        // 1. 股票标的：优先合并成 1 次腾讯批量请求，失败或指定其他源的再走故障切换
        List<FeedTarget> tencentBatchTargets = new ArrayList<>();
        List<String> tencentBatchSymbols = new ArrayList<>();
        List<FeedTarget> otherStockTargets = new ArrayList<>();
        List<FeedTarget> cryptoTargets = new ArrayList<>();

        for (FeedTarget target : list) {
            if (target.priceSource() == PriceSource.REAL_STOCK) {
                String pref = target.providerOverride() == null
                        ? "auto" : target.providerOverride().trim().toLowerCase(Locale.ROOT);
                if ("auto".equals(pref) || "tencent".equals(pref) || pref.isEmpty()) {
                    tencentBatchTargets.add(target);
                    tencentBatchSymbols.add(target.externalSymbol());
                } else {
                    otherStockTargets.add(target);
                }
            } else if (target.priceSource() == PriceSource.REAL_CRYPTO) {
                cryptoTargets.add(target);
            }
        }

        if (!tencentBatchSymbols.isEmpty()) {
            Map<String, ExternalQuote> batch = HTTP.fetchTencentBatch(tencentBatchSymbols, settings, now);
            for (FeedTarget target : tencentBatchTargets) {
                ExternalQuote q = batch.get(target.externalSymbol());
                if (q != null && q.isValid()) {
                    BREAKER.recordSuccess(target.symbol(), q, nowSec);
                } else {
                    // 腾讯未返回该股，自动切换 Yahoo / Eastmoney
                    FeedHttpClient.FetchResult fb = HTTP.fetchStockFallbackOnly(
                            target.externalSymbol(), target.providerOverride(), settings, now);
                    recordResult(target, fb, nowSec);
                }
            }
        }

        for (FeedTarget target : otherStockTargets) {
            FeedHttpClient.FetchResult res = HTTP.fetchStockQuote(
                    target.externalSymbol(), target.providerOverride(), settings, now);
            recordResult(target, res, nowSec);
        }

        for (FeedTarget target : cryptoTargets) {
            FeedHttpClient.FetchResult res = HTTP.fetchCryptoQuote(
                    target.externalSymbol(), target.providerOverride(), settings, now);
            recordResult(target, res, nowSec);
        }
    }

    private static void recordResult(FeedTarget target, FeedHttpClient.FetchResult res, long nowSec) {
        if (res.ok()) {
            BREAKER.recordSuccess(target.symbol(), res.quote(), nowSec);
        } else {
            BREAKER.recordFailure(target.symbol(), res.error());
            int fails = BREAKER.healthOf(target.symbol()).consecutiveFailures();
            if (fails == StockMarketConfig.realFeedMaxFailures()) {
                LOG.warn("[实盘熔断] {} ({}) 连续 {} 次拉取失败，已自动暂停交易：{}",
                        target.symbol(), target.externalSymbol(), fails, res.error());
            }
        }
    }

    private static FeedHttpClient.HttpSettings currentHttpSettings() {
        return new FeedHttpClient.HttpSettings(
                StockMarketConfig.realFeedTimeoutMs(),
                StockMarketConfig.realFeedHttpProxy(),
                StockMarketConfig.realFeedRelayBaseUrl());
    }

    private static boolean hasRealBars(Quote quote) {
        return hasNonSeeded(quote.bars) && quote.bars.size() >= 10;
    }

    private static boolean hasNonSeeded(BarSeries series) {
        for (int i = 0; i < series.size(); i++) {
            if (!series.get(i).seeded) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDailySpacing(List<Bar> bars) {
        if (bars.size() < 2) {
            return false;
        }
        long dt = bars.get(bars.size() - 1).time - bars.get(bars.size() - 2).time;
        return dt >= 43_200L;
    }

    public static String formatRawPrice(double rawPrice) {
        if (!Double.isFinite(rawPrice) || rawPrice <= 0.0D) {
            return "0";
        }
        if (rawPrice >= 100.0D) {
            return String.format(Locale.ROOT, "%.2f", rawPrice);
        }
        if (rawPrice >= 1.0D) {
            return String.format(Locale.ROOT, "%.4f", rawPrice);
        }
        return String.format(Locale.ROOT, "%.6f", rawPrice);
    }

    /** 计算外部价格缩放值（供 AdminService 等复用）。 */
    public static long scaledPreview(double rawPrice, double priceScale) {
        return RealFeedPolicy.scaleExternalPrice(rawPrice, priceScale);
    }
}
