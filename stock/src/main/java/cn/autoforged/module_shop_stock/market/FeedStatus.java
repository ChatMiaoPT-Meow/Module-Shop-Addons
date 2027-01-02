package cn.autoforged.module_shop_stock.market;

import java.util.Locale;

/**
 * 运行时实盘数据源健康状态。
 */
public enum FeedStatus {
    /** 虚拟模拟盘，非外部行情驱动。 */
    SIMULATED,
    /** 外部实盘行情正常且处于可交易时段（加密货币 7×24 常开）。 */
    LIVE,
    /** 真实股市当前休市/节假日/停牌，禁止市价成交（允许查看与挂限价单排队）。 */
    MARKET_CLOSED,
    /** 连续拉取失败触发熔断或快照过期，全面暂停交易以防陈旧价套利。 */
    STALE_PAUSED;

    public boolean blocksMarketOrder() {
        return this == STALE_PAUSED || this == MARKET_CLOSED;
    }

    public boolean blocksLimitOrder() {
        return this == STALE_PAUSED;
    }

    public static FeedStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return SIMULATED;
        }
        String key = raw.trim().toUpperCase(Locale.ROOT);
        return switch (key) {
            case "LIVE" -> LIVE;
            case "MARKET_CLOSED" -> MARKET_CLOSED;
            case "STALE_PAUSED" -> STALE_PAUSED;
            default -> SIMULATED;
        };
    }
}
