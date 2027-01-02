package cn.autoforged.module_shop_stock.market.feed;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * 六大免 Key 公开行情/K 线数据源的纯 Java 解析器集合：
 * 腾讯财经、东方财富、Yahoo Finance v8、OKX、Gate.io、Binance 公共行情镜像。
 */
public final class FeedParsers {
    private static final DateTimeFormatter TENCENT_CN_DT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter TENCENT_HK_DT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");
    private static final DateTimeFormatter TENCENT_US_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter EM_MIN_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter ISO_DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private FeedParsers() {
    }

    // ------------------------------------------------------------------ 1. 腾讯财经 (A/HK/US 批量行情 + 日K)

    /**
     * 解析 {@code https://qt.gtimg.cn/q=sh600519,hk00700,usNVDA} 的批量响应（已按 GB18030/GBK/UTF-8 解码）。
     */
    public static Map<String, ExternalQuote> parseTencentQuotes(String body, Instant now) {
        Map<String, ExternalQuote> out = new LinkedHashMap<>();
        if (body == null || body.isBlank()) {
            return out;
        }
        long fetchedSec = now.getEpochSecond();
        for (String rawLine : body.split("\\R")) {
            String line = rawLine.trim();
            if (!line.startsWith("v_")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 2) {
                continue;
            }
            String key = line.substring(2, eq).trim();
            if ("pv_none_match".equalsIgnoreCase(key)) {
                continue;
            }
            String canonical = FeedSymbolNormalizer.normalizeStock(key);
            if (canonical.isEmpty()) {
                continue;
            }
            int firstQuote = line.indexOf('"', eq + 1);
            int lastQuote = line.lastIndexOf('"');
            if (firstQuote < 0 || lastQuote <= firstQuote) {
                continue;
            }
            String payload = line.substring(firstQuote + 1, lastQuote);
            String[] parts = payload.split("~", -1);
            if (parts.length < 35) {
                continue;
            }
            String displayName = parts.length > 1 ? parts[1].trim() : "";
            double price = parseDouble(parts[3]);
            if (price <= 0.0D) {
                continue;
            }
            double prevClose = parseDouble(parts[4]);
            double dayOpen = parseDouble(parts[5]);
            double volumeRaw = parts.length > 36 ? parseDouble(parts[36]) : 0.0D;
            if (volumeRaw <= 0.0D) {
                volumeRaw = parseDouble(parts[6]);
            }
            // 腾讯财经 A 股成交量单位为「手」（100 股），港股与美股直接为「股」
            boolean isCnAShare = canonical.startsWith("sh")
                    || canonical.startsWith("sz")
                    || canonical.startsWith("bj");
            double volume = isCnAShare ? volumeRaw * 100.0D : volumeRaw;
            double dayHigh = parseDouble(parts[33]);
            if (dayHigh <= 0.0D && parts.length > 41) {
                dayHigh = parseDouble(parts[41]);
            }
            double dayLow = parseDouble(parts[34]);
            if (dayLow <= 0.0D && parts.length > 42) {
                dayLow = parseDouble(parts[42]);
            }
            long quoteEpochSec = parseTencentTimestamp(canonical, parts[30]);
            boolean halted = isTencentHalted(canonical, parts.length > 40 ? parts[40] : "");
            boolean marketOpen = MarketSessionHelper.isStockMarketOpen(canonical, now, quoteEpochSec, halted);

            ExternalQuote quote = new ExternalQuote(
                    canonical, price,
                    prevClose > 0.0D ? prevClose : price,
                    dayOpen > 0.0D ? dayOpen : price,
                    dayHigh > 0.0D ? dayHigh : price,
                    dayLow > 0.0D ? dayLow : price,
                    Math.max(0.0D, volume),
                    quoteEpochSec, fetchedSec, marketOpen, "Tencent", displayName);
            out.put(canonical, quote);
        }
        return out;
    }

    static long parseTencentTimestamp(String canonical, String raw) {
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        String text = raw.trim();
        ZoneId zone = MarketSessionHelper.exchangeZone(canonical);
        DateTimeFormatter[] fmts = new DateTimeFormatter[]{TENCENT_CN_DT, TENCENT_HK_DT, TENCENT_US_DT};
        for (DateTimeFormatter fmt : fmts) {
            try {
                return LocalDateTime.parse(text, fmt).atZone(zone).toEpochSecond();
            } catch (DateTimeParseException ignored) {
            }
        }
        return 0L;
    }

    private static boolean isTencentHalted(String canonical, String statusField) {
        if (statusField == null || statusField.isBlank()) {
            return false;
        }
        String s = statusField.trim().toUpperCase();
        // A 股腾讯状态位：S=停牌、D=退市、Z=临停、U=未上市
        return "S".equals(s) || "D".equals(s) || "Z".equals(s) || "U".equals(s);
    }

    /** 解析腾讯日 K 接口（web.ifzq.gtimg.cn/appstock/app/...fqkline/get）。 */
    public static List<ExternalCandle> parseTencentDailyKlines(String canonical, String json) {
        List<ExternalCandle> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject data = obj(root, "data");
            if (data == null) {
                return out;
            }
            ZoneId zone = MarketSessionHelper.exchangeZone(canonical);
            for (String key : data.keySet()) {
                JsonObject entry = obj(data, key);
                if (entry == null) {
                    continue;
                }
                JsonArray arr = arr(entry, "qfqday");
                if (arr == null) {
                    arr = arr(entry, "day");
                }
                if (arr == null) {
                    continue;
                }
                for (JsonElement el : arr) {
                    if (!el.isJsonArray()) {
                        continue;
                    }
                    JsonArray row = el.getAsJsonArray();
                    if (row.size() < 6) {
                        continue;
                    }
                    // 腾讯 K 线列序：[date, open, close, high, low, volume]
                    LocalDate day = LocalDate.parse(str(row.get(0)), ISO_DAY);
                    long ts = day.atStartOfDay(zone).toEpochSecond();
                    double open = parseDouble(str(row.get(1)));
                    double close = parseDouble(str(row.get(2)));
                    double high = parseDouble(str(row.get(3)));
                    double low = parseDouble(str(row.get(4)));
                    double vol = parseDouble(str(row.get(5)));
                    ExternalCandle c = new ExternalCandle(ts, open, high, low, close, Math.max(0.0D, vol));
                    if (c.isValid()) {
                        out.add(c);
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        out.sort(Comparator.comparingLong(ExternalCandle::epochSec));
        return out;
    }

    // ------------------------------------------------------------------ 2. 东方财富 (行情 + 分钟 K 线)

    @Nullable
    public static ExternalQuote parseEastmoneyQuote(String canonical, String json, Instant now) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject data = obj(root, "data");
            if (data == null) {
                return null;
            }
            int decimals = (int) Math.max(0L, Math.min(6L, parseLong(data.get("f59"), 2L)));
            double scale = Math.pow(10.0D, decimals);
            double price = parseEastmoneyNumber(data.get("f43"), scale);
            if (price <= 0.0D) {
                return null;
            }
            double dayHigh = parseEastmoneyNumber(data.get("f44"), scale);
            double dayLow = parseEastmoneyNumber(data.get("f45"), scale);
            double dayOpen = parseEastmoneyNumber(data.get("f46"), scale);
            double volumeRaw = parseDouble(data.get("f47"));
            boolean isCnAShare = canonical.startsWith("sh")
                    || canonical.startsWith("sz")
                    || canonical.startsWith("bj");
            double volume = isCnAShare ? volumeRaw * 100.0D : volumeRaw;
            String displayName = str(data.get("f58")).trim();
            double prevClose = parseEastmoneyNumber(data.get("f60"), scale);
            long status = parseLong(data.get("f292"), -1L);
            // f292 == 2 表示东财盘中交易中；其他状态（如 1/3/4/5/13）表示休市/集合竞价外/停牌
            boolean marketOpen = status == 2L
                    || (status < 0L && MarketSessionHelper.isWithinRegularSession(canonical, now));
            long nowSec = now.getEpochSecond();
            return new ExternalQuote(
                    canonical, price,
                    prevClose > 0.0D ? prevClose : price,
                    dayOpen > 0.0D ? dayOpen : price,
                    dayHigh > 0.0D ? dayHigh : price,
                    dayLow > 0.0D ? dayLow : price,
                    Math.max(0.0D, volume),
                    nowSec, nowSec, marketOpen, "Eastmoney", displayName);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static List<ExternalCandle> parseEastmoneyKlines(String canonical, String json) {
        List<ExternalCandle> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject data = obj(root, "data");
            JsonArray klines = data == null ? null : arr(data, "klines");
            if (klines == null) {
                return out;
            }
            ZoneId zone = MarketSessionHelper.exchangeZone(canonical);
            for (JsonElement el : klines) {
                String line = str(el);
                String[] parts = line.split(",");
                if (parts.length < 6) {
                    continue;
                }
                // 东财列序：time, open, close, high, low, volume
                long ts = parseEastmoneyTime(parts[0].trim(), zone);
                if (ts <= 0L) {
                    continue;
                }
                double open = parseDouble(parts[1]);
                double close = parseDouble(parts[2]);
                double high = parseDouble(parts[3]);
                double low = parseDouble(parts[4]);
                double vol = parseDouble(parts[5]);
                ExternalCandle candle = new ExternalCandle(ts, open, high, low, close, Math.max(0.0D, vol));
                if (candle.isValid()) {
                    out.add(candle);
                }
            }
        } catch (RuntimeException ignored) {
        }
        out.sort(Comparator.comparingLong(ExternalCandle::epochSec));
        return out;
    }

    private static long parseEastmoneyTime(String raw, ZoneId zone) {
        try {
            if (raw.length() == 10) {
                return LocalDate.parse(raw, ISO_DAY).atStartOfDay(zone).toEpochSecond();
            }
            return LocalDateTime.parse(raw, EM_MIN_DT).atZone(zone).toEpochSecond();
        } catch (DateTimeParseException e) {
            return 0L;
        }
    }

    private static double parseEastmoneyNumber(@Nullable JsonElement el, double scale) {
        if (el == null || el.isJsonNull()) {
            return 0.0D;
        }
        double raw = parseDouble(el);
        return raw > 0.0D ? raw / scale : 0.0D;
    }

    // ------------------------------------------------------------------ 3. Yahoo Finance v8 (行情 + K 线)

    @Nullable
    public static ExternalQuote parseYahooQuote(String canonical, String json, Instant now) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject chart = obj(root, "chart");
            JsonArray results = chart == null ? null : arr(chart, "result");
            if (results == null || results.isEmpty()) {
                return null;
            }
            JsonObject res = results.get(0).getAsJsonObject();
            JsonObject meta = obj(res, "meta");
            if (meta == null) {
                return null;
            }
            double price = parseDouble(meta.get("regularMarketPrice"));
            if (price <= 0.0D) {
                return null;
            }
            double prevClose = parseDouble(meta.get("chartPreviousClose"));
            if (prevClose <= 0.0D) {
                prevClose = parseDouble(meta.get("previousClose"));
            }
            double dayHigh = parseDouble(meta.get("regularMarketDayHigh"));
            double dayLow = parseDouble(meta.get("regularMarketDayLow"));
            double volume = parseDouble(meta.get("regularMarketVolume"));
            double dayOpen = firstValidOpenFromYahoo(res);
            String displayName = str(meta.get("shortName")).trim();
            if (displayName.isEmpty()) {
                displayName = str(meta.get("longName")).trim();
            }
            long quoteEpochSec = parseLong(meta.get("regularMarketTime"), 0L);

            long regStart = 0L;
            long regEnd = 0L;
            JsonObject ctp = obj(meta, "currentTradingPeriod");
            JsonObject reg = ctp == null ? null : obj(ctp, "regular");
            if (reg != null) {
                regStart = parseLong(reg.get("start"), 0L);
                regEnd = parseLong(reg.get("end"), 0L);
            }
            boolean marketOpen = MarketSessionHelper.isYahooRegularOpen(canonical, now, quoteEpochSec, regStart, regEnd);
            return new ExternalQuote(
                    canonical, price,
                    prevClose > 0.0D ? prevClose : price,
                    dayOpen > 0.0D ? dayOpen : price,
                    dayHigh > 0.0D ? dayHigh : price,
                    dayLow > 0.0D ? dayLow : price,
                    Math.max(0.0D, volume),
                    quoteEpochSec, now.getEpochSecond(), marketOpen, "Yahoo", displayName);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static double firstValidOpenFromYahoo(JsonObject res) {
        JsonObject ind = obj(res, "indicators");
        JsonArray quoteArr = ind == null ? null : arr(ind, "quote");
        if (quoteArr == null || quoteArr.isEmpty() || !quoteArr.get(0).isJsonObject()) {
            return 0.0D;
        }
        JsonArray opens = arr(quoteArr.get(0).getAsJsonObject(), "open");
        if (opens == null) {
            return 0.0D;
        }
        for (JsonElement el : opens) {
            double v = parseDouble(el);
            if (v > 0.0D) {
                return v;
            }
        }
        return 0.0D;
    }

    public static List<ExternalCandle> parseYahooCandles(String json) {
        List<ExternalCandle> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject chart = obj(root, "chart");
            JsonArray results = chart == null ? null : arr(chart, "result");
            if (results == null || results.isEmpty()) {
                return out;
            }
            JsonObject res = results.get(0).getAsJsonObject();
            JsonArray tsArr = arr(res, "timestamp");
            JsonObject ind = obj(res, "indicators");
            JsonArray qArr = ind == null ? null : arr(ind, "quote");
            if (tsArr == null || qArr == null || qArr.isEmpty()) {
                return out;
            }
            JsonObject q = qArr.get(0).getAsJsonObject();
            JsonArray oArr = arr(q, "open");
            JsonArray hArr = arr(q, "high");
            JsonArray lArr = arr(q, "low");
            JsonArray cArr = arr(q, "close");
            JsonArray vArr = arr(q, "volume");
            if (oArr == null || hArr == null || lArr == null || cArr == null) {
                return out;
            }
            int n = Math.min(tsArr.size(), Math.min(oArr.size(), Math.min(hArr.size(),
                    Math.min(lArr.size(), cArr.size()))));
            for (int i = 0; i < n; i++) {
                long ts = parseLong(tsArr.get(i), 0L);
                double o = parseDouble(oArr.get(i));
                double h = parseDouble(hArr.get(i));
                double l = parseDouble(lArr.get(i));
                double c = parseDouble(cArr.get(i));
                double v = (vArr != null && i < vArr.size()) ? Math.max(0.0D, parseDouble(vArr.get(i))) : 0.0D;
                ExternalCandle candle = new ExternalCandle(ts, o, h, l, c, v);
                if (candle.isValid()) {
                    out.add(candle);
                }
            }
        } catch (RuntimeException ignored) {
        }
        out.sort(Comparator.comparingLong(ExternalCandle::epochSec));
        return out;
    }

    // ------------------------------------------------------------------ 4. OKX (加密 24/7 行情 + K 线)

    @Nullable
    public static ExternalQuote parseOkxTicker(String canonicalCrypto, String json, Instant now) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!"0".equals(str(root.get("code")))) {
                return null;
            }
            JsonArray data = arr(root, "data");
            if (data == null || data.isEmpty()) {
                return null;
            }
            JsonObject row = data.get(0).getAsJsonObject();
            double price = parseDouble(row.get("last"));
            if (price <= 0.0D) {
                return null;
            }
            double open24h = parseDouble(row.get("open24h"));
            double high24h = parseDouble(row.get("high24h"));
            double low24h = parseDouble(row.get("low24h"));
            double vol24h = parseDouble(row.get("vol24h"));
            if (vol24h <= 0.0D) {
                vol24h = parseDouble(row.get("volCcy24h"));
            }
            long tsMs = parseLong(row.get("ts"), 0L);
            long quoteSec = tsMs > 0L ? tsMs / 1000L : now.getEpochSecond();
            return new ExternalQuote(
                    canonicalCrypto, price,
                    open24h > 0.0D ? open24h : price,
                    open24h > 0.0D ? open24h : price,
                    high24h > 0.0D ? high24h : price,
                    low24h > 0.0D ? low24h : price,
                    Math.max(0.0D, vol24h),
                    quoteSec, now.getEpochSecond(), true, "OKX",
                    FeedSymbolNormalizer.cryptoBase(canonicalCrypto));
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static List<ExternalCandle> parseOkxCandles(String json) {
        List<ExternalCandle> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!"0".equals(str(root.get("code")))) {
                return out;
            }
            JsonArray data = arr(root, "data");
            if (data == null) {
                return out;
            }
            for (JsonElement el : data) {
                if (!el.isJsonArray()) {
                    continue;
                }
                JsonArray row = el.getAsJsonArray();
                if (row.size() < 6) {
                    continue;
                }
                // OKX: [tsMs, open, high, low, close, vol, ...]
                long ts = parseLong(row.get(0), 0L) / 1000L;
                double o = parseDouble(row.get(1));
                double h = parseDouble(row.get(2));
                double l = parseDouble(row.get(3));
                double c = parseDouble(row.get(4));
                double v = parseDouble(row.get(5));
                ExternalCandle candle = new ExternalCandle(ts, o, h, l, c, Math.max(0.0D, v));
                if (candle.isValid()) {
                    out.add(candle);
                }
            }
        } catch (RuntimeException ignored) {
        }
        out.sort(Comparator.comparingLong(ExternalCandle::epochSec));
        return out;
    }

    // ------------------------------------------------------------------ 5. Gate.io (加密 24/7 行情 + K 线)

    @Nullable
    public static ExternalQuote parseGateTicker(String canonicalCrypto, String json, Instant now) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray() || root.getAsJsonArray().isEmpty()) {
                return null;
            }
            JsonObject row = root.getAsJsonArray().get(0).getAsJsonObject();
            double price = parseDouble(row.get("last"));
            if (price <= 0.0D) {
                return null;
            }
            double high24h = parseDouble(row.get("high_24h"));
            double low24h = parseDouble(row.get("low_24h"));
            double vol = parseDouble(row.get("base_volume"));
            if (vol <= 0.0D) {
                vol = parseDouble(row.get("quote_volume"));
            }
            double chgPct = parseDouble(row.get("change_percentage"));
            double prevClose = (Double.isFinite(chgPct) && chgPct > -99.0D)
                    ? price / (1.0D + chgPct / 100.0D)
                    : price;
            long nowSec = now.getEpochSecond();
            return new ExternalQuote(
                    canonicalCrypto, price,
                    prevClose > 0.0D ? prevClose : price,
                    prevClose > 0.0D ? prevClose : price,
                    high24h > 0.0D ? high24h : price,
                    low24h > 0.0D ? low24h : price,
                    Math.max(0.0D, vol),
                    nowSec, nowSec, true, "Gate",
                    FeedSymbolNormalizer.cryptoBase(canonicalCrypto));
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static List<ExternalCandle> parseGateCandles(String json) {
        List<ExternalCandle> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray()) {
                return out;
            }
            for (JsonElement el : root.getAsJsonArray()) {
                if (!el.isJsonArray()) {
                    continue;
                }
                JsonArray row = el.getAsJsonArray();
                if (row.size() < 6) {
                    continue;
                }
                // Gate.io 列序：[tsSec, quoteVol, close, high, low, open, baseVol, isClosed]
                long ts = parseLong(row.get(0), 0L);
                double c = parseDouble(row.get(2));
                double h = parseDouble(row.get(3));
                double l = parseDouble(row.get(4));
                double o = parseDouble(row.get(5));
                double v = row.size() > 6 ? parseDouble(row.get(6)) : parseDouble(row.get(1));
                ExternalCandle candle = new ExternalCandle(ts, o, h, l, c, Math.max(0.0D, v));
                if (candle.isValid()) {
                    out.add(candle);
                }
            }
        } catch (RuntimeException ignored) {
        }
        out.sort(Comparator.comparingLong(ExternalCandle::epochSec));
        return out;
    }

    // ------------------------------------------------------------------ 6. Binance Public Mirror (24/7 行情 + K 线)

    @Nullable
    public static ExternalQuote parseBinanceTicker(String canonicalCrypto, String json, Instant now) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonObject row = JsonParser.parseString(json).getAsJsonObject();
            double price = parseDouble(row.get("lastPrice"));
            if (price <= 0.0D) {
                price = parseDouble(row.get("price"));
            }
            if (price <= 0.0D) {
                return null;
            }
            double prevClose = parseDouble(row.get("prevClosePrice"));
            double open = parseDouble(row.get("openPrice"));
            double high = parseDouble(row.get("highPrice"));
            double low = parseDouble(row.get("lowPrice"));
            double vol = parseDouble(row.get("volume"));
            if (vol <= 0.0D) {
                vol = parseDouble(row.get("quoteVolume"));
            }
            long closeMs = parseLong(row.get("closeTime"), 0L);
            long quoteSec = closeMs > 0L ? closeMs / 1000L : now.getEpochSecond();
            return new ExternalQuote(
                    canonicalCrypto, price,
                    prevClose > 0.0D ? prevClose : (open > 0.0D ? open : price),
                    open > 0.0D ? open : price,
                    high > 0.0D ? high : price,
                    low > 0.0D ? low : price,
                    Math.max(0.0D, vol),
                    quoteSec, now.getEpochSecond(), true, "Binance",
                    FeedSymbolNormalizer.cryptoBase(canonicalCrypto));
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static List<ExternalCandle> parseBinanceKlines(String json) {
        List<ExternalCandle> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonArray()) {
                return out;
            }
            for (JsonElement el : root.getAsJsonArray()) {
                if (!el.isJsonArray()) {
                    continue;
                }
                JsonArray row = el.getAsJsonArray();
                if (row.size() < 6) {
                    continue;
                }
                // Binance: [openTimeMs, open, high, low, close, volume, ...]
                long ts = parseLong(row.get(0), 0L) / 1000L;
                double o = parseDouble(row.get(1));
                double h = parseDouble(row.get(2));
                double l = parseDouble(row.get(3));
                double c = parseDouble(row.get(4));
                double v = parseDouble(row.get(5));
                ExternalCandle candle = new ExternalCandle(ts, o, h, l, c, Math.max(0.0D, v));
                if (candle.isValid()) {
                    out.add(candle);
                }
            }
        } catch (RuntimeException ignored) {
        }
        out.sort(Comparator.comparingLong(ExternalCandle::epochSec));
        return out;
    }

    // ------------------------------------------------------------------ JSON helpers

    @Nullable
    private static JsonObject obj(JsonObject parent, String key) {
        JsonElement el = parent.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    @Nullable
    private static JsonArray arr(JsonObject parent, String key) {
        JsonElement el = parent.get(key);
        return el != null && el.isJsonArray() ? el.getAsJsonArray() : null;
    }

    private static String str(@Nullable JsonElement el) {
        return el == null || el.isJsonNull() ? "" : el.getAsString();
    }

    private static double parseDouble(@Nullable JsonElement el) {
        if (el == null || el.isJsonNull()) {
            return 0.0D;
        }
        try {
            return parseDouble(el.getAsString());
        } catch (RuntimeException e) {
            return 0.0D;
        }
    }

    private static double parseDouble(@Nullable String raw) {
        if (raw == null || raw.isBlank() || "-".equals(raw.trim())) {
            return 0.0D;
        }
        try {
            double v = Double.parseDouble(raw.trim());
            return Double.isFinite(v) ? v : 0.0D;
        } catch (NumberFormatException e) {
            return 0.0D;
        }
    }

    private static long parseLong(@Nullable JsonElement el, long fallback) {
        if (el == null || el.isJsonNull()) {
            return fallback;
        }
        try {
            String s = el.getAsString().trim();
            if (s.isEmpty() || "-".equals(s)) {
                return fallback;
            }
            return Long.parseLong(s);
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
