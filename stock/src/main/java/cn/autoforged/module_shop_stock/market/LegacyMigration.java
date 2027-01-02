package cn.autoforged.module_shop_stock.market;

import cn.autoforged.module_shop_stock.market.bars.BarPeriod;
import cn.autoforged.module_shop_stock.market.bars.BarSeries;
import java.util.Collection;

/**
 * v2.x（整数价格/整数股数）→ v3.0（{@code PRICE_SCALE = 10_000}、{@code QTY_SCALE = 10_000}）
 * 无损存档迁移纯 Java 工具（供 {@code StockMarketSavedData} 调用，并可直接由 JUnit 5 验证）。
 */
public final class LegacyMigration {
    private LegacyMigration() {
    }

    /** 迁移单只股票定义：旧整数基准价 × 10_000。 */
    public static void migrateDef(StockDef def) {
        if (def == null) {
            return;
        }
        def.basePrice = PriceMath.fromLegacyPrice(def.basePrice);
    }

    /** 迁移单只股票行情与全部周期 K 线柱：价格字段 × 10_000，成交量保持原整数口径不变。 */
    public static void migrateQuote(Quote quote) {
        if (quote == null) {
            return;
        }
        quote.price = PriceMath.fromLegacyPrice(quote.price);
        quote.prevPrice = PriceMath.fromLegacyPrice(quote.prevPrice);
        quote.prevClose = PriceMath.fromLegacyPrice(quote.prevClose);
        quote.dayOpen = PriceMath.fromLegacyPrice(quote.dayOpen);
        quote.dayHigh = Math.max(quote.price, PriceMath.fromLegacyPrice(quote.dayHigh));
        quote.dayLow = Math.max(1L, Math.min(quote.price, PriceMath.fromLegacyPrice(quote.dayLow)));
        quote.exact = quote.exact > 0.0D ? quote.exact * PriceMath.PRICE_SCALE : quote.price;
        quote.fairPrice = quote.fairPrice > 0.0D ? quote.fairPrice * PriceMath.PRICE_SCALE : quote.price;

        for (BarPeriod period : BarPeriod.all()) {
            BarSeries series = quote.book.series(period);
            for (int i = 0; i < series.size(); i++) {
                Bar bar = series.get(i);
                bar.open = PriceMath.fromLegacyPrice(bar.open);
                bar.high = Math.max(bar.open, PriceMath.fromLegacyPrice(bar.high));
                bar.low = Math.max(1L, Math.min(bar.open, PriceMath.fromLegacyPrice(bar.low)));
                bar.close = PriceMath.fromLegacyPrice(bar.close);
            }
        }
    }

    /** 迁移玩家持仓：股数字段 × 10_000；成本/保证金/卖空收入均为整数星币，严格保持不变。 */
    public static void migratePosition(Position pos) {
        if (pos == null) {
            return;
        }
        pos.quantity = PriceMath.fromLegacyQty(pos.quantity);
        pos.locked = Math.min(pos.quantity, PriceMath.fromLegacyQty(pos.locked));
        pos.shortQuantity = PriceMath.fromLegacyQty(pos.shortQuantity);
        pos.shortLocked = Math.min(pos.shortQuantity, PriceMath.fromLegacyQty(pos.shortLocked));
    }

    /**
     * 迁移委托记录：价格 × 10_000，股数/已成交股数 × 10_000；
     * SELL/COVER 的 {@code escrow} 是锁定股数 → × 10_000；BUY/SHORT 的 {@code escrow} 与 {@code traded} 是星币 → 保持不变。
     */
    public static void migrateOrder(Order order) {
        if (order == null) {
            return;
        }
        order.price = PriceMath.fromLegacyPrice(order.price);
        if (order.execPrice > 0L) {
            order.execPrice = PriceMath.fromLegacyPrice(order.execPrice);
        }
        order.quantity = PriceMath.fromLegacyQty(order.quantity);
        order.filled = Math.min(order.quantity, PriceMath.fromLegacyQty(order.filled));
        if (order.action == Order.Action.SELL || order.action == Order.Action.COVER) {
            order.escrow = PriceMath.fromLegacyQty(order.escrow);
        }
    }

    /** 批量迁移全部集合（用于离线测试与统一调用）。 */
    public static void migrateAll(Collection<StockDef> defs, Collection<Quote> quotes,
            Collection<Position> positions, Collection<Order> orders) {
        if (defs != null) {
            defs.forEach(LegacyMigration::migrateDef);
        }
        if (quotes != null) {
            quotes.forEach(LegacyMigration::migrateQuote);
        }
        if (positions != null) {
            positions.forEach(LegacyMigration::migratePosition);
        }
        if (orders != null) {
            orders.forEach(LegacyMigration::migrateOrder);
        }
    }
}
