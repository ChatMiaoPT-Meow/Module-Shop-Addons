package cn.autoforged.module_shop_stock.market;

import java.math.BigInteger;
import java.util.Locale;

/**
 * v3.0 高精度定点价格与碎股经济数学工具（纯 Java，无 Minecraft 依赖）。
 *
 * <ul>
 *   <li>价格定点倍率：{@link #PRICE_SCALE} = {@code 10_000L}（{@code 1.0000} 星币 = {@code 10_000L}，{@code 57.47} = {@code 574_700L}，{@code 0.3245} = {@code 3_245L}）。</li>
 *   <li>股数定点倍率：{@link #QTY_SCALE} = {@code 10_000L}（{@code 1.0000} 股 = {@code 10_000L}，最小 {@code 0.0001} 股 = {@code 1L}）。</li>
 *   <li>防刷币严格取整规则：
 *       买入/开空/平空等玩家<b>付币</b>方向永远<b>向上取整（ceil，至少 1 币）</b>；
 *       卖出/估值等玩家<b>收币</b>方向永远<b>向下取整（floor，不足 1 币拒绝交易）</b>；
 *       全程使用 {@link BigInteger} 杜绝 64 位乘法溢出。</li>
 * </ul>
 */
public final class PriceMath {
    public static final long PRICE_SCALE = 10_000L;
    public static final long QTY_SCALE = 10_000L;
    public static final long UNIT_DIVISOR = PRICE_SCALE * QTY_SCALE; // 100_000_000L
    /** 最高支持单价：10 亿星币 / 股（10_000_000_000_000 micro）。 */
    public static final long MAX_PRICE_MICRO = 10_000_000_000_000L;
    /** 最高支持单笔/单仓股数：1 亿股（1_000_000_000_000 micro）。 */
    public static final long MAX_QTY_MICRO = 1_000_000_000_000L;

    private static final BigInteger BIG_PRICE_SCALE = BigInteger.valueOf(PRICE_SCALE);
    private static final BigInteger BIG_QTY_SCALE = BigInteger.valueOf(QTY_SCALE);
    private static final BigInteger BIG_UNIT_DIVISOR = BigInteger.valueOf(UNIT_DIVISOR);
    private static final BigInteger BIG_UNIT_DIVISOR_M1 = BigInteger.valueOf(UNIT_DIVISOR - 1L);
    private static final BigInteger BIG_BPS = BigInteger.valueOf(10_000L);
    private static final BigInteger BIG_BPS_M1 = BigInteger.valueOf(9_999L);
    private static final BigInteger BIG_MAX_SAFE_COINS = BigInteger.valueOf(Long.MAX_VALUE / 2L);

    private PriceMath() {
    }

    /** 浮点真实价格 -> 定点 priceMicro，安全夹紧至 [1, MAX_PRICE_MICRO]。 */
    public static long fromDouble(double realPrice) {
        if (!Double.isFinite(realPrice) || realPrice <= 0.0D) {
            return 1L;
        }
        double scaled = realPrice * PRICE_SCALE;
        if (!Double.isFinite(scaled) || scaled <= 1.0D) {
            return 1L;
        }
        if (scaled >= MAX_PRICE_MICRO) {
            return MAX_PRICE_MICRO;
        }
        return Math.max(1L, Math.round(scaled));
    }

    /** 定点 priceMicro -> 浮点真实价格。 */
    public static double toDouble(long priceMicro) {
        return priceMicro / (double) PRICE_SCALE;
    }

    /** v2.x 旧整数星币价格 -> v3.0 定点 priceMicro（× 10_000）。 */
    public static long fromLegacyPrice(long legacyIntPrice) {
        if (legacyIntPrice <= 0L) {
            return PRICE_SCALE;
        }
        if (legacyIntPrice >= MAX_PRICE_MICRO / PRICE_SCALE) {
            return MAX_PRICE_MICRO;
        }
        return legacyIntPrice * PRICE_SCALE;
    }

    /** 浮点股数 -> 定点 qtyMicro，安全夹紧至 [0, MAX_QTY_MICRO]。 */
    public static long qtyFromDouble(double shares) {
        if (!Double.isFinite(shares) || shares <= 0.0D) {
            return 0L;
        }
        double scaled = shares * QTY_SCALE;
        if (!Double.isFinite(scaled) || scaled <= 0.0D) {
            return 0L;
        }
        if (scaled >= MAX_QTY_MICRO) {
            return MAX_QTY_MICRO;
        }
        return Math.max(0L, Math.round(scaled));
    }

    /** 定点 qtyMicro -> 浮点股数。 */
    public static double qtyToDouble(long qtyMicro) {
        return qtyMicro / (double) QTY_SCALE;
    }

    /** v2.x 旧整数股数 -> v3.0 定点 qtyMicro（× 10_000）。 */
    public static long fromLegacyQty(long legacyIntQty) {
        if (legacyIntQty <= 0L) {
            return 0L;
        }
        if (legacyIntQty >= MAX_QTY_MICRO / QTY_SCALE) {
            return MAX_QTY_MICRO;
        }
        return legacyIntQty * QTY_SCALE;
    }

    /**
     * 玩家付币方向（买多 / 开空保证金 / 平空买回）所需整数星币：严格<b>向上取整（ceil）</b>且至少 {@code 1} 币。
     * 参数非法或结果溢出时返回 {@code -1L}。
     */
    public static long buyCoinsCeil(long priceMicro, long qtyMicro) {
        if (priceMicro <= 0L || qtyMicro <= 0L) {
            return -1L;
        }
        BigInteger prod = BigInteger.valueOf(priceMicro).multiply(BigInteger.valueOf(qtyMicro));
        BigInteger ceil = prod.add(BIG_UNIT_DIVISOR_M1).divide(BIG_UNIT_DIVISOR);
        if (ceil.compareTo(BIG_MAX_SAFE_COINS) > 0) {
            return -1L;
        }
        return Math.max(1L, ceil.longValue());
    }

    /**
     * 玩家收币方向（平多卖出 / 持仓估值 / 强平清算）所得整数星币：严格<b>向下取整（floor）</b>。
     * 参数非正时返回 {@code 0L}；结果溢出时返回 {@code -1L}。
     */
    public static long sellCoinsFloor(long priceMicro, long qtyMicro) {
        if (priceMicro <= 0L || qtyMicro <= 0L) {
            return 0L;
        }
        BigInteger prod = BigInteger.valueOf(priceMicro).multiply(BigInteger.valueOf(qtyMicro));
        BigInteger floor = prod.divide(BIG_UNIT_DIVISOR);
        if (floor.compareTo(BIG_MAX_SAFE_COINS) > 0) {
            return -1L;
        }
        return Math.max(0L, floor.longValue());
    }

    /** 纯 Java 手续费计算（与 {@code StockMarketConfig.fee} 严格一致，供服务端与客户端预览共用）。 */
    public static long fee(long totalCoins, int feeBps, long minFee) {
        if (feeBps <= 0 || totalCoins <= 0L) {
            return 0L;
        }
        BigInteger raw = BigInteger.valueOf(totalCoins)
                .multiply(BigInteger.valueOf(feeBps))
                .add(BIG_BPS_M1)
                .divide(BIG_BPS);
        long rawLong = raw.compareTo(BIG_MAX_SAFE_COINS) > 0 ? Long.MAX_VALUE / 2L : raw.longValue();
        long feeVal = Math.max(Math.max(0L, minFee), rawLong);
        return Math.min(feeVal, Math.max(0L, totalCoins - 1L));
    }

    /**
     * 按星币预算计算最大可买/可开空碎股数（{@code qtyMicro}），严格保证：
     * {@code buyCoinsCeil(priceMicro, qty) + fee(buyCoinsCeil(priceMicro, qty)) <= budgetCoins}。
     * 若预算不足买入最小单位 {@code 0.0001} 股，返回 {@code 0L}。
     */
    public static long maxQtyForBudget(long budgetCoins, long priceMicro, int feeBps, long minFee) {
        if (budgetCoins <= 0L || priceMicro <= 0L) {
            return 0L;
        }
        // 二分求最大整数名义成交额 n，满足 n + fee(n) <= budgetCoins
        long lo = 0L;
        long hi = budgetCoins;
        while (lo < hi) {
            long mid = lo + ((hi - lo + 1L) >>> 1);
            long f = fee(mid, feeBps, minFee);
            if (mid <= budgetCoins - f) {
                lo = mid;
            } else {
                hi = mid - 1L;
            }
        }
        long maxNotional = lo;
        if (maxNotional <= 0L) {
            return 0L;
        }
        // buyCoinsCeil(priceMicro, q) <= maxNotional  <=>  priceMicro * q <= maxNotional * UNIT_DIVISOR
        BigInteger qBig = BigInteger.valueOf(maxNotional)
                .multiply(BIG_UNIT_DIVISOR)
                .divide(BigInteger.valueOf(priceMicro));
        long qty = qBig.compareTo(BigInteger.valueOf(MAX_QTY_MICRO)) > 0
                ? MAX_QTY_MICRO : qBig.longValue();
        while (qty > 0L) {
            long cost = buyCoinsCeil(priceMicro, qty);
            if (cost > 0L && cost + fee(cost, feeBps, minFee) <= budgetCoins) {
                break;
            }
            qty--;
        }
        return Math.max(0L, qty);
    }

    /** 按目标卖出金额折算建议卖出碎股数（{@code qtyMicro}），夹紧至 {@code [0, maxAvailableQtyMicro]}。 */
    public static long qtyForSellAmount(long targetCoins, long priceMicro, long maxAvailableQtyMicro) {
        if (targetCoins <= 0L || priceMicro <= 0L || maxAvailableQtyMicro <= 0L) {
            return 0L;
        }
        BigInteger qBig = BigInteger.valueOf(targetCoins)
                .multiply(BIG_UNIT_DIVISOR)
                .add(BigInteger.valueOf(priceMicro - 1L))
                .divide(BigInteger.valueOf(priceMicro));
        if (qBig.compareTo(BigInteger.valueOf(maxAvailableQtyMicro)) >= 0) {
            return maxAvailableQtyMicro;
        }
        return Math.max(1L, qBig.longValue());
    }

    /** 由总成本（整数星币）与持仓股数（{@code qtyMicro}）计算均价（{@code priceMicro}）。 */
    public static long averagePriceMicro(long totalCoins, long qtyMicro) {
        if (totalCoins <= 0L || qtyMicro <= 0L) {
            return 0L;
        }
        BigInteger avg = BigInteger.valueOf(totalCoins)
                .multiply(BIG_UNIT_DIVISOR)
                .divide(BigInteger.valueOf(qtyMicro));
        if (avg.compareTo(BigInteger.valueOf(MAX_PRICE_MICRO)) > 0) {
            return MAX_PRICE_MICRO;
        }
        return Math.max(1L, avg.longValue());
    }

    /** 根据价格量级返回写实订单簿档位最小跳动步长（{@code priceMicro}）。 */
    public static long adaptiveTickMicro(long priceMicro) {
        long p = Math.max(1L, priceMicro);
        if (p >= 100_000_000L) { // >= 10,000.00 -> 1.00
            return 10_000L;
        }
        if (p >= 10_000_000L) { // >= 1,000.00 -> 0.50
            return 5_000L;
        }
        if (p >= 1_000_000L) { // >= 100.00 -> 0.05
            return 500L;
        }
        if (p >= 100_000L) { // >= 10.00 -> 0.01
            return 100L;
        }
        if (p >= 10_000L) { // >= 1.00 -> 0.005
            return 50L;
        }
        return 1L; // < 1.00 -> 0.0001
    }

    /** 把价格对齐到指定 tick 步长（向下取整，用于买盘）。 */
    public static long alignDown(long priceMicro, long tickMicro) {
        long tick = Math.max(1L, tickMicro);
        return Math.max(1L, (priceMicro / tick) * tick);
    }

    /** 把价格对齐到指定 tick 步长（向上取整，用于卖盘）。 */
    public static long alignUp(long priceMicro, long tickMicro) {
        long tick = Math.max(1L, tickMicro);
        long aligned = ((priceMicro + tick - 1L) / tick) * tick;
        return Math.min(MAX_PRICE_MICRO, Math.max(1L, aligned));
    }

    /** 智能格式化定点价格（>=1000 两位带千分位；>=1 两位；<1 四位）。 */
    public static String formatPrice(long priceMicro) {
        if (priceMicro <= 0L) {
            return "0.00";
        }
        double value = toDouble(priceMicro);
        if (value >= 1000.0D) {
            return String.format(Locale.ROOT, "%,.2f", value);
        }
        if (value >= 1.0D) {
            return String.format(Locale.ROOT, "%.2f", value);
        }
        return String.format(Locale.ROOT, "%.4f", value);
    }

    /** 格式化碎股数量（自动剔除尾随 0，如 0.0025 / 0.5 / 2 / 100）。 */
    public static String formatQty(long qtyMicro) {
        if (qtyMicro == 0L) {
            return "0";
        }
        boolean neg = qtyMicro < 0L;
        long abs = neg ? -qtyMicro : qtyMicro;
        long whole = abs / QTY_SCALE;
        long frac = abs % QTY_SCALE;
        String prefix = neg ? "-" : "";
        if (frac == 0L) {
            return prefix + whole;
        }
        String fracStr = String.format(Locale.ROOT, "%04d", frac);
        int end = fracStr.length();
        while (end > 0 && fracStr.charAt(end - 1) == '0') {
            end--;
        }
        return prefix + whole + "." + fracStr.substring(0, end);
    }

    /** 解析用户输入的小数价格字符串为 priceMicro；非法或 <=0 返回 -1L。 */
    public static long parsePriceMicro(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1L;
        }
        String clean = raw.trim().replace(",", "").replace(" ", "");
        try {
            double v = Double.parseDouble(clean);
            if (!Double.isFinite(v) || v <= 0.0D) {
                return -1L;
            }
            return fromDouble(v);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** 解析用户输入的小数股数字符串为 qtyMicro；非法或 <=0 返回 -1L。 */
    public static long parseQtyMicro(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1L;
        }
        String clean = raw.trim().replace(",", "").replace(" ", "");
        try {
            double v = Double.parseDouble(clean);
            if (!Double.isFinite(v) || v <= 0.0D) {
                return -1L;
            }
            long q = qtyFromDouble(v);
            return q > 0L ? q : -1L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** 迁移/换算辅助：把 BigInteger 比例缩放安全写回 long。 */
    public static long scaleByPriceScaleSafe(long legacyValue) {
        if (legacyValue <= 0L) {
            return 0L;
        }
        BigInteger scaled = BigInteger.valueOf(legacyValue).multiply(BIG_PRICE_SCALE);
        return scaled.compareTo(BigInteger.valueOf(MAX_PRICE_MICRO)) > 0
                ? MAX_PRICE_MICRO : scaled.longValue();
    }

    public static long scaleByQtyScaleSafe(long legacyQty) {
        if (legacyQty <= 0L) {
            return 0L;
        }
        BigInteger scaled = BigInteger.valueOf(legacyQty).multiply(BIG_QTY_SCALE);
        return scaled.compareTo(BigInteger.valueOf(MAX_QTY_MICRO)) > 0
                ? MAX_QTY_MICRO : scaled.longValue();
    }
}
