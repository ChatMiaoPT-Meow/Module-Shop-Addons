package cn.autoforged.module_shop_stock.market;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.annotation.Nullable;

/**
 * v3.0 即装即用 26 只全球实盘标的内置预设（8 加密 + 8 美股 + 6 A股 + 4 港股，全部 1:1 真实价格）。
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
            long defaultBaseMicro) {

        /** 兼容旧访问器：恒为 1.0（3.0 全自动 1:1 真实价格，无需缩放倍率）。 */
        public double priceScale() {
            return 1.0D;
        }

        public StockDef toStockDef() {
            return new StockDef(
                    this.symbol,
                    this.defaultName,
                    this.nameKey,
                    this.sector,
                    this.defaultBaseMicro,
                    0.03D,
                    5_000L,
                    this.priceSource,
                    this.externalSymbol,
                    1.0D,
                    "auto");
        }
    }

    public static final List<Preset> ALL = List.of(
            // ==================== 加密 (24H, 8) ====================
            new Preset("BTC", "BTC", "gui.stock.preset.btc", "比特币", "加密",
                    PriceSource.REAL_CRYPTO, "BTC-USDT", PriceMath.fromDouble(85_000.0D)),
            new Preset("ETH", "ETH", "gui.stock.preset.eth", "以太坊", "加密",
                    PriceSource.REAL_CRYPTO, "ETH-USDT", PriceMath.fromDouble(2_500.0D)),
            new Preset("SOL", "SOL", "gui.stock.preset.sol", "索拉纳", "加密",
                    PriceSource.REAL_CRYPTO, "SOL-USDT", PriceMath.fromDouble(140.0D)),
            new Preset("BNB", "BNB", "gui.stock.preset.bnb", "币安币", "加密",
                    PriceSource.REAL_CRYPTO, "BNB-USDT", PriceMath.fromDouble(600.0D)),
            new Preset("DOGE", "DOGE", "gui.stock.preset.doge", "狗狗币", "加密",
                    PriceSource.REAL_CRYPTO, "DOGE-USDT", PriceMath.fromDouble(0.18D)),
            new Preset("XRP", "XRP", "gui.stock.preset.xrp", "瑞波币", "加密",
                    PriceSource.REAL_CRYPTO, "XRP-USDT", PriceMath.fromDouble(2.10D)),
            new Preset("ADA", "ADA", "gui.stock.preset.ada", "艾达币", "加密",
                    PriceSource.REAL_CRYPTO, "ADA-USDT", PriceMath.fromDouble(0.68D)),
            new Preset("AVAX", "AVAX", "gui.stock.preset.avax", "雪崩币", "加密",
                    PriceSource.REAL_CRYPTO, "AVAX-USDT", PriceMath.fromDouble(22.0D)),

            // ==================== 美股 (8) ====================
            new Preset("NVDA", "NVDA", "gui.stock.preset.nvda", "英伟达", "美股",
                    PriceSource.REAL_STOCK, "usNVDA", PriceMath.fromDouble(135.0D)),
            new Preset("AAPL", "AAPL", "gui.stock.preset.aapl", "苹果", "美股",
                    PriceSource.REAL_STOCK, "usAAPL", PriceMath.fromDouble(225.0D)),
            new Preset("TSLA", "TSLA", "gui.stock.preset.tsla", "特斯拉", "美股",
                    PriceSource.REAL_STOCK, "usTSLA", PriceMath.fromDouble(260.0D)),
            new Preset("MSFT", "MSFT", "gui.stock.preset.msft", "微软", "美股",
                    PriceSource.REAL_STOCK, "usMSFT", PriceMath.fromDouble(420.0D)),
            new Preset("GOOGL", "GOOGL", "gui.stock.preset.googl", "谷歌", "美股",
                    PriceSource.REAL_STOCK, "usGOOGL", PriceMath.fromDouble(175.0D)),
            new Preset("AMZN", "AMZN", "gui.stock.preset.amzn", "亚马逊", "美股",
                    PriceSource.REAL_STOCK, "usAMZN", PriceMath.fromDouble(205.0D)),
            new Preset("META", "META", "gui.stock.preset.meta", "Meta", "美股",
                    PriceSource.REAL_STOCK, "usMETA", PriceMath.fromDouble(590.0D)),
            new Preset("AMD", "AMD", "gui.stock.preset.amd", "超威半导体", "美股",
                    PriceSource.REAL_STOCK, "usAMD", PriceMath.fromDouble(120.0D)),

            // ==================== A股 (6) ====================
            new Preset("MOUTAI", "MOUTAI", "gui.stock.preset.moutai", "贵州茅台", "A股",
                    PriceSource.REAL_STOCK, "sh600519", PriceMath.fromDouble(1_568.0D)),
            new Preset("CATL", "CATL", "gui.stock.preset.catl", "宁德时代", "A股",
                    PriceSource.REAL_STOCK, "sz300750", PriceMath.fromDouble(255.0D)),
            new Preset("BYD", "BYD", "gui.stock.preset.byd", "比亚迪", "A股",
                    PriceSource.REAL_STOCK, "sz002594", PriceMath.fromDouble(350.0D)),
            new Preset("PINGAN", "PINGAN", "gui.stock.preset.pingan", "中国平安", "A股",
                    PriceSource.REAL_STOCK, "sh601318", PriceMath.fromDouble(52.0D)),
            new Preset("ICBC", "ICBC", "gui.stock.preset.icbc", "工商银行", "A股",
                    PriceSource.REAL_STOCK, "sh601398", PriceMath.fromDouble(6.80D)),
            new Preset("SMIC", "SMIC", "gui.stock.preset.smic", "中芯国际", "A股",
                    PriceSource.REAL_STOCK, "sh688981", PriceMath.fromDouble(92.0D)),

            // ==================== 港股 (4) ====================
            new Preset("TENCENT", "TENCENT", "gui.stock.preset.tencent", "腾讯控股", "港股",
                    PriceSource.REAL_STOCK, "hk00700", PriceMath.fromDouble(490.0D)),
            new Preset("BABA", "BABA", "gui.stock.preset.baba", "阿里巴巴", "港股",
                    PriceSource.REAL_STOCK, "hk09988", PriceMath.fromDouble(125.0D)),
            new Preset("XIAOMI", "XIAOMI", "gui.stock.preset.xiaomi", "小米集团", "港股",
                    PriceSource.REAL_STOCK, "hk01810", PriceMath.fromDouble(48.0D)),
            new Preset("MEITUAN", "MEITUAN", "gui.stock.preset.meituan", "美团", "港股",
                    PriceSource.REAL_STOCK, "hk03690", PriceMath.fromDouble(160.0D))
    );

    private RealFeedPresets() {
    }

    public static List<StockDef> toSeedDefs() {
        List<StockDef> defs = new ArrayList<>(ALL.size());
        for (Preset preset : ALL) {
            defs.add(preset.toStockDef());
        }
        return List.copyOf(defs);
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

    @Nullable
    public static Preset byExternalSymbol(String canonicalExternal) {
        if (canonicalExternal == null || canonicalExternal.isBlank()) {
            return null;
        }
        String trimmed = canonicalExternal.trim();
        for (Preset preset : ALL) {
            if (preset.externalSymbol().equalsIgnoreCase(trimmed)) {
                return preset;
            }
        }
        return null;
    }
}
