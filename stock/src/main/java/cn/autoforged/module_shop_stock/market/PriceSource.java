package cn.autoforged.module_shop_stock.market;

import java.util.Locale;

/**
 * 标的的价格来源类型：
 * <ul>
 *   <li>{@link #SIMULATED}：默认虚拟模拟盘（PriceModelV3 演化）</li>
 *   <li>{@link #REAL_STOCK}：真实股市（A股 / 港股 / 美股，受交易所开休市约束）</li>
 *   <li>{@link #REAL_CRYPTO}：区块链加密货币（7×24 小时实时行情）</li>
 * </ul>
 */
public enum PriceSource {
    SIMULATED,
    REAL_STOCK,
    REAL_CRYPTO;

    public boolean isRealFeed() {
        return this != SIMULATED;
    }

    public static PriceSource parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return SIMULATED;
        }
        String key = raw.trim().toUpperCase(Locale.ROOT);
        return switch (key) {
            case "REAL_STOCK", "STOCK" -> REAL_STOCK;
            case "REAL_CRYPTO", "CRYPTO" -> REAL_CRYPTO;
            default -> SIMULATED;
        };
    }
}
