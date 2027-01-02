package cn.autoforged.module_shop_stock.market.feed;

import cn.autoforged.module_shop_stock.market.PriceSource;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * 基于 JDK 21 内置 {@link HttpClient} 的零第三方依赖实时行情客户端（严格仅限服务端后台线程调用）。
 *
 * <ul>
 *   <li>真实股市（{@link PriceSource#REAL_STOCK}）：腾讯财经批量直连主源 + Yahoo Finance v8 / 东方财富故障切换。</li>
 *   <li>区块链加密（{@link PriceSource#REAL_CRYPTO}）：OKX → Gate.io → Binance 公共镜像自动故障切换。</li>
 *   <li>支持显式 connect/read 超时、可选 HTTP 代理与自定义中继 Relay URL。</li>
 * </ul>
 */
public final class FeedHttpClient {
    private static final String USER_AGENT =
            "Mozilla/5.0 (compatible; ModuleShopStock/2.6; +https://github.com/NoWordz/Module-Shop-Addons)";
    private static final Charset GB18030 = resolveGbCharset();
    private static final int TENCENT_BATCH_SIZE = 40;

    public record HttpSettings(int timeoutMs, String httpProxy, String relayBaseUrl) {
        public HttpSettings {
            timeoutMs = Math.max(1000, Math.min(15_000, timeoutMs));
            httpProxy = httpProxy == null ? "" : httpProxy.trim();
            relayBaseUrl = relayBaseUrl == null ? "" : relayBaseUrl.trim();
        }
    }

    public record FetchResult(@Nullable ExternalQuote quote, String error) {
        public boolean ok() {
            return this.quote != null && this.quote.isValid();
        }
    }

    private volatile HttpSettings cachedSettings;
    private volatile HttpClient cachedClient;

    private static Charset resolveGbCharset() {
        try {
            return Charset.forName("GB18030");
        } catch (UnsupportedCharsetException e) {
            try {
                return Charset.forName("GBK");
            } catch (UnsupportedCharsetException ignored) {
                return StandardCharsets.UTF_8;
            }
        }
    }

    private HttpClient clientFor(HttpSettings settings) {
        HttpClient existing = this.cachedClient;
        if (existing != null && settings.equals(this.cachedSettings)) {
            return existing;
        }
        synchronized (this) {
            if (this.cachedClient != null && settings.equals(this.cachedSettings)) {
                return this.cachedClient;
            }
            HttpClient.Builder builder = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(settings.timeoutMs()))
                    .followRedirects(HttpClient.Redirect.NORMAL);
            InetSocketAddress proxy = parseProxyAddress(settings.httpProxy());
            if (proxy != null) {
                builder.proxy(ProxySelector.of(proxy));
            }
            this.cachedClient = builder.build();
            this.cachedSettings = settings;
            return this.cachedClient;
        }
    }

    @Nullable
    public static InetSocketAddress parseProxyAddress(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        if (text.startsWith("http://")) {
            text = text.substring("http://".length());
        } else if (text.startsWith("https://")) {
            text = text.substring("https://".length());
        }
        int slash = text.indexOf('/');
        if (slash >= 0) {
            text = text.substring(0, slash);
        }
        int colon = text.lastIndexOf(':');
        if (colon <= 0 || colon >= text.length() - 1) {
            return null;
        }
        String host = text.substring(0, colon).trim();
        if (host.isEmpty()) {
            return null;
        }
        try {
            int port = Integer.parseInt(text.substring(colon + 1).trim());
            if (port <= 0 || port > 65535) {
                return null;
            }
            return InetSocketAddress.createUnresolved(host, port);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 若服主配置了中继服务（如 Cloudflare Worker / 自建反代），自动改写目标 URL。 */
    public static String rewriteUrl(String targetUrl, String relayBaseUrl) {
        if (relayBaseUrl == null || relayBaseUrl.isBlank()) {
            return targetUrl;
        }
        String encoded = URLEncoder.encode(targetUrl, StandardCharsets.UTF_8);
        if (relayBaseUrl.contains("{url}")) {
            return relayBaseUrl.replace("{url}", encoded);
        }
        String sep = relayBaseUrl.contains("?") ? "&url=" : "?url=";
        return relayBaseUrl + sep + encoded;
    }

    private byte[] getBytes(String targetUrl, HttpSettings settings, @Nullable String referer)
            throws IOException, InterruptedException {
        String resolvedUrl = rewriteUrl(targetUrl, settings.relayBaseUrl());
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(resolvedUrl))
                .timeout(Duration.ofMillis(settings.timeoutMs()))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "*/*")
                .GET();
        if (referer != null && !referer.isEmpty()) {
            req.header("Referer", referer);
        }
        HttpResponse<byte[]> resp = clientFor(settings).send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IOException("HTTP " + resp.statusCode());
        }
        return resp.body();
    }

    private String getUtf8(String targetUrl, HttpSettings settings, @Nullable String referer)
            throws IOException, InterruptedException {
        return new String(getBytes(targetUrl, settings, referer), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ 批量股票查询（腾讯主源）

    /** 一次 HTTP 批量拉取多个腾讯财经股票代码（A 股 / 港股 / 美股）。 */
    public Map<String, ExternalQuote> fetchTencentBatch(List<String> canonicalStocks, HttpSettings settings,
            Instant now) {
        Map<String, ExternalQuote> out = new LinkedHashMap<>();
        if (canonicalStocks == null || canonicalStocks.isEmpty()) {
            return out;
        }
        for (int offset = 0; offset < canonicalStocks.size(); offset += TENCENT_BATCH_SIZE) {
            int end = Math.min(canonicalStocks.size(), offset + TENCENT_BATCH_SIZE);
            List<String> slice = canonicalStocks.subList(offset, end);
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < slice.size(); i++) {
                if (i > 0) {
                    joined.append(',');
                }
                joined.append(FeedSymbolNormalizer.toTencentSymbol(slice.get(i)));
            }
            String url = "https://qt.gtimg.cn/q=" + joined;
            try {
                byte[] raw = getBytes(url, settings, "https://gu.qq.com/");
                String text = new String(raw, GB18030);
                out.putAll(FeedParsers.parseTencentQuotes(text, now));
            } catch (Exception ignored) {
                // 批次失败时由调用方逐标的走 Yahoo / Eastmoney 故障切换
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 单标的实时报价（含故障切换）

    public FetchResult fetchQuote(PriceSource source, String canonicalExternalSymbol, String providerOverride,
            HttpSettings settings, Instant now) {
        if (source == PriceSource.REAL_STOCK) {
            return fetchStockQuote(canonicalExternalSymbol, providerOverride, settings, now);
        }
        if (source == PriceSource.REAL_CRYPTO) {
            return fetchCryptoQuote(canonicalExternalSymbol, providerOverride, settings, now);
        }
        return new FetchResult(null, "not real feed");
    }

    public FetchResult fetchStockQuote(String canonicalStock, String providerOverride,
            HttpSettings settings, Instant now) {
        List<String> order = stockProviderOrder(providerOverride, true);
        return fetchStockWithProviders(canonicalStock, order, settings, now);
    }

    public FetchResult fetchStockFallbackOnly(String canonicalStock, String providerOverride,
            HttpSettings settings, Instant now) {
        List<String> order = stockProviderOrder(providerOverride, false);
        return fetchStockWithProviders(canonicalStock, order, settings, now);
    }

    private FetchResult fetchStockWithProviders(String canonicalStock, List<String> order,
            HttpSettings settings, Instant now) {
        String lastErr = "no provider";
        for (String provider : order) {
            try {
                ExternalQuote quote = switch (provider) {
                    case "tencent" -> fetchSingleTencent(canonicalStock, settings, now);
                    case "yahoo" -> fetchYahooQuote(canonicalStock, settings, now);
                    case "eastmoney" -> fetchEastmoneyQuote(canonicalStock, settings, now);
                    default -> null;
                };
                if (quote != null && quote.isValid()) {
                    return new FetchResult(quote, "");
                }
                lastErr = provider + ": empty quote";
            } catch (Exception e) {
                lastErr = provider + ": " + conciseError(e);
            }
        }
        return new FetchResult(null, lastErr);
    }

    public FetchResult fetchCryptoQuote(String canonicalCrypto, String providerOverride,
            HttpSettings settings, Instant now) {
        List<String> order = cryptoProviderOrder(providerOverride);
        String lastErr = "no provider";
        for (String provider : order) {
            try {
                ExternalQuote quote = switch (provider) {
                    case "okx" -> fetchOkxTicker(canonicalCrypto, settings, now);
                    case "gate" -> fetchGateTicker(canonicalCrypto, settings, now);
                    case "binance" -> fetchBinanceTicker(canonicalCrypto, settings, now);
                    default -> null;
                };
                if (quote != null && quote.isValid()) {
                    return new FetchResult(quote, "");
                }
                lastErr = provider + ": empty quote";
            } catch (Exception e) {
                lastErr = provider + ": " + conciseError(e);
            }
        }
        return new FetchResult(null, lastErr);
    }

    // ------------------------------------------------------------------ 历史 K 线回填

    public List<ExternalCandle> fetchHistoryCandles(PriceSource source, String canonicalExternalSymbol,
            String providerOverride, HttpSettings settings) {
        if (source == PriceSource.REAL_CRYPTO) {
            for (String provider : cryptoProviderOrder(providerOverride)) {
                try {
                    List<ExternalCandle> candles = switch (provider) {
                        case "okx" -> fetchOkxCandles(canonicalExternalSymbol, settings);
                        case "gate" -> fetchGateCandles(canonicalExternalSymbol, settings);
                        case "binance" -> fetchBinanceKlines(canonicalExternalSymbol, settings);
                        default -> List.of();
                    };
                    if (!candles.isEmpty()) {
                        return candles;
                    }
                } catch (Exception ignored) {
                }
            }
            return List.of();
        }
        if (source == PriceSource.REAL_STOCK) {
            // 优先 Yahoo 1m/5m（覆盖美股/港股/A 股），其次东财分钟线（A/港），最后腾讯日 K
            try {
                List<ExternalCandle> y1m = fetchYahooCandles(canonicalExternalSymbol, "1d", "1m", settings);
                if (y1m.size() >= 10) {
                    return y1m;
                }
                List<ExternalCandle> y5m = fetchYahooCandles(canonicalExternalSymbol, "5d", "5m", settings);
                if (!y5m.isEmpty()) {
                    return y5m;
                }
            } catch (Exception ignored) {
            }
            if (!canonicalExternalSymbol.startsWith("us")) {
                try {
                    List<ExternalCandle> em = fetchEastmoneyKlines(canonicalExternalSymbol, settings);
                    if (!em.isEmpty()) {
                        return em;
                    }
                } catch (Exception ignored) {
                }
            }
            try {
                return fetchTencentDailyKlines(canonicalExternalSymbol, settings);
            } catch (Exception ignored) {
                return List.of();
            }
        }
        return List.of();
    }

    // ------------------------------------------------------------------ 各数据源具体 HTTP 请求

    @Nullable
    private ExternalQuote fetchSingleTencent(String canonicalStock, HttpSettings settings, Instant now)
            throws IOException, InterruptedException {
        String url = "https://qt.gtimg.cn/q=" + FeedSymbolNormalizer.toTencentSymbol(canonicalStock);
        String text = new String(getBytes(url, settings, "https://gu.qq.com/"), GB18030);
        return FeedParsers.parseTencentQuotes(text, now).get(canonicalStock);
    }

    @Nullable
    private ExternalQuote fetchYahooQuote(String canonicalStock, HttpSettings settings, Instant now)
            throws IOException, InterruptedException {
        String yahooSym = FeedSymbolNormalizer.toYahooSymbol(canonicalStock);
        if (yahooSym.isEmpty()) {
            return null;
        }
        String encoded = URLEncoder.encode(yahooSym, StandardCharsets.UTF_8);
        IOException last = null;
        for (String host : new String[]{"query1.finance.yahoo.com", "query2.finance.yahoo.com"}) {
            try {
                String url = "https://" + host + "/v8/finance/chart/" + encoded + "?range=1d&interval=5m";
                String json = getUtf8(url, settings, null);
                ExternalQuote q = FeedParsers.parseYahooQuote(canonicalStock, json, now);
                if (q != null) {
                    return q;
                }
            } catch (IOException e) {
                last = e;
            }
        }
        if (last != null) {
            throw last;
        }
        return null;
    }

    private List<ExternalCandle> fetchYahooCandles(String canonicalStock, String range, String interval,
            HttpSettings settings) throws IOException, InterruptedException {
        String yahooSym = FeedSymbolNormalizer.toYahooSymbol(canonicalStock);
        if (yahooSym.isEmpty()) {
            return List.of();
        }
        String encoded = URLEncoder.encode(yahooSym, StandardCharsets.UTF_8);
        for (String host : new String[]{"query1.finance.yahoo.com", "query2.finance.yahoo.com"}) {
            try {
                String url = "https://" + host + "/v8/finance/chart/" + encoded
                        + "?range=" + range + "&interval=" + interval;
                String json = getUtf8(url, settings, null);
                List<ExternalCandle> candles = FeedParsers.parseYahooCandles(json);
                if (!candles.isEmpty()) {
                    return candles;
                }
            } catch (IOException ignored) {
            }
        }
        return List.of();
    }

    @Nullable
    private ExternalQuote fetchEastmoneyQuote(String canonicalStock, HttpSettings settings, Instant now)
            throws IOException, InterruptedException {
        String secid = FeedSymbolNormalizer.toEastmoneySecId(canonicalStock);
        if (secid.isEmpty()) {
            return null;
        }
        String url = "https://push2.eastmoney.com/api/qt/stock/get?secid=" + secid
                + "&fields=f43,f44,f45,f46,f47,f57,f58,f59,f60,f170,f292";
        String json = getUtf8(url, settings, "https://quote.eastmoney.com/");
        return FeedParsers.parseEastmoneyQuote(canonicalStock, json, now);
    }

    private List<ExternalCandle> fetchEastmoneyKlines(String canonicalStock, HttpSettings settings)
            throws IOException, InterruptedException {
        String secid = FeedSymbolNormalizer.toEastmoneySecId(canonicalStock);
        if (secid.isEmpty()) {
            return List.of();
        }
        String url = "https://push2his.eastmoney.com/api/qt/stock/kline/get?secid=" + secid
                + "&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56&klt=1&fqt=0&lmt=120&end=20500101";
        String json = getUtf8(url, settings, "https://quote.eastmoney.com/");
        return FeedParsers.parseEastmoneyKlines(canonicalStock, json);
    }

    private List<ExternalCandle> fetchTencentDailyKlines(String canonicalStock, HttpSettings settings)
            throws IOException, InterruptedException {
        if (canonicalStock.startsWith("us")) {
            for (String suffix : new String[]{".OQ", ".N", ""}) {
                String url = "https://web.ifzq.gtimg.cn/appstock/app/usfqkline/get?param="
                        + canonicalStock + suffix + ",day,,,60,qfq";
                List<ExternalCandle> candles = FeedParsers.parseTencentDailyKlines(
                        canonicalStock, getUtf8(url, settings, "https://gu.qq.com/"));
                if (!candles.isEmpty()) {
                    return candles;
                }
            }
            return List.of();
        }
        String url = canonicalStock.startsWith("hk")
                ? "https://web.ifzq.gtimg.cn/appstock/app/hkfqkline/get?param=" + canonicalStock + ",day,,,60,qfq"
                : "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=" + canonicalStock + ",day,,,60,qfq";
        String json = getUtf8(url, settings, "https://gu.qq.com/");
        return FeedParsers.parseTencentDailyKlines(canonicalStock, json);
    }

    @Nullable
    private ExternalQuote fetchOkxTicker(String canonicalCrypto, HttpSettings settings, Instant now)
            throws IOException, InterruptedException {
        String instId = FeedSymbolNormalizer.toOkxInstId(canonicalCrypto);
        String url = "https://www.okx.com/api/v5/market/ticker?instId="
                + URLEncoder.encode(instId, StandardCharsets.UTF_8);
        return FeedParsers.parseOkxTicker(canonicalCrypto, getUtf8(url, settings, null), now);
    }

    private List<ExternalCandle> fetchOkxCandles(String canonicalCrypto, HttpSettings settings)
            throws IOException, InterruptedException {
        String instId = FeedSymbolNormalizer.toOkxInstId(canonicalCrypto);
        String url = "https://www.okx.com/api/v5/market/candles?instId="
                + URLEncoder.encode(instId, StandardCharsets.UTF_8) + "&bar=1m&limit=120";
        return FeedParsers.parseOkxCandles(getUtf8(url, settings, null));
    }

    @Nullable
    private ExternalQuote fetchGateTicker(String canonicalCrypto, HttpSettings settings, Instant now)
            throws IOException, InterruptedException {
        String pair = FeedSymbolNormalizer.toGatePair(canonicalCrypto);
        String url = "https://api.gateio.ws/api/v4/spot/tickers?currency_pair="
                + URLEncoder.encode(pair, StandardCharsets.UTF_8);
        return FeedParsers.parseGateTicker(canonicalCrypto, getUtf8(url, settings, null), now);
    }

    private List<ExternalCandle> fetchGateCandles(String canonicalCrypto, HttpSettings settings)
            throws IOException, InterruptedException {
        String pair = FeedSymbolNormalizer.toGatePair(canonicalCrypto);
        String url = "https://api.gateio.ws/api/v4/spot/candlesticks?currency_pair="
                + URLEncoder.encode(pair, StandardCharsets.UTF_8) + "&interval=1m&limit=120";
        return FeedParsers.parseGateCandles(getUtf8(url, settings, null));
    }

    @Nullable
    private ExternalQuote fetchBinanceTicker(String canonicalCrypto, HttpSettings settings, Instant now)
            throws IOException, InterruptedException {
        String sym = FeedSymbolNormalizer.toBinanceSymbol(canonicalCrypto);
        String encoded = URLEncoder.encode(sym, StandardCharsets.UTF_8);
        try {
            String url = "https://data-api.binance.vision/api/v3/ticker/24hr?symbol=" + encoded;
            ExternalQuote q = FeedParsers.parseBinanceTicker(canonicalCrypto, getUtf8(url, settings, null), now);
            if (q != null) {
                return q;
            }
        } catch (IOException ignored) {
        }
        String fallbackUrl = "https://data-api.binance.vision/api/v3/ticker/price?symbol=" + encoded;
        return FeedParsers.parseBinanceTicker(canonicalCrypto, getUtf8(fallbackUrl, settings, null), now);
    }

    private List<ExternalCandle> fetchBinanceKlines(String canonicalCrypto, HttpSettings settings)
            throws IOException, InterruptedException {
        String sym = FeedSymbolNormalizer.toBinanceSymbol(canonicalCrypto);
        String url = "https://data-api.binance.vision/api/v3/klines?symbol="
                + URLEncoder.encode(sym, StandardCharsets.UTF_8) + "&interval=1m&limit=120";
        return FeedParsers.parseBinanceKlines(getUtf8(url, settings, null));
    }

    // ------------------------------------------------------------------ 故障切换排序

    static List<String> stockProviderOrder(String providerOverride, boolean includeTencent) {
        String pref = providerOverride == null ? "auto" : providerOverride.trim().toLowerCase(Locale.ROOT);
        List<String> list = new ArrayList<>(3);
        if ("yahoo".equals(pref)) {
            list.add("yahoo");
            if (includeTencent) {
                list.add("tencent");
            }
            list.add("eastmoney");
        } else if ("eastmoney".equals(pref)) {
            list.add("eastmoney");
            if (includeTencent) {
                list.add("tencent");
            }
            list.add("yahoo");
        } else {
            if (includeTencent) {
                list.add("tencent");
            }
            list.add("yahoo");
            list.add("eastmoney");
        }
        return list;
    }

    static List<String> cryptoProviderOrder(String providerOverride) {
        String pref = providerOverride == null ? "auto" : providerOverride.trim().toLowerCase(Locale.ROOT);
        return switch (pref) {
            case "gate", "gateio", "gate.io" -> List.of("gate", "okx", "binance");
            case "binance" -> List.of("binance", "okx", "gate");
            default -> List.of("okx", "gate", "binance");
        };
    }

    private static String conciseError(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.isBlank()) {
            return e.getClass().getSimpleName();
        }
        return msg.length() > 64 ? msg.substring(0, 64) : msg;
    }
}
