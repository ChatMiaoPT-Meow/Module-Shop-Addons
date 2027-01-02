package cn.autoforged.module_shop_stock.market.feed;

import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.PriceSource;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;

/**
 * 实盘数据源健康度追踪与熔断器（线程安全、纯 Java）：
 * <ul>
 *   <li>连续失败次数 >= {@code maxFailures} → {@link FeedStatus#STALE_PAUSED}</li>
 *   <li>快照年龄超过 {@code pollSeconds * 4}（至少 10 秒）→ {@link FeedStatus#STALE_PAUSED}</li>
 *   <li>真实股市休市 → {@link FeedStatus#MARKET_CLOSED}</li>
 *   <li>正常实时行情（及 7×24 加密）→ {@link FeedStatus#LIVE}</li>
 * </ul>
 */
public final class FeedCircuitBreaker {
    public static final class Health {
        private volatile ExternalQuote lastQuote;
        private volatile int consecutiveFailures;
        private volatile long lastSuccessEpochSec;
        private volatile String lastError = "";

        public synchronized void recordSuccess(ExternalQuote quote, long nowEpochSec) {
            this.lastQuote = quote;
            this.consecutiveFailures = 0;
            this.lastSuccessEpochSec = nowEpochSec;
            this.lastError = "";
        }

        public synchronized void recordFailure(String error) {
            this.consecutiveFailures++;
            this.lastError = error == null ? "unknown" : error;
        }

        @Nullable
        public ExternalQuote lastQuote() {
            return this.lastQuote;
        }

        public int consecutiveFailures() {
            return this.consecutiveFailures;
        }

        public long lastSuccessEpochSec() {
            return this.lastSuccessEpochSec;
        }

        public String lastError() {
            return this.lastError;
        }

        public FeedStatus evaluate(PriceSource source, long nowEpochSec, int pollSeconds, int maxFailures) {
            if (source == null || !source.isRealFeed()) {
                return FeedStatus.SIMULATED;
            }
            ExternalQuote q = this.lastQuote;
            if (q == null || !q.isValid()) {
                return FeedStatus.STALE_PAUSED;
            }
            int limit = Math.max(1, maxFailures);
            if (this.consecutiveFailures >= limit) {
                return FeedStatus.STALE_PAUSED;
            }
            long staleAfterSec = Math.max(10L, Math.max(2L, pollSeconds) * 4L);
            if (this.lastSuccessEpochSec <= 0L || (nowEpochSec - this.lastSuccessEpochSec) > staleAfterSec) {
                return FeedStatus.STALE_PAUSED;
            }
            if (source == PriceSource.REAL_STOCK && !q.marketOpen()) {
                return FeedStatus.MARKET_CLOSED;
            }
            return FeedStatus.LIVE;
        }
    }

    private final ConcurrentHashMap<String, Health> states = new ConcurrentHashMap<>();

    public Health healthOf(String symbol) {
        return this.states.computeIfAbsent(symbol, ignored -> new Health());
    }

    @Nullable
    public Health peek(String symbol) {
        return this.states.get(symbol);
    }

    public void recordSuccess(String symbol, ExternalQuote quote, long nowEpochSec) {
        healthOf(symbol).recordSuccess(quote, nowEpochSec);
    }

    public void recordFailure(String symbol, String error) {
        healthOf(symbol).recordFailure(error);
    }

    public FeedStatus evaluate(String symbol, PriceSource source, long nowEpochSec, int pollSeconds, int maxFailures) {
        if (source == null || !source.isRealFeed()) {
            return FeedStatus.SIMULATED;
        }
        Health health = this.states.get(symbol);
        if (health == null) {
            return FeedStatus.STALE_PAUSED;
        }
        return health.evaluate(source, nowEpochSec, pollSeconds, maxFailures);
    }

    public void reset(String symbol) {
        this.states.remove(symbol);
    }

    public void clear() {
        this.states.clear();
    }
}
