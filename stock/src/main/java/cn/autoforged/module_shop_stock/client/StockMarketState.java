package cn.autoforged.module_shop_stock.client;

import cn.autoforged.module_shop_stock.market.bars.BarPeriod;
import cn.autoforged.module_shop_stock.network.StockMarketNetwork;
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

        public String label() {
            if (!this.name.isEmpty()) {
                return this.name;
            }
            return this.nameKey.isEmpty() ? this.symbol : Component.translatable(this.nameKey).getString();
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
        public long[] bidPrices = new long[BOOK_LEVELS];
        public long[] bidVolumes = new long[BOOK_LEVELS];
        public long[] askPrices = new long[BOOK_LEVELS];
        public long[] askVolumes = new long[BOOK_LEVELS];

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

        public long available() {
            return Math.max(0L, this.quantity - this.locked);
        }

        public long averageCost() {
            return this.quantity <= 0L ? 0L : this.cost / this.quantity;
        }

        public long availableShort() {
            return Math.max(0L, this.shortQuantity - this.shortLocked);
        }

        public long averageShortPrice() {
            return this.shortQuantity <= 0L ? 0L : this.shortProceeds / this.shortQuantity;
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
    public static String quantity = "1";
    public static String limitPrice = "";
    public static boolean limitMode;
    public static long balance = -1L;
    public static long index = 1000L;
    public static long indexPrev = 1000L;
    public static long fund;
    public static long revision;
    public static long lastSnapshotAt;
    public static int maxTradeQuantity = 1000;
    public static int maxOpenOrders = 12;
    public static long maxPosition = 100_000L;
    public static int feeBps = 30;
    public static int barSeconds = 60;
    public static long minFee = 1L;
    public static boolean enabled = true;
    public static boolean session = true;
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
        quantity = "1";
        limitPrice = "";
        limitMode = false;
        balance = -1L;
        index = 1000L;
        indexPrev = 1000L;
        fund = 0L;
        maxOpenOrders = 12;
        maxPosition = 100_000L;
        barSeconds = 60;
        revision = 0L;
        lastSnapshotAt = 0L;
        hasSnapshot = false;
        pending = false;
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
                String haystack = (def.symbol + " " + def.label() + " " + def.sector).toLowerCase(Locale.ROOT);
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
        long longVal = pos.quantity > 0L ? saturatedMultiply(quote.price, pos.quantity) : 0L;
        long shortVal = 0L;
        if (pos.shortQuantity > 0L) {
            long coverCost = saturatedMultiply(quote.price, pos.shortQuantity);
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
            pnl += saturatedMultiply(quote.price, pos.quantity) - pos.cost;
        }
        if (pos.shortQuantity > 0L) {
            pnl += pos.shortProceeds - saturatedMultiply(quote.price, pos.shortQuantity);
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

    /** 提交四向委托：side 取值为 "buy"（买多）、"sell"（平多）、"short"（卖空）、"cover"（平空）。 */
    public static boolean submitSide(String side) {
        if (isPending()) {
            return false;
        }
        Def def = selectedDef();
        Quote quote = selectedQuote();
        long amount = parseLong(quantity, -1L);
        if (def == null || quote == null || amount <= 0L || amount > maxTradeQuantity) {
            setMessage("msg.stock.invalid_quantity", true, maxTradeQuantity);
            return false;
        }
        long price = limitMode ? parseLong(limitPrice, -1L) : quote.price;
        if (price <= 0L) {
            setMessage("msg.stock.limit_invalid", true, 1, quote.price);
            return false;
        }
        pending = true;
        pendingAt = System.currentTimeMillis();
        messageKey = "";
        pendingNonce = ThreadLocalRandom.current().nextLong();
        if (pendingNonce == 0L) {
            pendingNonce = 1L;
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "trade");
        tag.putString("side", side);
        tag.putString("kind", limitMode ? "limit" : "market");
        tag.putString("symbol", def.symbol);
        tag.putLong("quantity", amount);
        tag.putLong("price", price);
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
        if (pending && System.currentTimeMillis() - pendingAt > 5000L) {
            pending = false;
        }
        return pending;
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
        switch (tag.getStringOr("type", "")) {
            case "snapshot" -> applySnapshot(tag);
            case "market" -> applyMarket(tag);
            case "chart" -> applyChart(tag);
            case "result" -> applyResult(tag);
            case "board" -> applyBoard(tag);
            case "admin" -> applyAdmin(tag);
            default -> {
            }
        }
    }

    private static void applySnapshot(CompoundTag tag) {
        applyMarket(tag);
        hasSnapshot = true;
        admin = tag.getBooleanOr("admin", false);
        balance = tag.getLongOr("balance", 0L);
        currency = tag.getStringOr("currency", "");
        fund = tag.getLongOr("fund", 0L);
        maxTradeQuantity = Math.max(1, tag.getIntOr("maxTradeQuantity", 1));
        maxOpenOrders = Math.max(1, tag.getIntOr("maxOpenOrders", 1));
        maxPosition = Math.max(1L, tag.getLongOr("maxPosition", 1L));
        feeBps = Math.max(0, tag.getIntOr("feeBps", 0));
        barSeconds = Math.max(1, tag.getIntOr("barSeconds", 60));
        minFee = Math.max(0L, tag.getLongOr("minFee", 0L));

        DEFS.clear();
        ListTag defs = tag.getListOrEmpty("defs");
        for (int i = 0; i < defs.size(); i++) {
            CompoundTag entry = defs.getCompoundOrEmpty(i);
            Def def = new Def();
            def.symbol = entry.getStringOr("symbol", "");
            def.name = entry.getStringOr("name", "");
            def.nameKey = entry.getStringOr("nameKey", "");
            def.sector = entry.getStringOr("sector", "");
            def.base = entry.getLongOr("base", 0L);
            def.volatility = entry.getDoubleOr("vol", 0.0D);
            def.depth = entry.getLongOr("depth", 0L);
            def.enabled = entry.getBooleanOr("enabled", false);
            def.halted = entry.getBooleanOr("halted", false);
            DEFS.add(def);
        }

        POSITIONS.clear();
        ListTag positions = tag.getListOrEmpty("positions");
        for (int i = 0; i < positions.size(); i++) {
            CompoundTag entry = positions.getCompoundOrEmpty(i);
            Position position = new Position();
            position.quantity = entry.getLongOr("quantity", 0L);
            position.locked = entry.getLongOr("locked", 0L);
            position.cost = entry.getLongOr("cost", 0L);
            position.shortQuantity = entry.getLongOr("shortQuantity", 0L);
            position.shortLocked = entry.getLongOr("shortLocked", 0L);
            position.shortProceeds = entry.getLongOr("shortProceeds", 0L);
            position.shortMargin = entry.getLongOr("shortMargin", 0L);
            POSITIONS.put(entry.getStringOr("symbol", ""), position);
        }

        ORDERS.clear();
        ListTag orders = tag.getListOrEmpty("orders");
        for (int i = 0; i < orders.size(); i++) {
            CompoundTag entry = orders.getCompoundOrEmpty(i);
            OrderView order = new OrderView();
            order.id = entry.getLongOr("id", 0L);
            order.symbol = entry.getStringOr("symbol", "");
            order.buy = entry.getBooleanOr("buy", false);
            order.action = entry.contains("action") ? entry.getStringOr("action", "") : (order.buy ? "BUY" : "SELL");
            order.market = entry.getBooleanOr("market", false);
            order.price = entry.getLongOr("price", 0L);
            order.quantity = entry.getLongOr("quantity", 0L);
            order.filled = entry.getLongOr("filled", 0L);
            order.state = entry.getStringOr("state", "");
            order.expireAt = entry.getLongOr("expireAt", 0L);
            order.createdAt = entry.getLongOr("createdAt", 0L);
            ORDERS.add(order);
        }

        WATCH.clear();
        ListTag watch = tag.getListOrEmpty("watch");
        for (int i = 0; i < watch.size(); i++) {
            WATCH.add(watch.getStringOr(i, ""));
        }

        if (selected.isEmpty() || def(selected) == null) {
            selected = DEFS.isEmpty() ? "" : DEFS.get(0).symbol;
        }
        if (!limitMode && selectedQuote() != null) {
            limitPrice = String.valueOf(selectedQuote().price);
        }
        lastSnapshotAt = System.currentTimeMillis();
    }

    private static void applyMarket(CompoundTag tag) {
        long next = tag.getLongOr("revision", 0L);
        if (next != 0L && next < revision) {
            return;
        }
        revision = next;
        enabled = tag.getBooleanOr("enabled", false);
        session = tag.getBooleanOr("session", false);
        index = tag.getLongOr("index", 1000L);
        indexPrev = tag.getLongOr("indexPrev", 1000L);
        if (tag.contains("newsText")) {
            newsSymbol = tag.getStringOr("newsSymbol", "");
            newsImpact = tag.getIntOr("newsImpact", 0);
            newsText = tag.getStringOr("newsText", "");
            newsAt = tag.getLongOr("newsAt", 0L);
        }
        if (tag.contains("newsFeed")) {
            NEWS_FEED.clear();
            ListTag feed = tag.getListOrEmpty("newsFeed");
            for (int i = 0; i < feed.size(); i++) {
                CompoundTag n = feed.getCompoundOrEmpty(i);
                NEWS_FEED.add(new News(n.getStringOr("symbol", ""), n.getIntOr("impact", 0),
                        n.getStringOr("text", ""), n.getLongOr("at", 0L)));
            }
        }
        ListTag quotes = tag.getListOrEmpty("quotes");
        for (int i = 0; i < quotes.size(); i++) {
            CompoundTag entry = quotes.getCompoundOrEmpty(i);
            String symbol = entry.getStringOr("symbol", "");
            Quote quote = QUOTES.get(symbol);
            if (quote == null) {
                quote = new Quote();
                quote.symbol = symbol;
                QUOTES.put(symbol, quote);
            }
            quote.price = entry.getLongOr("price", 0L);
            quote.previous = entry.getLongOr("prev", 0L);
            quote.volume = entry.getLongOr("volume", 0L);
            copyBookArray(entry.getLongArray("bp").orElse(new long[0]), quote.bidPrices);
            copyBookArray(entry.getLongArray("bv").orElse(new long[0]), quote.bidVolumes);
            copyBookArray(entry.getLongArray("ap").orElse(new long[0]), quote.askPrices);
            copyBookArray(entry.getLongArray("av").orElse(new long[0]), quote.askVolumes);
            if (entry.contains("prevClose")) {
                quote.prevClose = entry.getLongOr("prevClose", 0L);
                quote.dayOpen = entry.getLongOr("dayOpen", 0L);
                quote.dayHigh = entry.getLongOr("dayHigh", 0L);
                quote.dayLow = entry.getLongOr("dayLow", 0L);
            }
            if (quote.prevClose <= 0L) {
                quote.prevClose = quote.previous;
            }
        }
        if (tag.getCompound("cd").isPresent()) {
            applyChartDelta(tag.getCompoundOrEmpty("cd"));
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
            return ZoneOffset.ofTotalSeconds(Math.max(-64_800, Math.min(64_800, tag.getIntOr("tz", 0))));
        } catch (RuntimeException ex) {
            return ZoneId.systemDefault();
        }
    }

    private static boolean[] seededOf(CompoundTag tag, int n) {
        boolean[] out = new boolean[n];
        byte[] flags = tag.getByteArray("sd").orElse(null);
        if (flags != null) {
            for (int i = 0; i < n && i < flags.length; i++) {
                out[i] = flags[i] != 0;
            }
        }
        return out;
    }

    /** 行情广播附带的当前看图周期最近柱：只在 symbol + period 与已加载图表一致时合并。 */
    private static void applyChartDelta(CompoundTag delta) {
        if (!delta.getStringOr("symbol", "").equals(chart.symbol)
                || BarPeriod.parse(delta.getStringOr("period", "")) != chart.period || chart.isEmpty()) {
            return;
        }
        if (delta.contains("limit")) {
            chart.limit = Math.max(2, delta.getIntOr("limit", chart.limit));
        }
        int appended = chart.mergeDelta(
                delta.getLongArray("t").orElse(new long[0]),
                delta.getLongArray("o").orElse(new long[0]),
                delta.getLongArray("h").orElse(new long[0]),
                delta.getLongArray("l").orElse(new long[0]),
                delta.getLongArray("c").orElse(new long[0]),
                delta.getLongArray("v").orElse(new long[0]),
                delta.getByteArray("sd").orElse(null));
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
        next.symbol = tag.getStringOr("symbol", "");
        legacyServer = !tag.contains("period");
        next.period = BarPeriod.parse(tag.getStringOr("period", ""));
        if (legacyServer) {
            period = BarPeriod.M1;
        }
        next.barSeconds = Math.max(1, tag.getIntOr("barSeconds", 60));
        if (tag.contains("limit")) {
            next.limit = Math.max(2, tag.getIntOr("limit", next.limit));
        }
        next.zone = zoneOf(tag);
        long[] time = tag.getLongArray("t").orElse(new long[0]);
        long[] open = tag.getLongArray("o").orElse(new long[0]);
        long[] high = tag.getLongArray("h").orElse(new long[0]);
        long[] low = tag.getLongArray("l").orElse(new long[0]);
        long[] close = tag.getLongArray("c").orElse(new long[0]);
        long[] volume = tag.getLongArray("v").orElse(new long[0]);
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
            copyBookArray(tag.getLongArray("bp").orElse(new long[0]), q.bidPrices);
            copyBookArray(tag.getLongArray("bv").orElse(new long[0]), q.bidVolumes);
            copyBookArray(tag.getLongArray("ap").orElse(new long[0]), q.askPrices);
            copyBookArray(tag.getLongArray("av").orElse(new long[0]), q.askVolumes);
        }
    }

    private static void applyResult(CompoundTag tag) {
        long nonce = tag.getLongOr("nonce", 0L);
        if (pending && nonce != pendingNonce) {
            return;
        }
        pending = false;
        boolean ok = tag.getBooleanOr("ok", false);
        ListTag args = tag.getListOrEmpty("args");
        Object[] values = new Object[args.size()];
        for (int i = 0; i < args.size(); i++) {
            values[i] = args.getStringOr(i, "");
        }
        setMessage(tag.getStringOr("message", ""), !ok, values);
    }

    private static void applyBoard(CompoundTag tag) {
        BOARD.clear();
        ListTag rows = tag.getListOrEmpty("rows");
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag entry = rows.getCompoundOrEmpty(i);
            BoardRow row = new BoardRow();
            row.name = entry.getStringOr("name", "");
            row.value = entry.getLongOr("value", 0L);
            row.cost = entry.getLongOr("cost", 0L);
            row.pct = entry.getLongOr("pct", 0L);
            row.me = entry.getBooleanOr("me", false);
            BOARD.add(row);
        }
        fund = tag.getLongOr("fund", 0L);
    }

    private static void applyAdmin(CompoundTag tag) {
        ADMIN_STOCKS.clear();
        ListTag stocks = tag.getListOrEmpty("stocks");
        for (int i = 0; i < stocks.size(); i++) {
            CompoundTag entry = stocks.getCompoundOrEmpty(i);
            AdminStock stock = new AdminStock();
            stock.symbol = entry.getStringOr("symbol", "");
            stock.name = entry.getStringOr("name", "");
            stock.sector = entry.getStringOr("sector", "");
            stock.base = entry.getLongOr("base", 0L);
            stock.volatility = entry.getDoubleOr("vol", 0.0D);
            stock.depth = entry.getLongOr("depth", 0L);
            stock.enabled = entry.getBooleanOr("enabled", false);
            stock.halted = entry.getBooleanOr("halted", false);
            stock.holders = entry.getIntOr("holders", 0);
            stock.orders = entry.getIntOr("orders", 0);
            stock.price = entry.getLongOr("price", 0L);
            ADMIN_STOCKS.add(stock);
        }
        AUDIT.clear();
        ListTag audit = tag.getListOrEmpty("audit");
        for (int i = 0; i < audit.size(); i++) {
            CompoundTag entry = audit.getCompoundOrEmpty(i);
            AuditRow row = new AuditRow();
            row.time = entry.getLongOr("time", 0L);
            row.actor = entry.getStringOr("actor", "");
            row.action = entry.getStringOr("action", "");
            row.detail = entry.getStringOr("detail", "");
            AUDIT.add(row);
        }
    }

    private static void setMessage(String key, boolean error, Object... args) {
        messageKey = key == null ? "" : key;
        messageError = error;
        messageArgs = args;
        messageAt = System.currentTimeMillis();
    }

    /** 与服务端 StockMarketConfig.fee 同一算法：按 feeBps 向上取整，不低于 minFee，且不超过成交额 - 1。 */
    public static long fee(long total) {
        if (feeBps <= 0 || total <= 0L) {
            return 0L;
        }
        long raw = (total / 10_000L) * feeBps + ((total % 10_000L) * feeBps + 9_999L) / 10_000L;
        return Math.min(Math.max(minFee, raw), Math.max(0L, total - 1L));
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
