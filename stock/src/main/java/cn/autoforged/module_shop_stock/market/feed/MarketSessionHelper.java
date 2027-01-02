package cn.autoforged.module_shop_stock.market.feed;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * 真实股市交易时段判定（A 股 / 港股 / 美股，纯 Java、可注入时钟用于单测）。
 *
 * <p>同时结合交易所当地时间常规盘口时段、个股停牌标记以及报价时间戳新鲜度（识别法定节假日休市）。
 */
public final class MarketSessionHelper {
    public static final ZoneId ZONE_CN = ZoneId.of("Asia/Shanghai");
    public static final ZoneId ZONE_HK = ZoneId.of("Asia/Hong_Kong");
    public static final ZoneId ZONE_US = ZoneId.of("America/New_York");

    /** 盘中允许的最大行情时间戳延迟（秒）；超过 20 分钟未更新（如节假日/临停）视为休市。 */
    public static final long MAX_QUOTE_AGE_IN_SESSION_SEC = 1_200L;

    private MarketSessionHelper() {
    }

    public static ZoneId exchangeZone(String canonicalStock) {
        if (canonicalStock == null || canonicalStock.length() < 2) {
            return ZONE_CN;
        }
        return switch (canonicalStock.substring(0, 2)) {
            case "hk" -> ZONE_HK;
            case "us" -> ZONE_US;
            default -> ZONE_CN;
        };
    }

    /** 结合交易所常规盘口时间 + 停牌标记 + 行情时间戳新鲜度判断是否开市。 */
    public static boolean isStockMarketOpen(String canonicalStock, Instant now, long quoteEpochSec,
            boolean explicitlyHalted) {
        if (explicitlyHalted || canonicalStock == null || canonicalStock.length() < 2) {
            return false;
        }
        if (!isWithinRegularSession(canonicalStock, now)) {
            return false;
        }
        long nowSec = now.getEpochSecond();
        if (quoteEpochSec > 0L && nowSec - quoteEpochSec > MAX_QUOTE_AGE_IN_SESSION_SEC) {
            return false;
        }
        return true;
    }

    /** Yahoo Finance v8 专用：优先使用交易所返回的 currentTradingPeriod.regular 起止时间。 */
    public static boolean isYahooRegularOpen(String canonicalStock, Instant now, long quoteEpochSec,
            long regularStartSec, long regularEndSec) {
        long nowSec = now.getEpochSecond();
        if (regularStartSec > 0L && regularEndSec > regularStartSec) {
            if (nowSec < regularStartSec || nowSec > regularEndSec) {
                return false;
            }
            if (quoteEpochSec > 0L && nowSec - quoteEpochSec > MAX_QUOTE_AGE_IN_SESSION_SEC) {
                return false;
            }
            return true;
        }
        return isStockMarketOpen(canonicalStock, now, quoteEpochSec, false);
    }

    /** 按交易所本地时间判断是否处于周一至周五的常规交易时段内（含 2 分钟边界容差）。 */
    public static boolean isWithinRegularSession(String canonicalStock, Instant now) {
        if (canonicalStock == null || canonicalStock.length() < 2 || now == null) {
            return false;
        }
        String prefix = canonicalStock.substring(0, 2);
        ZonedDateTime local = now.atZone(exchangeZone(canonicalStock));
        DayOfWeek dow = local.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return false;
        }
        int minute = local.getHour() * 60 + local.getMinute();
        return switch (prefix) {
            // A 股：09:25–11:32, 12:58–15:02
            case "sh", "sz", "bj" -> (minute >= 9 * 60 + 25 && minute <= 11 * 60 + 32)
                    || (minute >= 12 * 60 + 58 && minute <= 15 * 60 + 2);
            // 港股：09:20–12:02, 12:58–16:08
            case "hk" -> (minute >= 9 * 60 + 20 && minute <= 12 * 60 + 2)
                    || (minute >= 12 * 60 + 58 && minute <= 16 * 60 + 8);
            // 美股常规时段（纽约时间自动适配夏/冬令时）：09:30–16:02
            case "us" -> minute >= 9 * 60 + 30 && minute <= 16 * 60 + 2;
            default -> false;
        };
    }
}
