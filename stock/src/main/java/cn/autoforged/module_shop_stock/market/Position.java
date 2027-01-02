package cn.autoforged.module_shop_stock.market;

/**
 * 玩家持仓：同时支持多头碎股持仓（{@code quantity}）与融券空头碎股持仓（{@code shortQuantity}）。
 *
 * <p>v3.0 单位约定：
 * <ul>
 *   <li>{@link #quantity} / {@link #locked} / {@link #shortQuantity} / {@link #shortLocked}：定点碎股 {@code qtyMicro}（10_000 = 1.0000 股）。</li>
 *   <li>{@link #cost} / {@link #shortProceeds} / {@link #shortMargin}：整数星币。</li>
 *   <li>{@link #averageCost()} / {@link #averageShortPrice()}：定点均价 {@code priceMicro}（10_000 = 1.0000 星币/股）。</li>
 * </ul>
 */
public final class Position {
    /** 多仓总股数（qtyMicro）。 */
    public long quantity;
    /** 被限价平多卖单锁定的多仓股数（qtyMicro）。 */
    public long locked;
    /** 多仓累计买入成本（整数星币，含手续费）。 */
    public long cost;

    /** 空仓总股数（qtyMicro）。 */
    public long shortQuantity;
    /** 被限价平空买单锁定的空仓股数（qtyMicro）。 */
    public long shortLocked;
    /** 空仓开仓卖出总价值（整数星币，用于计算开仓均价与空单盈亏）。 */
    public long shortProceeds;
    /** 空仓质押保证金总额（整数星币）。 */
    public long shortMargin;

    /** v2.6：最近一次多头开仓/加仓的 epoch 毫秒（用于实盘标的防套利最小持仓冷却）。 */
    public long lastLongOpenAt;
    /** v2.6：最近一次空头开仓/加仓的 epoch 毫秒（用于实盘标的防套利最小持仓冷却）。 */
    public long lastShortOpenAt;

    public long available() {
        return Math.max(0L, this.quantity - this.locked);
    }

    /** 多头持仓均价（priceMicro）。 */
    public long averageCost() {
        return PriceMath.averagePriceMicro(this.cost, this.quantity);
    }

    public long availableShort() {
        return Math.max(0L, this.shortQuantity - this.shortLocked);
    }

    /** 空头开仓均价（priceMicro）。 */
    public long averageShortPrice() {
        return PriceMath.averagePriceMicro(this.shortProceeds, this.shortQuantity);
    }

    public boolean isEmpty() {
        return this.quantity <= 0L && this.shortQuantity <= 0L;
    }
}
