package cn.autoforged.module_shop_stock.market;

import java.util.List;
import java.util.Locale;
import javax.annotation.Nullable;

/**
 * 常用实盘股票与区块链加密标的的一键预设模板（服务端 AdminService 与客户端 AdminView 共用）。
 */
public final class RealFeedPresets {
    public record Preset(
            String id,
            String symbol,
            String nameKey,
            String defaultName,
            String sector,
            PriceSource priceSource,
            String externalSymbol,
            double priceScale,
            long defaultBase,
            double defaultVol,
            long defaultDepth) {
    }

    public static final List<Preset> ALL = List.of(
            new Preset("BTC", "BTC", "gui.stock.preset.btc", "比特币", "加密",
                    PriceSource.REAL_CRYPTO, "BTC-USDT", 0.1D, 5_000L, 0.045D, 5_000L),
            new Preset("ETH", "ETH", "gui.stock.preset.eth", "以太坊", "加密",
                    PriceSource.REAL_CRYPTO, "ETH-USDT", 1.0D, 2_500L, 0.050D, 5_000L),
            new Preset("SOL", "SOL", "gui.stock.preset.sol", "索拉纳", "加密",
                    PriceSource.REAL_CRYPTO, "SOL-USDT", 1.0D, 150L, 0.060D, 5_000L),
            new Preset("NVDA", "NVDA", "gui.stock.preset.nvda", "英伟达", "美股",
                    PriceSource.REAL_STOCK, "usNVDA", 1.0D, 135L, 0.035D, 5_000L),
            new Preset("AAPL", "AAPL", "gui.stock.preset.aapl", "苹果", "美股",
                    PriceSource.REAL_STOCK, "usAAPL", 1.0D, 230L, 0.025D, 5_000L),
            new Preset("TSLA", "TSLA", "gui.stock.preset.tsla", "特斯拉", "美股",
                    PriceSource.REAL_STOCK, "usTSLA", 1.0D, 250L, 0.050D, 5_000L),
            new Preset("MOUTAI", "MOUTAI", "gui.stock.preset.moutai", "贵州茅台", "A股",
                    PriceSource.REAL_STOCK, "sh600519", 1.0D, 1_568L, 0.020D, 5_000L),
            new Preset("TENCENT", "TENCENT", "gui.stock.preset.tencent", "腾讯控股", "港股",
                    PriceSource.REAL_STOCK, "hk00700", 1.0D, 350L, 0.028D, 5_000L)
    );

    private RealFeedPresets() {
    }

    @Nullable
    public static Preset byId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        String key = id.trim().toUpperCase(Locale.ROOT);
        for (Preset preset : ALL) {
            if (preset.id().equals(key) || preset.symbol().equals(key)) {
                return preset;
            }
        }
        return null;
    }
}
