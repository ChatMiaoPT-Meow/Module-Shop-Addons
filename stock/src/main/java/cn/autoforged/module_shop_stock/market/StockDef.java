package cn.autoforged.module_shop_stock.market;

import javax.annotation.Nullable;

public final class StockDef {
    public static final double MIN_PRICE_SCALE = 0.0001D;
    public static final double MAX_PRICE_SCALE = 100_000.0D;

    public final String symbol;
    public String name;
    @Nullable
    public String nameKey;
    public String sector;
    public long basePrice;
    public double volatility;
    public long depth;
    public boolean enabled;
    public boolean halted;

    /** v2.6：价格来源（默认 SIMULATED 虚拟盘）。 */
    public PriceSource priceSource = PriceSource.SIMULATED;
    /** v2.6：外部行情代码（如 BTC-USDT / usNVDA / sh600519 / hk00700）。 */
    public String externalSymbol = "";
    /** v2.6：外部原价换算为游戏货币整数价格的倍率。 */
    public double priceScale = 1.0D;
    /** v2.6：可选指定数据源（默认 "auto" 自动故障切换）。 */
    public String providerOverride = "auto";

    public StockDef(String symbol, String name, @Nullable String nameKey, String sector, long basePrice,
            double volatility, long depth) {
        this(symbol, name, nameKey, sector, basePrice, volatility, depth,
                PriceSource.SIMULATED, "", 1.0D, "auto");
    }

    public StockDef(String symbol, String name, @Nullable String nameKey, String sector, long basePrice,
            double volatility, long depth, PriceSource priceSource, String externalSymbol,
            double priceScale, String providerOverride) {
        this.symbol = symbol;
        this.name = name == null ? "" : name;
        this.nameKey = nameKey;
        this.sector = sector == null ? "" : sector;
        this.basePrice = Math.max(1L, basePrice);
        this.volatility = volatility;
        this.depth = Math.max(1L, depth);
        this.enabled = true;
        this.halted = false;
        this.priceSource = priceSource == null ? PriceSource.SIMULATED : priceSource;
        this.externalSymbol = externalSymbol == null ? "" : externalSymbol.trim();
        this.priceScale = sanitizeScale(priceScale);
        this.providerOverride = (providerOverride == null || providerOverride.isBlank())
                ? "auto" : providerOverride.trim();
    }

    public static double sanitizeScale(double scale) {
        if (!Double.isFinite(scale) || scale <= 0.0D) {
            return 1.0D;
        }
        return Math.max(MIN_PRICE_SCALE, Math.min(MAX_PRICE_SCALE, scale));
    }

    public boolean isRealFeed() {
        return this.priceSource != null && this.priceSource.isRealFeed();
    }

    public String logName() {
        return this.name.isEmpty() ? this.symbol : this.name + "(" + this.symbol + ")";
    }

    public StockDef copy() {
        StockDef copy = new StockDef(this.symbol, this.name, this.nameKey, this.sector, this.basePrice,
                this.volatility, this.depth, this.priceSource, this.externalSymbol,
                this.priceScale, this.providerOverride);
        copy.enabled = this.enabled;
        copy.halted = this.halted;
        return copy;
    }
}
