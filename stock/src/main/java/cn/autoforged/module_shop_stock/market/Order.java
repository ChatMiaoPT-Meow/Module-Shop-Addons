package cn.autoforged.module_shop_stock.market;

import java.util.UUID;

/**
 * 一笔委托（支持买多 BUY、平多 SELL、卖空 SHORT、平空 COVER，以及市价单、限价单与碎股数量）。
 *
 * <p>v3.0 单位约定：
 * <ul>
 *   <li>{@link #price} / {@link #execPrice}：定点 {@code priceMicro}（× 10_000）</li>
 *   <li>{@link #quantity} / {@link #filled}：定点碎股 {@code qtyMicro}（× 10_000，最小 1 = 0.0001 股）</li>
 *   <li>{@link #traded}：整数星币（实际成交名义额）</li>
 *   <li>{@link #escrow}：BUY/SHORT 为冻结整数星币；SELL/COVER 为冻结碎股 {@code qtyMicro}</li>
 * </ul>
 */
public final class Order {
    public enum State { OPEN, FILLED, CANCELLED, EXPIRED }
    public enum Action { BUY, SELL, SHORT, COVER }

    public long id;
    public UUID owner;
    public String symbol;
    public boolean buy;
    /** 详细方向：买多(BUY)、平多(SELL)、卖空(SHORT)、平空(COVER)。 */
    public Action action = Action.BUY;
    /** 限价（priceMicro）；市价单为成交价（priceMicro）。 */
    public long price;
    /** v3.0：实际成交均价（priceMicro，优先于 traded/filled 避免极小碎股取整失真）。 */
    public long execPrice;
    /** 委托股数（qtyMicro，10_000 = 1.0000 股）。 */
    public long quantity;
    /** 已成交股数（qtyMicro）。 */
    public long filled;
    /** 剩余冻结：BUY/SHORT 为冻结星币，SELL/COVER 为冻结碎股 qtyMicro。 */
    public long escrow;
    /** 已成交金额（整数星币，不含手续费）。 */
    public long traded;
    public long createdAt;
    public long expireAt;
    public State state = State.OPEN;
    public boolean market;

    public long remaining() {
        return Math.max(0L, this.quantity - this.filled);
    }

    /** 成交均价（priceMicro）。 */
    public long averagePrice() {
        if (this.execPrice > 0L) {
            return this.execPrice;
        }
        if (this.filled > 0L && this.traded > 0L) {
            long avg = PriceMath.averagePriceMicro(this.traded, this.filled);
            if (avg > 0L) {
                return avg;
            }
        }
        return this.price;
    }

    /** 在订单簿中属于买方挂单（买多 BUY 或 买回平空 COVER）还是卖方挂单（平多 SELL 或 融券卖空 SHORT）。 */
    public boolean isBidOrder() {
        return this.action == Action.BUY || this.action == Action.COVER;
    }
}
