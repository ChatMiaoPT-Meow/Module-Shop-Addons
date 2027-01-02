package cn.autoforged.module_shop_stock.market.feed;

import cn.autoforged.module_shop_stock.market.PriceSource;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 外部行情代码标准化与多数据源映射工具（纯 Java，无 Minecraft 依赖）。
 *
 * <ul>
 *   <li>加密货币（{@link PriceSource#REAL_CRYPTO}）：规范格式 {@code BASE-QUOTE}（如 {@code BTC-USDT}），
 *       自动兼容 {@code BTC}、{@code BTCUSDT}、{@code BTC/USDT}、{@code BTC_USDT}。</li>
 *   <li>真实股票（{@link PriceSource#REAL_STOCK}）：规范格式为腾讯前缀风格
 *       {@code sh600519}、{@code sz000001}、{@code bj430047}、{@code hk00700}、{@code usNVDA}，
 *       自动兼容 {@code 600519.SS}、{@code 600519}、{@code 0700.HK}、{@code NVDA}、{@code US.AAPL} 等常见写法。</li>
 * </ul>
 */
public final class FeedSymbolNormalizer {
    private static final Pattern CRYPTO_CANONICAL = Pattern.compile("^[A-Z0-9]{2,12}-[A-Z0-9]{2,8}$");
    private static final Pattern CRYPTO_BARE = Pattern.compile("^[A-Z0-9]{2,12}$");
    private static final Pattern STOCK_CN = Pattern.compile("^(sh|sz|bj)\\d{6}$");
    private static final Pattern STOCK_HK = Pattern.compile("^hk\\d{5}$");
    private static final Pattern STOCK_US = Pattern.compile("^us[A-Z][A-Z0-9.\\-]{0,9}$");
    private static final Pattern DIGITS_6 = Pattern.compile("^\\d{6}$");
    private static final Pattern DIGITS_1_5 = Pattern.compile("^\\d{1,5}$");
    private static final Pattern US_TICKER = Pattern.compile("^[A-Z][A-Z0-9.\\-]{0,9}$");

    private static final List<String> KNOWN_CRYPTO_QUOTES = List.of("USDT", "USDC", "FDUSD", "USD", "BTC", "ETH");

    private FeedSymbolNormalizer() {
    }

    /** 按价格来源规范化外部代码；无效时返回空字符串。 */
    public static String normalize(PriceSource source, String raw) {
        if (source == null || !source.isRealFeed() || raw == null) {
            return "";
        }
        return switch (source) {
            case REAL_CRYPTO -> normalizeCrypto(raw);
            case REAL_STOCK -> normalizeStock(raw);
            default -> "";
        };
    }

    public static boolean isValid(PriceSource source, String externalSymbol) {
        if (source == null || !source.isRealFeed()) {
            return true;
        }
        String norm = normalize(source, externalSymbol);
        return !norm.isEmpty();
    }

    public static String normalizeCrypto(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty()) {
            return "";
        }
        s = s.replace('/', '-').replace('_', '-').replace(' ', '-');
        while (s.contains("--")) {
            s = s.replace("--", "-");
        }
        if (CRYPTO_CANONICAL.matcher(s).matches()) {
            return s;
        }
        if (s.contains("-")) {
            return "";
        }
        if (!CRYPTO_BARE.matcher(s).matches()) {
            return "";
        }
        for (String quote : KNOWN_CRYPTO_QUOTES) {
            if (s.endsWith(quote) && s.length() > quote.length() + 1) {
                String base = s.substring(0, s.length() - quote.length());
                String candidate = base + "-" + quote;
                if (CRYPTO_CANONICAL.matcher(candidate).matches()) {
                    return candidate;
                }
            }
        }
        // 纯币种简写（如 BTC / ETH / SOL）默认补全为 -USDT
        String candidate = s + "-USDT";
        return CRYPTO_CANONICAL.matcher(candidate).matches() ? candidate : "";
    }

    public static String normalizeStock(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return "";
        }
        String lower = s.toLowerCase(Locale.ROOT);

        // 1. 已经是标准腾讯前缀：sh600519 / sz000001 / bj430047 / hk00700 / usNVDA
        if (lower.startsWith("sh") || lower.startsWith("sz") || lower.startsWith("bj")) {
            String prefix = lower.substring(0, 2);
            String rest = s.substring(2).trim();
            boolean hasSep = rest.startsWith(".") || rest.startsWith("-") || rest.startsWith(":");
            String body = hasSep ? rest.substring(1).trim() : rest;
            if (DIGITS_6.matcher(body).matches()) {
                return prefix + body;
            }
            // 仅当后续带分隔符或以数字开头（如 sh123 / sh.12）才判定为非法 A 股代码；
            // 纯字母美股代码（如 SHOP / SHAK / BJ）继续落入后续美股分支！
            if (hasSep || (!body.isEmpty() && Character.isDigit(body.charAt(0)))) {
                return "";
            }
        }
        if (lower.startsWith("hk")) {
            String rest = s.substring(2).trim();
            boolean hasSep = rest.startsWith(".") || rest.startsWith("-") || rest.startsWith(":");
            String body = hasSep ? rest.substring(1).trim() : rest;
            if (DIGITS_1_5.matcher(body).matches()) {
                return "hk" + padLeft(body, 5);
            }
            if (hasSep || (!body.isEmpty() && Character.isDigit(body.charAt(0)))) {
                return "";
            }
        }
        if (s.length() > 2 && (s.startsWith("us")
                || lower.startsWith("us.") || lower.startsWith("us-") || lower.startsWith("us:"))) {
            String body = s.substring(2);
            if (body.startsWith(".") || body.startsWith("-") || body.startsWith(":")) {
                body = body.substring(1);
            }
            body = stripUsExchangeSuffix(body.toUpperCase(Locale.ROOT));
            if (US_TICKER.matcher(body).matches()) {
                return "us" + body;
            }
            return "";
        }

        // 2. 带交易所后缀：600519.SH / 600519.SS / 000001.SZ / 0700.HK / NVDA.US / NVDA.OQ / NVDA.N
        String upper = s.toUpperCase(Locale.ROOT);
        int dot = upper.lastIndexOf('.');
        if (dot > 0 && dot < upper.length() - 1) {
            String head = upper.substring(0, dot);
            String suffix = upper.substring(dot + 1);
            switch (suffix) {
                case "SH", "SS" -> {
                    return DIGITS_6.matcher(head).matches() ? "sh" + head : "";
                }
                case "SZ" -> {
                    return DIGITS_6.matcher(head).matches() ? "sz" + head : "";
                }
                case "BJ" -> {
                    return DIGITS_6.matcher(head).matches() ? "bj" + head : "";
                }
                case "HK" -> {
                    return DIGITS_1_5.matcher(head).matches() ? "hk" + padLeft(head, 5) : "";
                }
                case "US", "OQ", "N", "AM", "NYSE", "NASDAQ" -> {
                    return US_TICKER.matcher(head).matches() ? "us" + head : "";
                }
                default -> {
                    // 如 BRK.B 属于美股代码自身含点
                }
            }
        }

        // 3. 裸 6 位数字：按中国 A 股号段自动推导 sh / sz / bj
        if (DIGITS_6.matcher(upper).matches()) {
            if (upper.startsWith("6") || upper.startsWith("5")) {
                return "sh" + upper;
            }
            if (upper.startsWith("0") || upper.startsWith("3") || upper.startsWith("1")) {
                return "sz" + upper;
            }
            if (upper.startsWith("4") || upper.startsWith("8") || upper.startsWith("9")) {
                return "bj" + upper;
            }
            return "";
        }

        // 4. 裸纯字母美股 ticker（如 NVDA / AAPL / TSLA / BRK.B）
        if (US_TICKER.matcher(upper).matches()) {
            return "us" + upper;
        }
        return "";
    }

    private static String stripUsExchangeSuffix(String body) {
        if (body.endsWith(".OQ") || body.endsWith(".US") || body.endsWith(".AM")) {
            return body.substring(0, body.length() - 3);
        }
        if (body.endsWith(".N")) {
            return body.substring(0, body.length() - 2);
        }
        return body;
    }

    private static String padLeft(String digits, int width) {
        if (digits.length() >= width) {
            return digits;
        }
        return "0".repeat(width - digits.length()) + digits;
    }

    public static boolean isCanonicalStock(String sym) {
        return sym != null && (STOCK_CN.matcher(sym).matches()
                || STOCK_HK.matcher(sym).matches()
                || STOCK_US.matcher(sym).matches());
    }

    public static boolean isCanonicalCrypto(String sym) {
        return sym != null && CRYPTO_CANONICAL.matcher(sym).matches();
    }

    /** 加密货币 -> OKX instId（如 BTC-USDT）。 */
    public static String toOkxInstId(String canonicalCrypto) {
        return canonicalCrypto;
    }

    /** 加密货币 -> Gate.io currency_pair（如 BTC_USDT）。 */
    public static String toGatePair(String canonicalCrypto) {
        return canonicalCrypto.replace('-', '_');
    }

    /** 加密货币 -> Binance symbol（如 BTCUSDT）。 */
    public static String toBinanceSymbol(String canonicalCrypto) {
        return canonicalCrypto.replace("-", "");
    }

    /** 股票 -> 腾讯行情代码（如 sh600519 / hk00700 / usNVDA）。 */
    public static String toTencentSymbol(String canonicalStock) {
        return canonicalStock;
    }

    /** 股票 -> Yahoo Finance v8 代码（如 600519.SS / 000001.SZ / 0700.HK / NVDA / BRK-B）。 */
    public static String toYahooSymbol(String canonicalStock) {
        if (canonicalStock == null || canonicalStock.length() < 3) {
            return "";
        }
        String prefix = canonicalStock.substring(0, 2);
        String body = canonicalStock.substring(2);
        return switch (prefix) {
            case "sh" -> body + ".SS";
            case "sz" -> body + ".SZ";
            case "bj" -> body + ".BJ";
            case "hk" -> {
                String stripped = body.replaceFirst("^0+", "");
                if (stripped.isEmpty()) {
                    stripped = "0";
                }
                yield (stripped.length() < 4 ? padLeft(stripped, 4) : stripped) + ".HK";
            }
            case "us" -> body.replace('.', '-');
            default -> "";
        };
    }

    /** 股票 -> 东方财富 secid（优先用于 A 股与港股：1.600519 / 0.000001 / 116.00700；美股返回 105.<SYM>）。 */
    public static String toEastmoneySecId(String canonicalStock) {
        if (canonicalStock == null || canonicalStock.length() < 3) {
            return "";
        }
        String prefix = canonicalStock.substring(0, 2);
        String body = canonicalStock.substring(2);
        return switch (prefix) {
            case "sh" -> "1." + body;
            case "sz", "bj" -> "0." + body;
            case "hk" -> "116." + body;
            case "us" -> "105." + body;
            default -> "";
        };
    }
}
