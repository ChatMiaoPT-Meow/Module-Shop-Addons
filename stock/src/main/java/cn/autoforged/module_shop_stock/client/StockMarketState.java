package cn.autoforged.module_shop_stock.client;

import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.bars.BarPeriod;
import cn.autoforged.module_shop_stock.network.StockMarketNetwork;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

/** 客户端缓存：24+ 股票定义、五档买卖盘口、多空双向持仓、委托、自动快讯与 K 线滚轮缩放状态。 */
public final class StockMarketState {
    public static final int DEFAULT_ZOOM_BARS = 60;
    /** 60m 时线的默认可见根数（约 2 天）。 */
    public static final int DEFAULT_HOURLY_ZOOM_BARS = 48;
    /** 日周期的默认可见根数。 */
    public static final int DEFAULT_CALENDAR_ZOOM_BARS = 60;
    /** 周周期的默认可见根数。 */
    public static final int DEFAULT_WEEKLY_ZOOM_BARS = 36;
    public static final int MIN_ZOOM_BARS = 8;
    public static final int MAX_ZOOM_BARS = 180;
    public static final int BOOK_LEVELS = 5;

    public static final class Def {
        public String symbol = "";
        public String name = "";
        public String nameKey = "";
        public String sector = "";
        public long base;
        public double volatility;
        public long depth;
        public boolean enabled = true;
        public boolean halted;
        public PriceSource priceSource = PriceSource.SIMULATED;
        public String externalSymbol = "";
        public double priceScale = 1.0D;
        public String providerOverride = "auto";

        public boolean isRealFeed() {
            return this.priceSource != null && this.priceSource.isRealFeed();
        }

        public String label() {
            if (!this.nameKey.isEmpty()) {
                String localized = Component.translatable(this.nameKey).getString();
                if (!localized.equals(this.nameKey)) {
                    return localized;
                }
            }
            if (!this.name.isEmpty()) {
                return this.name;
            }
            return this.symbol;
        }
    }

    public static final class Quote {
        public String symbol = "";
        public long price;
        public long previous;
        public long prevClose;
        public long dayOpen;
        public long dayHigh;
        public long dayLow;
        public long volume;
        public long marketVolume;
        public long[] bidPrices = new long[BOOK_LEVELS];
        public long[] bidVolumes = new long[BOOK_LEVELS];
        public long[] askPrices = new long[BOOK_LEVELS];
        public long[] askVolumes = new long[BOOK_LEVELS];
        public FeedStatus feedStatus = FeedStatus.SIMULATED;
        public long lastFeedEpochSec;
        public double rawExternalPrice;
        public String feedProviderName = "";

        public long displayVolume(Def def) {
            if (def != null && def.isRealFeed()) {
                return Math.max(0L, this.marketVolume);
            }
            return this.marketVolume > 0L ? this.marketVolume : Math.max(0L, this.volume);
        }

        public long changeBps() {
            long base = this.prevClose > 0L ? this.prevClose : this.previous;
            return base <= 0L ? 0L : Math.round((this.price - base) * 10_000.0D / base);
        }
    }

    public static final class Position {
        public long quantity;
        public long locked;
        public long cost;
        public long shortQuantity;
        public long shortLocked;
        public long shortProceeds;
        public long shortMargin;
        public long avgCostMicro;
        public long avgShortPriceMicro;
        public long lastLongOpenAt;
        public long lastShortOpenAt;

        public long longCooldownRemainingSec(int minHoldSeconds) {
            return remainingHoldSec(this.lastLongOpenAt, minHoldSeconds);
        }

        public long shortCooldownRemainingSec(int minHoldSeconds) {
            return remainingHoldSec(this.lastShortOpenAt, minHoldSeconds);
        }

        private static long remainingHoldSec(long openAtMs, int minHoldSeconds) {
            if (openAtMs <= 0L || minHoldSeconds <= 0) {
                return 0L;
            }
            long elapsedMs = System.currentTimeMillis() - openAtMs;
            long requiredMs = minHoldSeconds * 1000L;
            if (elapsedMs >= requiredMs) {
                return 0L;
            }
            return Math.max(1L, (requiredMs - elapsedMs + 999L) / 1000L);
        }

        public long available() {
            return Math.max(0L, this.quantity - this.locked);
        }

        /** 返回多头持仓均价（priceMicro，×10,000）。 */
        public long averageCost() {
            if (this.avgCostMicro > 0L) {
                return this.avgCostMicro;
            }
            return PriceMath.averagePriceMicro(this.cost, this.quantity);
        }

        public long availableShort() {
            return Math.max(0L, this.shortQuantity - this.shortLocked);
        }

        /** 返回空头开仓均价（priceMicro，×10,000）。 */
        public long averageShortPrice() {
            if (this.avgShortPriceMicro > 0L) {
                return this.avgShortPriceMicro;
            }
            return PriceMath.averagePriceMicro(this.shortProceeds, this.shortQuantity);
        }

        public boolean isEmpty() {
            return this.quantity <= 0L && this.shortQuantity <= 0L;
        }
    }

    public static final class OrderView {
        public long id;
        public String symbol = "";
        public boolean buy;
        public String action = "BUY";
        public boolean market;
        public long price;
        public long quantity;
        public long filled;
        public String state = "OPEN";
        public long expireAt;
        public long createdAt;
    }

    public static final class BoardRow {
        public String name = "";
        public long value;
        public long cost;
        public long pct;
        public boolean me;
    }

    public static final class AdminStock {
        public String symbol = "";
        public String name = "";
        public String sector = "";
        public long base;
        public double volatility;
        public long depth;
        public boolean enabled;
        public boolean halted;
        public int holders;
        public int orders;
        public long price;
        public long marketVolume;
        public PriceSource priceSource = PriceSource.SIMULATED;
        public String externalSymbol = "";
        public double priceScale = 1.0D;
        public String providerOverride = "auto";
        public FeedStatus feedStatus = FeedStatus.SIMULATED;
        public long lastFeedEpochSec;
        public double rawExternalPrice;
        public String feedProviderName = "";
    }

    /** 服务端 type="feedTest" 返回的结构化识别结果（用于管理台 1 字段识别/自动填充预览）。 */
    public static final class FeedTestResult {
        public long nonce;
        public boolean ok;
        public String externalSymbol = "";
        public String suggestedSymbol = "";
        public PriceSource priceSource = PriceSource.REAL_STOCK;
        public String sector = "";
        public String name = "";
        public long priceMicro;
        public double rawPrice;
        public long marketVolume;
        public String provider = "";
        public FeedStatus feedStatus = FeedStatus.LIVE;
        public String error = "";
        public long receivedAt;
    }

    public record TradeGuard(boolean allowed, String reasonKey, Object... reasonArgs) {
        public static final TradeGuard OK = new TradeGuard(true, "");

        public String reasonText() {
            return this.reasonKey == null || this.reasonKey.isEmpty()
                    ? ""
                    : Component.translatable(this.reasonKey, this.reasonArgs).getString();
        }
    }

    public static final class AuditRow {
        public long time;
        public String actor = "";
        public String action = "";
        public String detail = "";
    }

    public static final class Chart {
        public String symbol = "";
        public BarPeriod period = BarPeriod.M1;
        public int barSeconds = 60;
        /** 服务端本地时区；旧服务端不发偏移，则按客户端系统时区显示。 */
        public ZoneId zone = ZoneId.systemDefault();
        /** 服务端为该周期保留的根数上限，增量追加时据此裁剪头部。 */
        public int limit = Integer.MAX_VALUE;
        public long[] time = new long[0];
        public long[] open = new long[0];
        public long[] high = new long[0];
        public long[] low = new long[0];
        public long[] close = new long[0];
        public long[] volume = new long[0];
        /** 风格化种子柱标记（非真实行情），与 time 等长。 */
        public boolean[] seeded = new boolean[0];

        public boolean isEmpty() {
            return this.time.length == 0;
        }

        public boolean anySeeded(int from, int to) {
            for (int i = Math.max(0, from); i < Math.min(to, this.seeded.length); i++) {
                if (this.seeded[i]) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 合并行情广播附带的最近若干根柱：时间相同的覆盖，更晚的追加（超出 limit 丢最老的）。
         * 返回追加的根数。
         */
        public int mergeDelta(long[] t, long[] o, long[] h, long[] l, long[] c, long[] v, byte[] sd) {
            int n = Math.min(t.length, Math.min(o.length, Math.min(h.length, Math.min(l.length,
                    Math.min(c.length, v.length)))));
            int appended = 0;
            for (int k = 0; k < n; k++) {
                int len = this.time.length;
                boolean flag = sd != null && k < sd.length && sd[k] != 0;
                int at = -1;
                for (int i = len - 1; i >= Math.max(0, len - 4); i--) {
                    if (this.time[i] == t[k]) {
                        at = i;
                        break;
                    }
                }
                if (at >= 0) {
                    this.open[at] = o[k];
                    this.high[at] = h[k];
                    this.low[at] = l[k];
                    this.close[at] = c[k];
                    this.volume[at] = v[k];
                    this.seeded[at] = flag;
                } else if (len == 0 || t[k] > this.time[len - 1]) {
                    int drop = len >= this.limit ? len - this.limit + 1 : 0;
                    this.time = append(this.time, drop, t[k]);
                    this.open = append(this.open, drop, o[k]);
                    this.high = append(this.high, drop, h[k]);
                    this.low = append(this.low, drop, l[k]);
                    this.close = append(this.close, drop, c[k]);
                    this.volume = append(this.volume, drop, v[k]);
                    boolean[] grown = new boolean[len - drop + 1];
                    System.arraycopy(this.seeded, drop, grown, 0, len - drop);
                    grown[len - drop] = flag;
                    this.seeded = grown;
                    appended++;
                }
            }
            return appended;
        }

        private static long[] append(long[] src, int drop, long value) {
            long[] out = new long[src.length - drop + 1];
            System.arraycopy(src, drop, out, 0, src.length - drop);
            out[out.length - 1] = value;
            return out;
        }
    }

    private static final List<Def> DEFS = new ArrayList<>();
    private static final Map<String, Quote> QUOTES = new LinkedHashMap<>();
    private static final Map<String, Position> POSITIONS = new LinkedHashMap<>();
    private static final List<OrderView> ORDERS = new ArrayList<>();
    private static final Set<String> WATCH = new LinkedHashSet<>();
    private static final List<BoardRow> BOARD = new ArrayList<>();
    private static final List<AdminStock> ADMIN_STOCKS = new ArrayList<>();
    private static final List<AuditRow> AUDIT = new ArrayList<>();

    public static Chart chart = new Chart();
    /** 当前选中的 K 线周期（客户端偏好，切换时立即重新拉图）。 */
    public static BarPeriod period = BarPeriod.M1;
    /** 服务端的 chart 回包不带 period（2.3 之前的服务端）：只有 1m，周期切换不可用。 */
    public static boolean legacyServer;

    public static String selected = "";
    public static String query = "";
    /** 下单输入模式：true = 按金额（星币，默认），false = 按股数（支持 0.0001 碎股）。 */
    public static boolean byAmountMode = true;
    public static String amountText = "100";
    public static String quantity = "1";
    public static String limitPrice = "";
    public static boolean limitMode;
    public static long balance = -1L;
    public static long index = 1000L;
    public static long indexPrev = 1000L;
    public static long fund;
    public static long revision;
    public static long lastSnapshotAt;
    public static long priceScaleFactor = PriceMath.PRICE_SCALE;
    public static long qtyScaleFactor = PriceMath.QTY_SCALE;
    public static int maxTradeQuantity = 1000;
    public static long maxTradeQtyMicro = 1000L * PriceMath.QTY_SCALE;
    public static int maxOpenOrders = 12;
    public static long maxPosition = 100_000L;
    public static long maxPositionMicro = 100_000L * PriceMath.QTY_SCALE;
    public static int feeBps = 30;
    public static int barSeconds = 60;
    public static long minFee = 1L;
    public static boolean enabled = true;
    public static boolean session = true;
    public static boolean realFeedEnabled = true;
    public static int realFeedMinHoldSeconds = 30;
    public static int realFeedSpreadBps = 10;
    public static int legacySimulatedCount;
    public static int prunableSimulatedCount;
    public static FeedTestResult lastFeedTest;
    public static long feedTestVersion;
    public static boolean admin;
    public static boolean hasSnapshot;
    public static String currency = "";

    public static String newsSymbol = "";
    public static int newsImpact;
    public static String newsText = "";
    public static long newsAt;
    /** 最近新闻（最新在前）。 */
    public static final List<News> NEWS_FEED = new ArrayList<>();

    public record News(String symbol, int impact, String text, long at) {
        public String banner() {
            Def d = def(symbol);
            String label = d != null ? d.label() : symbol;
            return "●【" + label + "】" + (impact >= 0 ? "+" : "") + impact + "% " + text;
        }
    }

    /** 滚动播报用：最近 2 小时内的新闻，最多 10 条。 */
    public static List<News> tickerNews() {
        List<News> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (News n : NEWS_FEED) {
            if (out.size() >= 10) {
                break;
            }
            if (n.at() <= 0L || now - n.at() < 7_200_000L) {
                out.add(n);
            }
        }
        return out;
    }

    public static float zoomBars = DEFAULT_ZOOM_BARS;
    public static int targetZoomBars = DEFAULT_ZOOM_BARS;
    public static int panBars;

    private static boolean pending;
    private static long pendingAt;
    private static long pendingTimeoutMs = 5000L;
    private static String pendingAction = "";
    private static long pendingNonce;
    private static long messageAt;
    private static String messageKey = "";
    private static Object[] messageArgs = new Object[0];
    private static boolean messageError;

    private StockMarketState() {
    }

    public static void reset() {
        DEFS.clear();
        QUOTES.clear();
        POSITIONS.clear();
        ORDERS.clear();
        WATCH.clear();
        BOARD.clear();
        ADMIN_STOCKS.clear();
        AUDIT.clear();
        chart = new Chart();
        period = BarPeriod.M1;
        legacyServer = false;
        selected = "";
        byAmountMode = true;
        amountText = "100";
        quantity = "1";
        limitPrice = "";
        limitMode = false;
        balance = -1L;
        index = 1000L;
        indexPrev = 1000L;
        fund = 0L;
        priceScaleFactor = PriceMath.PRICE_SCALE;
        qtyScaleFactor = PriceMath.QTY_SCALE;
        maxTradeQuantity = 1000;
        maxTradeQtyMicro = 1000L * PriceMath.QTY_SCALE;
        maxOpenOrders = 12;
        maxPosition = 100_000L;
        maxPositionMicro = 100_000L * PriceMath.QTY_SCALE;
        barSeconds = 60;
        revision = 0L;
        lastSnapshotAt = 0L;
        hasSnapshot = false;
        realFeedEnabled = true;
        realFeedMinHoldSeconds = 30;
        realFeedSpreadBps = 10;
        legacySimulatedCount = 0;
        prunableSimulatedCount = 0;
        lastFeedTest = null;
        feedTestVersion = 0L;
        pending = false;
        pendingTimeoutMs = 5000L;
        pendingAction = "";
        messageKey = "";
        messageAt = 0L;
        currency = "";
        admin = false;
        newsSymbol = "";
        newsImpact = 0;
        newsText = "";
        newsAt = 0L;
        NEWS_FEED.clear();
        resetZoom();
    }

    /** 各周期的自然默认可见根数。 */
    public static int defaultZoomFor(BarPeriod p) {
        if (p == null) {
            return DEFAULT_ZOOM_BARS;
        }
        return switch (p) {
            case H1 -> DEFAULT_HOURLY_ZOOM_BARS;
            case W1 -> DEFAULT_WEEKLY_ZOOM_BARS;
            case D1 -> DEFAULT_CALENDAR_ZOOM_BARS;
            default -> DEFAULT_ZOOM_BARS;
        };
    }

    /** 当前图表允许的最小可见根数（兼容极短历史存档，避免柱数少于 8 根时完全无法缩放）。 */
    public static int effectiveMinZoomBars() {
        int n = chart.time.length;
        if (n <= 0) {
            return MIN_ZOOM_BARS;
        }
        return Math.min(MIN_ZOOM_BARS, Math.max(2, n / 2));
    }

    /** 当前图表允许的最大可见根数：严格受限于实际已加载柱数，彻底消除超出柱数后的滚轮空转死区。 */
    public static int effectiveMaxZoomBars() {
        int n = chart.time.length;
        if (n <= 0) {
            return MAX_ZOOM_BARS;
        }
        return Math.max(effectiveMinZoomBars(), Math.min(MAX_ZOOM_BARS, n));
    }

    /** 当前帧实际生效的可见柱数。 */
    public static int effectiveVisibleBars() {
        int min = effectiveMinZoomBars();
        int max = effectiveMaxZoomBars();
        return Math.max(min, Math.min(max, Math.round(zoomBars)));
    }

    public static void zoomChart(double wheelAmount) {
        zoomChart(wheelAmount, 1.0D);
    }

    /**
     * 按鼠标滚轮无死区缩放 K 线；{@code anchorRatio} 为鼠标在绘图区的水平位置比例 [0, 1]，
     * 回看历史（panBars > 0）时保持光标所指 K 线位置稳定，在最新右沿（panBars == 0）时固定贴住最新柱。
     */
    public static void zoomChart(double wheelAmount, double anchorRatio) {
        if (wheelAmount == 0.0D || Double.isNaN(wheelAmount)) {
            return;
        }
        int min = effectiveMinZoomBars();
        int max = effectiveMaxZoomBars();
        int base = chart.isEmpty() ? targetZoomBars : Math.max(min, Math.min(max, targetZoomBars));
        if (max <= min) {
            targetZoomBars = max;
            zoomBars = max;
            return;
        }
        double steps = Math.max(-4.0D, Math.min(4.0D, wheelAmount));
        double factor = Math.pow(0.82D, steps);
        int next = (int) Math.round(base * factor);
        if (next == base) {
            next += wheelAmount > 0.0D ? -1 : 1;
        }
        next = Math.max(min, Math.min(max, next));

        int total = chart.time.length;
        if (!chart.isEmpty() && panBars > 0 && next != base) {
            double ratio = Math.max(0.0D, Math.min(1.0D, anchorRatio));
            int oldEnd = Math.max(1, total - panBars);
            int oldFirst = Math.max(0, oldEnd - base);
            int oldBars = Math.max(1, oldEnd - oldFirst);
            double focusIndex = oldFirst + ratio * oldBars;
            int newEnd = (int) Math.round(focusIndex + (1.0D - ratio) * next);
            int maxPan = Math.max(0, total - next);
            panBars = Math.max(0, Math.min(maxPan, total - newEnd));
        }
        targetZoomBars = next;
    }

    /** 切换 K 线周期：回到最新、缩放重置为该周期默认值；图表回包后自动按真实柱数收紧上界。 */
    public static void setPeriod(BarPeriod next) {
        if (next == null || next == period || legacyServer) {
            return;
        }
        period = next;
        int zoom = defaultZoomFor(next);
        targetZoomBars = zoom;
        zoomBars = zoom;
        panBars = 0;
    }

    /** 当前图表是否就是所选股票 + 所选周期（旧服务端不回 period，视为 1m）。 */
    public static boolean chartReady(String symbol) {
        return chart.symbol.equals(symbol) && chart.period == period;
    }

    public static void resetZoom() {
        int defZoom = defaultZoomFor(period);
        int clamped = chart.isEmpty() ? defZoom
                : Math.max(effectiveMinZoomBars(), Math.min(effectiveMaxZoomBars(), defZoom));
        targetZoomBars = clamped;
        zoomBars = clamped;
        panBars = 0;
    }

    public static float zoomRatio() {
        int defZoom = defaultZoomFor(period);
        int base = chart.isEmpty() ? defZoom : Math.max(1, Math.min(defZoom, chart.time.length));
        return base / (float) Math.max(1, effectiveVisibleBars());
    }

    public static boolean hasActiveNews() {
        return !newsText.isEmpty() && (newsAt <= 0L || System.currentTimeMillis() - newsAt < 300_000L);
    }

    public static String formattedNewsBanner() {
        if (newsText.isEmpty()) {
            return "";
        }
        Def d = def(newsSymbol);
        String label = d != null ? d.label() : newsSymbol;
        String sign = (newsImpact >= 0 ? "+" : "") + newsImpact + "%";
        return "●【" + label + "】" + sign + " " + newsText;
    }

    public static List<Def> defs() {
        return DEFS;
    }

    public static Def def(String symbol) {
        for (Def def : DEFS) {
            if (def.symbol.equals(symbol)) {
                return def;
            }
        }
        return null;
    }

    public static List<Quote> quotes() {
        return new ArrayList<>(QUOTES.values());
    }

    public static Quote quote(String symbol) {
        return QUOTES.get(symbol);
    }

    public static Quote selectedQuote() {
        return QUOTES.get(selected);
    }

    public static Def selectedDef() {
        return def(selected);
    }

    public static Position position(String symbol) {
        return POSITIONS.getOrDefault(symbol, new Position());
    }

    public static Map<String, Position> positions() {
        return POSITIONS;
    }

    public static List<OrderView> orders() {
        return ORDERS;
    }

    public static List<OrderView> openOrders() {
        List<OrderView> out = new ArrayList<>();
        for (OrderView order : ORDERS) {
            if ("OPEN".equals(order.state)) {
                out.add(order);
            }
        }
        return out;
    }

    public static Set<String> watch() {
        return WATCH;
    }

    public static List<BoardRow> board() {
        return BOARD;
    }

    public static List<AdminStock> adminStocks() {
        return ADMIN_STOCKS;
    }

    public static List<AuditRow> audit() {
        return AUDIT;
    }

    public static List<String> visibleSymbols() {
        List<String> watched = new ArrayList<>();
        List<String> rest = new ArrayList<>();
        String needle = query.trim().toLowerCase(Locale.ROOT);
        for (Def def : DEFS) {
            if (!needle.isEmpty()) {
                String haystack = (def.symbol + " " + def.label() + " " + def.sector + " " + def.externalSymbol)
                        .toLowerCase(Locale.ROOT);
                if (!haystack.contains(needle)) {
                    continue;
                }
            }
            if (WATCH.contains(def.symbol)) {
                watched.add(def.symbol);
            } else {
                rest.add(def.symbol);
            }
        }
        watched.addAll(rest);
        return watched;
    }

    /** 持仓总净值（多头市值 + 空头保证金净值）。 */
    public static long marketValue() {
        long total = 0L;
        for (Map.Entry<String, Position> entry : POSITIONS.entrySet()) {
            total = saturatedAdd(total, positionValue(entry.getKey()));
        }
        return total;
    }

    public static long totalAssets() {
        return saturatedAdd(Math.max(0L, balance), marketValue());
    }

    public static long profit() {
        long total = 0L;
        for (Map.Entry<String, Position> entry : POSITIONS.entrySet()) {
            total = saturatedAdd(total, positionProfit(entry.getKey()));
        }
        return total;
    }

    public static long positionValue(String symbol) {
        Quote quote = QUOTES.get(symbol);
        Position pos = position(symbol);
        if (quote == null) {
            return 0L;
        }
        long longVal = pos.quantity > 0L ? PriceMath.sellCoinsFloor(quote.price, pos.quantity) : 0L;
        long shortVal = 0L;
        if (pos.shortQuantity > 0L) {
            long coverCost = Math.max(0L, PriceMath.buyCoinsCeil(quote.price, pos.shortQuantity));
            shortVal = Math.max(0L, pos.shortMargin + (pos.shortProceeds - coverCost));
        }
        return saturatedAdd(longVal, shortVal);
    }

    public static long positionProfit(String symbol) {
        Quote quote = QUOTES.get(symbol);
        Position pos = position(symbol);
        if (quote == null) {
            return 0L;
        }
        long pnl = 0L;
        if (pos.quantity > 0L) {
            pnl += PriceMath.sellCoinsFloor(quote.price, pos.quantity) - pos.cost;
        }
        if (pos.shortQuantity > 0L) {
            long coverCost = Math.max(0L, PriceMath.buyCoinsCeil(quote.price, pos.shortQuantity));
            pnl += pos.shortProceeds - coverCost;
        }
        return pnl;
    }

    public static void requestSnapshot() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "snapshot");
        StockMarketNetwork.sendToServer(tag);
    }

    public static void heartbeat() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "heartbeat");
        StockMarketNetwork.sendToServer(tag);
    }

    public static void requestChart(String symbol) {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "chart");
        tag.putString("symbol", symbol);
        tag.putString("period", period.id());
        StockMarketNetwork.sendToServer(tag);
    }

    public static void requestBoard() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "board");
        StockMarketNetwork.sendToServer(tag);
    }

    public static void requestAdmin() {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "admin");
        StockMarketNetwork.sendToServer(tag);
    }

    public static void select(String symbol) {
        if (def(symbol) != null) {
            selected = symbol;
            limitPrice = "";
            panBars = 0;
        }
    }

    public static void toggleWatch(String symbol) {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "watch");
        tag.putString("symbol", symbol);
        StockMarketNetwork.sendToServer(tag);
    }

    public static boolean submit(boolean buy) {
        return submitSide(buy ? "buy" : "sell");
    }

    /** 提交四向委托：side 取值为 "buy"（买多）、"sell"（平多）、"short"（卖空）、"cover"（平空）。支持按金额与按碎股数。 */
    public static boolean submitSide(String side) {
        if (isPending()) {
            return false;
        }
        Def def = selectedDef();
        Quote quote = selectedQuote();
        if (def == null || quote == null) {
            setMessage("msg.stock.failed", true);
            return false;
        }
        TradeGuard guard = sideGuard(def, quote, position(def.symbol), side, limitMode);
        if (!guard.allowed()) {
            setMessage(guard.reasonKey(), true, guard.reasonArgs());
            return false;
        }
        long priceMicro = limitMode ? parsePriceMicro(limitPrice, -1L) : quote.price;
        if (priceMicro <= 0L) {
            setMessage("msg.stock.limit_invalid", true, PriceMath.formatPrice(1L), PriceMath.formatPrice(quote.price));
            return false;
        }
        CompoundTag tag = new CompoundTag();
        if (byAmountMode) {
            long coins = parseLong(amountText, -1L);
            if (coins <= 0L) {
                setMessage("msg.stock.invalid_amount", true);
                return false;
            }
            tag.putLong("amountCoins", coins);
        } else {
            long qtyMicro = parseQtyMicro(quantity, -1L);
            if (qtyMicro <= 0L || qtyMicro > maxTradeQtyMicro) {
                setMessage("msg.stock.invalid_quantity", true, PriceMath.formatQty(maxTradeQtyMicro));
                return false;
            }
            tag.putLong("qtyMicro", qtyMicro);
        }
        pending = true;
        pendingAt = System.currentTimeMillis();
        pendingTimeoutMs = 5000L;
        pendingAction = "trade";
        messageKey = "";
        pendingNonce = ThreadLocalRandom.current().nextLong();
        if (pendingNonce == 0L) {
            pendingNonce = 1L;
        }
        tag.putString("type", "trade");
        tag.putString("side", side);
        tag.putString("kind", limitMode ? "limit" : "market");
        tag.putString("symbol", def.symbol);
        tag.putLong("price", priceMicro);
        tag.putLong("expectedPrice", quote.price);
        tag.putLong("nonce", pendingNonce);
        StockMarketNetwork.sendToServer(tag);
        return true;
    }

    public static void cancel(long orderId) {
        if (isPending()) {
            return;
        }
        pending = true;
        pendingAt = System.currentTimeMillis();
        pendingTimeoutMs = 5000L;
        pendingAction = "cancel";
        pendingNonce = ThreadLocalRandom.current().nextLong();
        if (pendingNonce == 0L) {
            pendingNonce = 1L;
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "cancel");
        tag.putLong("orderId", orderId);
        tag.putLong("nonce", pendingNonce);
        StockMarketNetwork.sendToServer(tag);
    }

    public static void adminAction(String action, CompoundTag payload) {
        if (!admin || isPending()) {
            return;
        }
        pending = true;
        pendingAt = System.currentTimeMillis();
        pendingTimeoutMs = ("testFeed".equals(action) || "autoAdd".equals(action)) ? 15_000L : 5000L;
        pendingAction = action == null ? "" : action;
        pendingNonce = ThreadLocalRandom.current().nextLong();
        if (pendingNonce == 0L) {
            pendingNonce = 1L;
        }
        payload.putString("type", "adminAction");
        payload.putString("action", action);
        payload.putLong("nonce", pendingNonce);
        StockMarketNetwork.sendToServer(payload);
    }

    public static boolean isPending() {
        if (pending && System.currentTimeMillis() - pendingAt > pendingTimeoutMs) {
            pending = false;
            pendingAction = "";
        }
        return pending;
    }

    public static boolean isActionPending(String action) {
        return isPending() && pendingAction.equals(action);
    }

    public static boolean hasAnyRealFeed() {
        for (Def def : DEFS) {
            if (def.isRealFeed()) {
                return true;
            }
        }
        return false;
    }

    public static int realFeedCount() {
        int n = 0;
        for (Def def : DEFS) {
            if (def.isRealFeed() && def.enabled) {
                n++;
            }
        }
        return n;
    }

    public static int realFeedLiveCount() {
        if (!realFeedEnabled) {
            return 0;
        }
        int n = 0;
        for (Def def : DEFS) {
            if (def.isRealFeed() && def.enabled && !def.halted) {
                Quote q = QUOTES.get(def.symbol);
                if (q != null && q.feedStatus == FeedStatus.LIVE) {
                    n++;
                }
            }
        }
        return n;
    }

    /** 市场与数据源级别的交易资格校验（与服务端 TradeService 保持一致）。 */
    public static TradeGuard marketGuard(Def def, Quote quote, boolean limitOrder) {
        if (def == null || quote == null) {
            return new TradeGuard(false, "msg.stock.failed");
        }
        if (!enabled) {
            return new TradeGuard(false, "msg.stock.closed");
        }
        if (def.halted) {
            return new TradeGuard(false, "msg.stock.halted");
        }
        if (def.isRealFeed()) {
            if (!realFeedEnabled) {
                return new TradeGuard(false, "msg.stock.feed_disabled");
            }
            FeedStatus status = quote.feedStatus != null ? quote.feedStatus : FeedStatus.STALE_PAUSED;
            if (status == FeedStatus.STALE_PAUSED) {
                return new TradeGuard(false, "msg.stock.feed_stale_paused", def.symbol);
            }
            if (status == FeedStatus.MARKET_CLOSED && !limitOrder) {
                return new TradeGuard(false, "msg.stock.feed_market_closed", def.symbol);
            }
            return TradeGuard.OK;
        }
        if (!session) {
            return new TradeGuard(false, "msg.stock.session_closed");
        }
        return TradeGuard.OK;
    }

    /** 单方向按钮可用性与禁用原因校验（含下架、持仓数量与实盘防套利冷静期）。 */
    public static TradeGuard sideGuard(Def def, Quote quote, Position pos, String side, boolean limitOrder) {
        TradeGuard base = marketGuard(def, quote, limitOrder);
        if (!base.allowed()) {
            return base;
        }
        if (isPending()) {
            return new TradeGuard(false, "gui.stock.pending");
        }
        return switch (side) {
            case "buy", "short" -> def.enabled ? TradeGuard.OK : new TradeGuard(false, "msg.stock.delisted");
            case "sell" -> {
                if (pos == null || pos.available() <= 0L) {
                    yield new TradeGuard(false, "gui.stock.v2.tip.no_long");
                }
                if (def.isRealFeed()) {
                    long rem = pos.longCooldownRemainingSec(realFeedMinHoldSeconds);
                    if (rem > 0L) {
                        yield new TradeGuard(false, "msg.stock.hold_cooldown", def.symbol, rem);
                    }
                }
                yield TradeGuard.OK;
            }
            case "cover" -> {
                if (pos == null || pos.availableShort() <= 0L) {
                    yield new TradeGuard(false, "gui.stock.v2.tip.no_short");
                }
                if (def.isRealFeed()) {
                    long rem = pos.shortCooldownRemainingSec(realFeedMinHoldSeconds);
                    if (rem > 0L) {
                        yield new TradeGuard(false, "msg.stock.hold_cooldown", def.symbol, rem);
                    }
                }
                yield TradeGuard.OK;
            }
            default -> TradeGuard.OK;
        };
    }

    public static String formatExternalPrice(double raw) {
        if (!Double.isFinite(raw) || raw <= 0.0D) {
            return "—";
        }
        if (raw >= 100.0D) {
            return String.format(Locale.ROOT, "%,.2f", raw);
        }
        if (raw >= 1.0D) {
            return String.format(Locale.ROOT, "%,.3f", raw);
        }
        if (raw >= 0.01D) {
            return String.format(Locale.ROOT, "%.4f", raw);
        }
        return String.format(Locale.ROOT, "%.6f", raw);
    }

    public static String formatScale(double scale) {
        if (!Double.isFinite(scale) || scale <= 0.0D) {
            return "1";
        }
        String plain = BigDecimal.valueOf(scale).stripTrailingZeros().toPlainString();
        return plain.isEmpty() ? "1" : plain;
    }

    /** 将 priceMicro 转成适合输入框编辑的纯小数字符串（无千分位逗号）。 */
    public static String editablePrice(long priceMicro) {
        if (priceMicro <= 0L) {
            return "";
        }
        double value = PriceMath.toDouble(priceMicro);
        if (value >= 1.0D) {
            return String.format(Locale.ROOT, "%.2f", value);
        }
        return BigDecimal.valueOf(priceMicro, 4).stripTrailingZeros().toPlainString();
    }

    /** 将 qtyMicro 转成适合输入框编辑的纯小数字符串（去尾部多余 0）。 */
    public static String editableQty(long qtyMicro) {
        return qtyMicro <= 0L ? "" : PriceMath.formatQty(qtyMicro);
    }

    public static long parsePriceMicro(String text, long fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            double v = Double.parseDouble(text.trim().replace(",", ""));
            if (!Double.isFinite(v) || v <= 0.0D) {
                return fallback;
            }
            long micro = PriceMath.fromDouble(v);
            return micro > 0L ? micro : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static long parseQtyMicro(String text, long fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            double v = Double.parseDouble(text.trim().replace(",", ""));
            if (!Double.isFinite(v) || v <= 0.0D) {
                return fallback;
            }
            long micro = PriceMath.qtyFromDouble(v);
            return micro > 0L ? micro : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 紧凑本地化成交量格式化（中文 12.5万 / 3.8亿；英文 125K / 3.8M；无数据时返回 —）。 */
    public static String formatVolume(long vol) {
        if (vol <= 0L) {
            return "—";
        }
        boolean zh = "zh".equals(Component.translatable("gui.stock.v2.vol.style").getString());
        if (zh) {
            if (vol >= 100_000_000L) {
                double yi = vol / 100_000_000.0D;
                return yi >= 100.0D ? String.format(Locale.ROOT, "%.0f亿", yi)
                        : yi >= 10.0D ? String.format(Locale.ROOT, "%.1f亿", yi)
                        : String.format(Locale.ROOT, "%.2f亿", yi);
            }
            if (vol >= 10_000L) {
                double wan = vol / 10_000.0D;
                return wan >= 1000.0D ? String.format(Locale.ROOT, "%.0f万", wan)
                        : String.format(Locale.ROOT, "%.1f万", wan);
            }
            return number(vol);
        }
        if (vol >= 1_000_000_000L) {
            double b = vol / 1_000_000_000.0D;
            return b >= 100.0D ? String.format(Locale.ROOT, "%.0fB", b)
                    : String.format(Locale.ROOT, "%.2fB", b);
        }
        if (vol >= 1_000_000L) {
            double m = vol / 1_000_000.0D;
            return m >= 100.0D ? String.format(Locale.ROOT, "%.0fM", m)
                    : String.format(Locale.ROOT, "%.1fM", m);
        }
        if (vol >= 1_000L) {
            double k = vol / 1_000.0D;
            return k >= 100.0D ? String.format(Locale.ROOT, "%.0fK", k)
                    : String.format(Locale.ROOT, "%.1fK", k);
        }
        return number(vol);
    }

    public static Component message() {
        return messageKey.isEmpty() ? Component.empty() : Component.translatable(messageKey, messageArgs);
    }

    public static boolean messageError() {
        return messageError;
    }

    public static long messageAt() {
        return messageAt;
    }

    public static String currency(String fallback) {
        return currency.isEmpty() ? fallback : currency;
    }

    public static void apply(CompoundTag tag) {
        switch (tag.getString("type")) {
            case "snapshot" -> applySnapshot(tag);
            case "market" -> applyMarket(tag);
            case "chart" -> applyChart(tag);
            case "result" -> applyResult(tag);
            case "feedTest" -> applyFeedTest(tag);
            case "board" -> applyBoard(tag);
            case "admin" -> applyAdmin(tag);
            default -> {
            }
        }
    }

    private static void applySnapshot(CompoundTag tag) {
        applyMarket(tag);
        hasSnapshot = true;
        admin = tag.getBoolean("admin");
        balance = tag.getLong("balance");
        currency = tag.getString("currency");
        fund = tag.getLong("fund");
        priceScaleFactor = tag.contains("priceScaleFactor") ? Math.max(1L, tag.getLong("priceScaleFactor"))
                : PriceMath.PRICE_SCALE;
        qtyScaleFactor = tag.contains("qtyScaleFactor") ? Math.max(1L, tag.getLong("qtyScaleFactor"))
                : PriceMath.QTY_SCALE;
        maxTradeQuantity = Math.max(1, tag.getInt("maxTradeQuantity"));
        maxTradeQtyMicro = tag.contains("maxTradeQtyMicro")
                ? Math.max(1L, tag.getLong("maxTradeQtyMicro"))
                : maxTradeQuantity * qtyScaleFactor;
        maxOpenOrders = Math.max(1, tag.getInt("maxOpenOrders"));
        maxPosition = Math.max(1L, tag.getLong("maxPosition"));
        maxPositionMicro = tag.contains("maxPositionMicro")
                ? Math.max(1L, tag.getLong("maxPositionMicro"))
                : saturatedMultiply(maxPosition, qtyScaleFactor);
        feeBps = Math.max(0, tag.getInt("feeBps"));
        barSeconds = Math.max(1, tag.getInt("barSeconds"));
        minFee = Math.max(0L, tag.getLong("minFee"));
        realFeedEnabled = !tag.contains("realFeedEnabled") || tag.getBoolean("realFeedEnabled");
        realFeedMinHoldSeconds = tag.contains("realFeedMinHoldSeconds")
                ? Math.max(0, tag.getInt("realFeedMinHoldSeconds")) : 0;
        realFeedSpreadBps = tag.contains("realFeedSpreadBps")
                ? Math.max(0, tag.getInt("realFeedSpreadBps")) : 0;

        DEFS.clear();
        ListTag defs = tag.getList("defs", Tag.TAG_COMPOUND);
        for (int i = 0; i < defs.size(); i++) {
            CompoundTag entry = defs.getCompound(i);
            Def def = new Def();
            def.symbol = entry.getString("symbol");
            def.name = entry.getString("name");
            def.nameKey = entry.getString("nameKey");
            def.sector = entry.getString("sector");
            def.base = entry.getLong("base");
            def.volatility = entry.getDouble("vol");
            def.depth = entry.getLong("depth");
            def.enabled = entry.getBoolean("enabled");
            def.halted = entry.getBoolean("halted");
            def.priceSource = PriceSource.parse(entry.getString("priceSource"));
            def.externalSymbol = entry.getString("externalSymbol");
            def.priceScale = entry.contains("priceScale") ? entry.getDouble("priceScale") : 1.0D;
            String prov = entry.getString("providerOverride");
            def.providerOverride = prov.isEmpty() ? "auto" : prov;
            DEFS.add(def);
        }

        POSITIONS.clear();
        ListTag positions = tag.getList("positions", Tag.TAG_COMPOUND);
        for (int i = 0; i < positions.size(); i++) {
            CompoundTag entry = positions.getCompound(i);
            Position position = new Position();
            position.quantity = entry.getLong("quantity");
            position.locked = entry.getLong("locked");
            position.cost = entry.getLong("cost");
            position.shortQuantity = entry.getLong("shortQuantity");
            position.shortLocked = entry.getLong("shortLocked");
            position.shortProceeds = entry.getLong("shortProceeds");
            position.shortMargin = entry.getLong("shortMargin");
            position.avgCostMicro = entry.getLong("avgCostMicro");
            position.avgShortPriceMicro = entry.getLong("avgShortPriceMicro");
            position.lastLongOpenAt = entry.getLong("lastLongOpenAt");
            position.lastShortOpenAt = entry.getLong("lastShortOpenAt");
            POSITIONS.put(entry.getString("symbol"), position);
        }

        ORDERS.clear();
        ListTag orders = tag.getList("orders", Tag.TAG_COMPOUND);
        for (int i = 0; i < orders.size(); i++) {
            CompoundTag entry = orders.getCompound(i);
            OrderView order = new OrderView();
            order.id = entry.getLong("id");
            order.symbol = entry.getString("symbol");
            order.buy = entry.getBoolean("buy");
            order.action = entry.contains("action") ? entry.getString("action") : (order.buy ? "BUY" : "SELL");
            order.market = entry.getBoolean("market");
            order.price = entry.getLong("price");
            order.quantity = entry.getLong("quantity");
            order.filled = entry.getLong("filled");
            order.state = entry.getString("state");
            order.expireAt = entry.getLong("expireAt");
            order.createdAt = entry.getLong("createdAt");
            ORDERS.add(order);
        }

        WATCH.clear();
        ListTag watch = tag.getList("watch", Tag.TAG_STRING);
        for (int i = 0; i < watch.size(); i++) {
            WATCH.add(watch.getString(i));
        }

        if (selected.isEmpty() || def(selected) == null) {
            selected = DEFS.isEmpty() ? "" : DEFS.get(0).symbol;
        }
        if (!limitMode && selectedQuote() != null) {
            limitPrice = editablePrice(selectedQuote().price);
        }
        lastSnapshotAt = System.currentTimeMillis();
    }

    private static void applyMarket(CompoundTag tag) {
        long next = tag.getLong("revision");
        if (next != 0L && next < revision) {
            return;
        }
        revision = next;
        enabled = tag.getBoolean("enabled");
        session = tag.getBoolean("session");
        index = tag.getLong("index");
        indexPrev = tag.getLong("indexPrev");
        if (tag.contains("newsText")) {
            newsSymbol = tag.getString("newsSymbol");
            newsImpact = tag.getInt("newsImpact");
            newsText = tag.getString("newsText");
            newsAt = tag.getLong("newsAt");
        }
        if (tag.contains("newsFeed")) {
            NEWS_FEED.clear();
            ListTag feed = tag.getList("newsFeed", Tag.TAG_COMPOUND);
            for (int i = 0; i < feed.size(); i++) {
                CompoundTag n = feed.getCompound(i);
                NEWS_FEED.add(new News(n.getString("symbol"), n.getInt("impact"), n.getString("text"), n.getLong("at")));
            }
        }
        ListTag quotes = tag.getList("quotes", Tag.TAG_COMPOUND);
        for (int i = 0; i < quotes.size(); i++) {
            CompoundTag entry = quotes.getCompound(i);
            String symbol = entry.getString("symbol");
            Quote quote = QUOTES.get(symbol);
            if (quote == null) {
                quote = new Quote();
                quote.symbol = symbol;
                QUOTES.put(symbol, quote);
            }
            quote.price = entry.getLong("price");
            quote.previous = entry.getLong("prev");
            quote.volume = entry.getLong("volume");
            if (entry.contains("marketVolume")) {
                quote.marketVolume = entry.getLong("marketVolume");
            }
            copyBookArray(entry.getLongArray("bp"), quote.bidPrices);
            copyBookArray(entry.getLongArray("bv"), quote.bidVolumes);
            copyBookArray(entry.getLongArray("ap"), quote.askPrices);
            copyBookArray(entry.getLongArray("av"), quote.askVolumes);
            if (entry.contains("prevClose")) {
                quote.prevClose = entry.getLong("prevClose");
                quote.dayOpen = entry.getLong("dayOpen");
                quote.dayHigh = entry.getLong("dayHigh");
                quote.dayLow = entry.getLong("dayLow");
            }
            if (entry.contains("feedStatus")) {
                quote.feedStatus = FeedStatus.parse(entry.getString("feedStatus"));
            } else if (entry.contains("prevClose")) {
                quote.feedStatus = FeedStatus.SIMULATED;
            }
            if (entry.contains("lastFeedEpochSec")) {
                quote.lastFeedEpochSec = entry.getLong("lastFeedEpochSec");
            }
            if (entry.contains("rawExternalPrice")) {
                quote.rawExternalPrice = entry.getDouble("rawExternalPrice");
            }
            if (entry.contains("feedProviderName")) {
                quote.feedProviderName = entry.getString("feedProviderName");
            }
            if (quote.prevClose <= 0L) {
                quote.prevClose = quote.previous;
            }
        }
        if (tag.contains("cd", Tag.TAG_COMPOUND)) {
            applyChartDelta(tag.getCompound("cd"));
        }
        if (def(selected) == null) {
            selected = DEFS.isEmpty() ? "" : DEFS.get(0).symbol;
        }
    }

    private static ZoneId zoneOf(CompoundTag tag) {
        if (!tag.contains("tz")) {
            return ZoneId.systemDefault();
        }
        try {
            return ZoneOffset.ofTotalSeconds(Math.max(-64_800, Math.min(64_800, tag.getInt("tz"))));
        } catch (RuntimeException ex) {
            return ZoneId.systemDefault();
        }
    }

    private static boolean[] seededOf(CompoundTag tag, int n) {
        boolean[] out = new boolean[n];
        if (tag.contains("sd")) {
            byte[] flags = tag.getByteArray("sd");
            for (int i = 0; i < n && i < flags.length; i++) {
                out[i] = flags[i] != 0;
            }
        }
        return out;
    }

    /** 行情广播附带的当前看图周期最近柱：只在 symbol + period 与已加载图表一致时合并。 */
    private static void applyChartDelta(CompoundTag delta) {
        if (!delta.getString("symbol").equals(chart.symbol)
                || BarPeriod.parse(delta.getString("period")) != chart.period || chart.isEmpty()) {
            return;
        }
        if (delta.contains("limit")) {
            chart.limit = Math.max(2, delta.getInt("limit"));
        }
        int appended = chart.mergeDelta(delta.getLongArray("t"), delta.getLongArray("o"), delta.getLongArray("h"),
                delta.getLongArray("l"), delta.getLongArray("c"), delta.getLongArray("v"),
                delta.contains("sd") ? delta.getByteArray("sd") : null);
        if (appended > 0 && panBars > 0) {
            panBars += appended; // 正在回看历史时，新柱不把视野顶走
        }
    }

    private static void copyBookArray(long[] src, long[] dst) {
        if (src == null) {
            return;
        }
        int len = Math.min(src.length, dst.length);
        System.arraycopy(src, 0, dst, 0, len);
    }

    private static void applyChart(CompoundTag tag) {
        Chart next = new Chart();
        next.symbol = tag.getString("symbol");
        legacyServer = !tag.contains("period");
        next.period = BarPeriod.parse(tag.getString("period"));
        if (legacyServer) {
            period = BarPeriod.M1;
        }
        next.barSeconds = Math.max(1, tag.getInt("barSeconds"));
        if (tag.contains("limit")) {
            next.limit = Math.max(2, tag.getInt("limit"));
        }
        next.zone = zoneOf(tag);
        long[] time = tag.getLongArray("t");
        long[] open = tag.getLongArray("o");
        long[] high = tag.getLongArray("h");
        long[] low = tag.getLongArray("l");
        long[] close = tag.getLongArray("c");
        long[] volume = tag.getLongArray("v");
        int n = Math.min(time.length, Math.min(open.length, Math.min(high.length, Math.min(low.length,
                Math.min(close.length, volume.length)))));
        next.time = java.util.Arrays.copyOf(time, n);
        next.open = java.util.Arrays.copyOf(open, n);
        next.high = java.util.Arrays.copyOf(high, n);
        next.low = java.util.Arrays.copyOf(low, n);
        next.close = java.util.Arrays.copyOf(close, n);
        next.volume = java.util.Arrays.copyOf(volume, n);
        next.seeded = seededOf(tag, n);
        boolean switched = !next.symbol.equals(chart.symbol) || next.period != chart.period;
        chart = next;
        int minZ = effectiveMinZoomBars();
        int maxZ = effectiveMaxZoomBars();
        if (switched) {
            panBars = 0;
            int defZ = Math.max(minZ, Math.min(maxZ, defaultZoomFor(next.period)));
            targetZoomBars = defZ;
            zoomBars = defZ;
        } else {
            targetZoomBars = Math.max(minZ, Math.min(maxZ, targetZoomBars));
            zoomBars = Math.max(minZ, Math.min(maxZ, zoomBars));
        }
        Quote q = QUOTES.get(next.symbol);
        if (q != null && tag.contains("bp")) {
            copyBookArray(tag.getLongArray("bp"), q.bidPrices);
            copyBookArray(tag.getLongArray("bv"), q.bidVolumes);
            copyBookArray(tag.getLongArray("ap"), q.askPrices);
            copyBookArray(tag.getLongArray("av"), q.askVolumes);
        }
    }

    private static void applyResult(CompoundTag tag) {
        long nonce = tag.getLong("nonce");
        if (pending && nonce != pendingNonce) {
            return;
        }
        pending = false;
        pendingAction = "";
        boolean ok = tag.getBoolean("ok");
        ListTag args = tag.getList("args", Tag.TAG_STRING);
        Object[] values = new Object[args.size()];
        for (int i = 0; i < args.size(); i++) {
            values[i] = args.getString(i);
        }
        setMessage(tag.getString("message"), !ok, values);
    }

    private static void applyFeedTest(CompoundTag tag) {
        FeedTestResult r = new FeedTestResult();
        r.nonce = tag.getLong("nonce");
        r.ok = tag.getBoolean("ok");
        r.externalSymbol = tag.getString("externalSymbol");
        r.suggestedSymbol = tag.getString("suggestedSymbol");
        r.priceSource = PriceSource.parse(tag.getString("priceSource"));
        r.sector = tag.getString("sector");
        r.name = tag.getString("name");
        r.priceMicro = tag.getLong("priceMicro");
        r.rawPrice = tag.getDouble("rawPrice");
        r.marketVolume = tag.getLong("marketVolume");
        r.provider = tag.getString("provider");
        r.feedStatus = FeedStatus.parse(tag.getString("feedStatus"));
        r.error = tag.getString("error");
        r.receivedAt = System.currentTimeMillis();
        lastFeedTest = r;
        feedTestVersion++;
        if (pending && r.nonce == pendingNonce) {
            pending = false;
            pendingAction = "";
        }
    }

    private static void applyBoard(CompoundTag tag) {
        BOARD.clear();
        ListTag rows = tag.getList("rows", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag entry = rows.getCompound(i);
            BoardRow row = new BoardRow();
            row.name = entry.getString("name");
            row.value = entry.getLong("value");
            row.cost = entry.getLong("cost");
            row.pct = entry.getLong("pct");
            row.me = entry.getBoolean("me");
            BOARD.add(row);
        }
        fund = tag.getLong("fund");
    }

    private static void applyAdmin(CompoundTag tag) {
        legacySimulatedCount = tag.getInt("legacySimulatedCount");
        prunableSimulatedCount = tag.getInt("prunableSimulatedCount");
        ADMIN_STOCKS.clear();
        ListTag stocks = tag.getList("stocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < stocks.size(); i++) {
            CompoundTag entry = stocks.getCompound(i);
            AdminStock stock = new AdminStock();
            stock.symbol = entry.getString("symbol");
            stock.name = entry.getString("name");
            stock.sector = entry.getString("sector");
            stock.base = entry.getLong("base");
            stock.volatility = entry.getDouble("vol");
            stock.depth = entry.getLong("depth");
            stock.enabled = entry.getBoolean("enabled");
            stock.halted = entry.getBoolean("halted");
            stock.holders = entry.getInt("holders");
            stock.orders = entry.getInt("orders");
            stock.price = entry.getLong("price");
            stock.marketVolume = entry.getLong("marketVolume");
            stock.priceSource = PriceSource.parse(entry.getString("priceSource"));
            stock.externalSymbol = entry.getString("externalSymbol");
            stock.priceScale = entry.contains("priceScale") ? entry.getDouble("priceScale") : 1.0D;
            String prov = entry.getString("providerOverride");
            stock.providerOverride = prov.isEmpty() ? "auto" : prov;
            stock.feedStatus = entry.contains("feedStatus")
                    ? FeedStatus.parse(entry.getString("feedStatus")) : FeedStatus.SIMULATED;
            stock.lastFeedEpochSec = entry.getLong("lastFeedEpochSec");
            stock.rawExternalPrice = entry.getDouble("rawExternalPrice");
            stock.feedProviderName = entry.getString("feedProviderName");
            ADMIN_STOCKS.add(stock);
        }
        AUDIT.clear();
        ListTag audit = tag.getList("audit", Tag.TAG_COMPOUND);
        for (int i = 0; i < audit.size(); i++) {
            CompoundTag entry = audit.getCompound(i);
            AuditRow row = new AuditRow();
            row.time = entry.getLong("time");
            row.actor = entry.getString("actor");
            row.action = entry.getString("action");
            row.detail = entry.getString("detail");
            AUDIT.add(row);
        }
    }

    private static void setMessage(String key, boolean error, Object... args) {
        messageKey = key == null ? "" : key;
        messageError = error;
        messageArgs = args;
        messageAt = System.currentTimeMillis();
    }

    /** 与服务端 StockMarketConfig.fee / PriceMath.fee 同一算法。 */
    public static long fee(long total) {
        return PriceMath.fee(total, feeBps, minFee);
    }

    public static long multiply(long a, long b) {
        return saturatedMultiply(a, b);
    }

    public static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    public static String percent(long bps) {
        return String.format(Locale.ROOT, "%+.2f%%", bps / 100.0D);
    }

    public static String shortPercent(long bps) {
        return String.format(Locale.ROOT, "%+.1f%%", bps / 100.0D);
    }

    public static String price(double value) {
        return String.format(Locale.ROOT, "%,.2f", value);
    }

    public static long parseLong(String text, long fallback) {
        try {
            return Long.parseLong(text == null ? "" : text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long saturatedMultiply(long a, long b) {
        if (a <= 0L || b <= 0L) {
            return 0L;
        }
        return a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }

    private static long saturatedAdd(long a, long b) {
        long sum = a + b;
        return sum < 0L ? Long.MAX_VALUE : sum;
    }
}
