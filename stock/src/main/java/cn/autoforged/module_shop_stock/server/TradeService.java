package cn.autoforged.module_shop_stock.server;

import cn.autoforged.module_shop.api.ApiErrorCode;
import cn.autoforged.module_shop.api.ApiResult;
import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop_stock.StockMarketConfig;
import cn.autoforged.module_shop_stock.StockMarketMod;
import cn.autoforged.module_shop_stock.data.StockMarketSavedData;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import cn.autoforged.module_shop_stock.market.feed.RealFeedPolicy;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * v3.0 多空双向交易（买多 BUY / 平多 SELL / 卖空 SHORT / 平空 COVER）、碎股交易（{@code qtyMicro}）、
 * 按金额下单（{@code amountCoins}）、严格向上/向下防刷币取整、做市商订单簿撮合、撤单与强平保护。
 */
public final class TradeService {
    private TradeService() {
    }

    // ------------------------------------------------------------------ 按金额下单（碎股友好入口）

    static void marketByAmount(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            Order.Action action, long amountCoins, long nonce) {
        if (!tradable(player, def, quote, true, nonce)) {
            return;
        }
        if ((action == Order.Action.BUY || action == Order.Action.SHORT) && !def.enabled) {
            StockServer.reply(player, nonce, false, "msg.stock.delisted");
            return;
        }
        if (action == Order.Action.SHORT && !StockMarketConfig.SHORT_ENABLED.get()) {
            StockServer.reply(player, nonce, false, "msg.stock.short_disabled");
            return;
        }
        if (amountCoins <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.invalid_amount");
            return;
        }
        if (action == Order.Action.SELL || action == Order.Action.COVER) {
            Position existingPos = data.positionOrNull(player.getUUID(), def.symbol);
            long cooldown = RealFeedPolicy.holdCooldownRemainingSeconds(def, existingPos, action,
                    MarketEngine.nowMillis(), StockMarketConfig.realFeedMinHoldSeconds());
            if (cooldown > 0L) {
                StockServer.reply(player, nonce, false, "msg.stock.hold_cooldown", def.symbol, cooldown);
                return;
            }
        }

        long maxTradeQty = StockMarketConfig.maxTradeQtyMicro();
        int feeBps = StockMarketConfig.FEE_BPS.get();
        long minFee = StockMarketConfig.MIN_FEE.get();
        long qtyMicro;
        switch (action) {
            case BUY, SHORT -> {
                boolean buying = action == Order.Action.BUY;
                long estPrice = MarketMakerEngine.bestExecutionPrice(def, quote, buying, PriceMath.QTY_SCALE);
                qtyMicro = Math.min(maxTradeQty, PriceMath.maxQtyForBudget(amountCoins, estPrice, feeBps, minFee));
                if (qtyMicro > 0L) {
                    // 计入大单跨档滑点做二次精确回算，保证点击「满仓」绝不因微小滑点报余额不足
                    long execPrice = MarketMakerEngine.bestExecutionPrice(def, quote, buying, qtyMicro);
                    long need = PriceMath.buyCoinsCeil(execPrice, qtyMicro);
                    if (need <= 0L || need + StockMarketConfig.fee(need) > amountCoins) {
                        qtyMicro = Math.min(maxTradeQty,
                                PriceMath.maxQtyForBudget(amountCoins, execPrice, feeBps, minFee));
                    }
                }
            }
            case SELL -> {
                Position pos = data.position(player.getUUID(), def.symbol);
                if (pos.available() <= 0L) {
                    StockServer.reply(player, nonce, false, "msg.stock.not_enough_stock", "0");
                    return;
                }
                long bidPrice = MarketMakerEngine.bestExecutionPrice(def, quote, false, PriceMath.QTY_SCALE);
                qtyMicro = Math.min(maxTradeQty, PriceMath.qtyForSellAmount(amountCoins, bidPrice, pos.available()));
            }
            case COVER -> {
                Position pos = data.position(player.getUUID(), def.symbol);
                if (pos.availableShort() <= 0L) {
                    StockServer.reply(player, nonce, false, "msg.stock.not_enough_short", "0");
                    return;
                }
                long askPrice = MarketMakerEngine.bestExecutionPrice(def, quote, true, PriceMath.QTY_SCALE);
                qtyMicro = Math.min(maxTradeQty,
                        PriceMath.qtyForSellAmount(amountCoins, askPrice, pos.availableShort()));
            }
            default -> qtyMicro = 0L;
        }
        if (qtyMicro <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_too_small");
            return;
        }
        market(player, data, def, quote, action, qtyMicro, nonce);
    }

    static void limitByAmount(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            Order.Action action, long amountCoins, long limitPriceMicro, long nonce) {
        if (!tradable(player, def, quote, false, nonce)) {
            return;
        }
        if (amountCoins <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.invalid_amount");
            return;
        }
        long min = MarketEngine.lowerBound(def, quote);
        long max = MarketEngine.upperBound(def, quote);
        long price = Math.max(min, Math.min(max, limitPriceMicro));
        if (price <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.limit_invalid",
                    PriceMath.formatPrice(min), PriceMath.formatPrice(max));
            return;
        }
        long maxTradeQty = StockMarketConfig.maxTradeQtyMicro();
        long qtyMicro = switch (action) {
            case BUY, SHORT -> Math.min(maxTradeQty,
                    PriceMath.maxQtyForBudget(amountCoins, price,
                            StockMarketConfig.FEE_BPS.get(), StockMarketConfig.MIN_FEE.get()));
            case SELL -> {
                Position pos = data.position(player.getUUID(), def.symbol);
                if (pos.available() <= 0L) {
                    StockServer.reply(player, nonce, false, "msg.stock.not_enough_stock", "0");
                    yield -1L;
                }
                yield Math.min(maxTradeQty, PriceMath.qtyForSellAmount(amountCoins, price, pos.available()));
            }
            case COVER -> {
                Position pos = data.position(player.getUUID(), def.symbol);
                if (pos.availableShort() <= 0L) {
                    StockServer.reply(player, nonce, false, "msg.stock.not_enough_short", "0");
                    yield -1L;
                }
                yield Math.min(maxTradeQty, PriceMath.qtyForSellAmount(amountCoins, price, pos.availableShort()));
            }
        };
        if (qtyMicro < 0L) {
            return;
        }
        if (qtyMicro == 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_too_small");
            return;
        }
        limit(player, data, def, quote, action, qtyMicro, price, nonce);
    }

    // ------------------------------------------------------------------ 市价交易（含碎股与多空）

    static void market(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            Order.Action action, long qtyMicro, long nonce) {
        if (!tradable(player, def, quote, true, nonce)) {
            return;
        }
        if ((action == Order.Action.BUY || action == Order.Action.SHORT) && !def.enabled) {
            StockServer.reply(player, nonce, false, "msg.stock.delisted");
            return;
        }
        if (action == Order.Action.SHORT && !StockMarketConfig.SHORT_ENABLED.get()) {
            StockServer.reply(player, nonce, false, "msg.stock.short_disabled");
            return;
        }
        long maxQty = StockMarketConfig.maxTradeQtyMicro();
        if (qtyMicro <= 0L || qtyMicro > maxQty) {
            StockServer.reply(player, nonce, false, "msg.stock.invalid_quantity", PriceMath.formatQty(maxQty));
            return;
        }
        if (action == Order.Action.SELL || action == Order.Action.COVER) {
            Position existingPos = data.positionOrNull(player.getUUID(), def.symbol);
            long cooldown = RealFeedPolicy.holdCooldownRemainingSeconds(def, existingPos, action,
                    MarketEngine.nowMillis(), StockMarketConfig.realFeedMinHoldSeconds());
            if (cooldown > 0L) {
                StockServer.reply(player, nonce, false, "msg.stock.hold_cooldown", def.symbol, cooldown);
                return;
            }
        }
        boolean buying = action == Order.Action.BUY || action == Order.Action.COVER;
        long execPrice = MarketMakerEngine.bestExecutionPrice(def, quote, buying, qtyMicro);
        switch (action) {
            case BUY -> buyAtMarket(player, data, def, quote, qtyMicro, execPrice, nonce);
            case SELL -> sellAtMarket(player, data, def, quote, qtyMicro, execPrice, nonce);
            case SHORT -> shortAtMarket(player, data, def, quote, qtyMicro, execPrice, nonce);
            case COVER -> coverAtMarket(player, data, def, quote, qtyMicro, execPrice, nonce);
        }
    }

    private static void buyAtMarket(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            long qtyMicro, long priceMicro, long nonce) {
        long total = PriceMath.buyCoinsCeil(priceMicro, qtyMicro);
        if (total <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_overflow");
            return;
        }
        long fee = StockMarketConfig.fee(total);
        Position position = data.position(player.getUUID(), def.symbol);
        long maxPos = StockMarketConfig.maxPositionMicro();
        if (position.quantity + qtyMicro > maxPos) {
            StockServer.reply(player, nonce, false, "msg.stock.position_limit", PriceMath.formatQty(maxPos));
            return;
        }
        long need = saturatedAdd(total, fee);
        String qtyStr = PriceMath.formatQty(qtyMicro);
        if (!debit(player.getUUID(), need, "股市买多 " + def.symbol + " ×" + qtyStr)) {
            StockServer.reply(player, nonce, false, "msg.stock.insufficient_funds");
            return;
        }
        position.quantity += qtyMicro;
        position.cost = saturatedAdd(position.cost, need);
        position.lastLongOpenAt = MarketEngine.nowMillis();
        data.fund += fee;
        quote.trade(priceMicro, barVolumeOf(qtyMicro));
        MarketEngine.applyImpact(data, def, quote, qtyMicro, true);
        record(player.getUUID(), data, def.symbol, Order.Action.BUY, priceMicro, qtyMicro, total, 0L,
                true, Order.State.FILLED);
        data.revision++;
        data.markDirty();
        StockServer.reply(player, nonce, true, "msg.stock.bought", def.symbol, qtyStr, need);
    }

    private static void sellAtMarket(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            long qtyMicro, long priceMicro, long nonce) {
        Position position = data.position(player.getUUID(), def.symbol);
        if (position.available() < qtyMicro) {
            StockServer.reply(player, nonce, false, "msg.stock.not_enough_stock",
                    PriceMath.formatQty(position.available()));
            return;
        }
        long gross = PriceMath.sellCoinsFloor(priceMicro, qtyMicro);
        if (gross < 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_overflow");
            return;
        }
        long fee = StockMarketConfig.fee(gross);
        long proceeds = gross - fee;
        if (gross <= 0L || proceeds <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.payout_too_small");
            return;
        }
        String qtyStr = PriceMath.formatQty(qtyMicro);
        if (!credit(player.getUUID(), proceeds, "股市平多 " + def.symbol + " ×" + qtyStr)) {
            StockServer.reply(player, nonce, false, "msg.stock.delivery_failed");
            return;
        }
        long costRemoved = proportional(position.cost, position.quantity, qtyMicro);
        position.quantity -= qtyMicro;
        position.cost = Math.max(0L, position.cost - costRemoved);
        data.fund += fee;
        quote.trade(priceMicro, barVolumeOf(qtyMicro));
        MarketEngine.applyImpact(data, def, quote, qtyMicro, false);
        record(player.getUUID(), data, def.symbol, Order.Action.SELL, priceMicro, qtyMicro, gross, 0L,
                true, Order.State.FILLED);
        data.revision++;
        data.markDirty();
        StockServer.reply(player, nonce, true, "msg.stock.sold", def.symbol, qtyStr, proceeds);
    }

    /** 市价融券卖空（开空）：保证金向上取整、开空名义卖出额向下取整，彻底杜绝碎股卖空平空套利。 */
    private static void shortAtMarket(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            long qtyMicro, long priceMicro, long nonce) {
        long entryProceeds = PriceMath.sellCoinsFloor(priceMicro, qtyMicro);
        if (entryProceeds < 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_overflow");
            return;
        }
        if (entryProceeds <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.payout_too_small");
            return;
        }
        long margin = PriceMath.buyCoinsCeil(priceMicro, qtyMicro);
        if (margin <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_overflow");
            return;
        }
        long fee = StockMarketConfig.fee(margin);
        Position position = data.position(player.getUUID(), def.symbol);
        long maxPos = StockMarketConfig.maxPositionMicro();
        if (position.shortQuantity + qtyMicro > maxPos) {
            StockServer.reply(player, nonce, false, "msg.stock.position_limit", PriceMath.formatQty(maxPos));
            return;
        }
        long needMargin = saturatedAdd(margin, fee);
        String qtyStr = PriceMath.formatQty(qtyMicro);
        if (!debit(player.getUUID(), needMargin, "股市卖空保证金 " + def.symbol + " ×" + qtyStr)) {
            StockServer.reply(player, nonce, false, "msg.stock.insufficient_funds");
            return;
        }
        position.shortQuantity += qtyMicro;
        position.shortProceeds = saturatedAdd(position.shortProceeds, entryProceeds);
        position.shortMargin = saturatedAdd(position.shortMargin, margin);
        position.lastShortOpenAt = MarketEngine.nowMillis();
        data.fund += fee;
        quote.trade(priceMicro, barVolumeOf(qtyMicro));
        MarketEngine.applyImpact(data, def, quote, qtyMicro, false);
        record(player.getUUID(), data, def.symbol, Order.Action.SHORT, priceMicro, qtyMicro, entryProceeds, 0L,
                true, Order.State.FILLED);
        data.revision++;
        data.markDirty();
        StockServer.reply(player, nonce, true, "msg.stock.shorted", def.symbol, qtyStr,
                PriceMath.formatPrice(priceMicro));
    }

    /** 市价买回平空（平空）：平仓买回成本向上取整，返还按比例释放保证金 + (开空卖出额 - 平仓成本) - 手续费。 */
    private static void coverAtMarket(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            long qtyMicro, long priceMicro, long nonce) {
        Position position = data.position(player.getUUID(), def.symbol);
        if (position.availableShort() < qtyMicro) {
            StockServer.reply(player, nonce, false, "msg.stock.not_enough_short",
                    PriceMath.formatQty(position.availableShort()));
            return;
        }
        long coverCost = PriceMath.buyCoinsCeil(priceMicro, qtyMicro);
        if (coverCost <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_overflow");
            return;
        }
        long fee = StockMarketConfig.fee(coverCost);
        long entryProceeds = proportional(position.shortProceeds, position.shortQuantity, qtyMicro);
        long marginReleased = proportional(position.shortMargin, position.shortQuantity, qtyMicro);
        long pnl = entryProceeds - coverCost;
        long payout = Math.max(0L, marginReleased + pnl - fee);
        String qtyStr = PriceMath.formatQty(qtyMicro);
        if (!credit(player.getUUID(), payout, "股市平空结算 " + def.symbol + " ×" + qtyStr)) {
            StockServer.reply(player, nonce, false, "msg.stock.delivery_failed");
            return;
        }
        position.shortQuantity -= qtyMicro;
        position.shortProceeds = Math.max(0L, position.shortProceeds - entryProceeds);
        position.shortMargin = Math.max(0L, position.shortMargin - marginReleased);
        data.fund += fee;
        quote.trade(priceMicro, barVolumeOf(qtyMicro));
        MarketEngine.applyImpact(data, def, quote, qtyMicro, true);
        record(player.getUUID(), data, def.symbol, Order.Action.COVER, priceMicro, qtyMicro, coverCost, 0L,
                true, Order.State.FILLED);
        data.revision++;
        data.markDirty();
        StockServer.reply(player, nonce, true, "msg.stock.covered", def.symbol, qtyStr, payout);
    }

    // ------------------------------------------------------------------ 限价委托（支持碎股与多空）

    static void limit(ServerPlayer player, StockMarketSavedData data, StockDef def, Quote quote,
            Order.Action action, long qtyMicro, long limitPriceMicro, long nonce) {
        if (!tradable(player, def, quote, false, nonce)) {
            return;
        }
        if ((action == Order.Action.BUY || action == Order.Action.SHORT) && !def.enabled) {
            StockServer.reply(player, nonce, false, "msg.stock.delisted");
            return;
        }
        if (action == Order.Action.SHORT && !StockMarketConfig.SHORT_ENABLED.get()) {
            StockServer.reply(player, nonce, false, "msg.stock.short_disabled");
            return;
        }
        long maxQty = StockMarketConfig.maxTradeQtyMicro();
        if (qtyMicro <= 0L || qtyMicro > maxQty) {
            StockServer.reply(player, nonce, false, "msg.stock.invalid_quantity", PriceMath.formatQty(maxQty));
            return;
        }
        if (action == Order.Action.SELL || action == Order.Action.COVER) {
            Position existingPos = data.positionOrNull(player.getUUID(), def.symbol);
            long cooldown = RealFeedPolicy.holdCooldownRemainingSeconds(def, existingPos, action,
                    MarketEngine.nowMillis(), StockMarketConfig.realFeedMinHoldSeconds());
            if (cooldown > 0L) {
                StockServer.reply(player, nonce, false, "msg.stock.hold_cooldown", def.symbol, cooldown);
                return;
            }
        }
        long min = MarketEngine.lowerBound(def, quote);
        long max = MarketEngine.upperBound(def, quote);
        long price = Math.max(min, Math.min(max, limitPriceMicro));
        if (price <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.limit_invalid",
                    PriceMath.formatPrice(min), PriceMath.formatPrice(max));
            return;
        }
        if (data.openOrders(player.getUUID()).size() >= StockMarketConfig.MAX_OPEN_ORDERS.get()) {
            StockServer.reply(player, nonce, false, "msg.stock.too_many_orders",
                    StockMarketConfig.MAX_OPEN_ORDERS.get());
            return;
        }
        long buyTotal = PriceMath.buyCoinsCeil(price, qtyMicro);
        if (buyTotal <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.amount_overflow");
            return;
        }
        if (action == Order.Action.SELL || action == Order.Action.SHORT) {
            long floorVal = PriceMath.sellCoinsFloor(price, qtyMicro);
            long sellNet = floorVal - StockMarketConfig.fee(floorVal);
            if (floorVal <= 0L || (action == Order.Action.SELL && sellNet <= 0L)) {
                StockServer.reply(player, nonce, false, "msg.stock.payout_too_small");
                return;
            }
        }

        Order order = new Order();
        order.id = data.allocateOrderId();
        order.owner = player.getUUID();
        order.symbol = def.symbol;
        order.action = action;
        order.buy = action == Order.Action.BUY || action == Order.Action.COVER;
        order.price = price;
        order.quantity = qtyMicro;
        order.createdAt = MarketEngine.nowMillis();
        order.expireAt = order.createdAt + StockMarketConfig.ORDER_TTL_MINUTES.get() * 60_000L;
        order.state = Order.State.OPEN;

        Position position = data.position(player.getUUID(), def.symbol);
        long maxPos = StockMarketConfig.maxPositionMicro();
        String qtyStr = PriceMath.formatQty(qtyMicro);
        switch (action) {
            case BUY -> {
                if (position.quantity + qtyMicro > maxPos) {
                    StockServer.reply(player, nonce, false, "msg.stock.position_limit", PriceMath.formatQty(maxPos));
                    return;
                }
                long need = saturatedAdd(buyTotal, StockMarketConfig.fee(buyTotal));
                if (!debit(player.getUUID(), need, "股市限价买多冻结 " + def.symbol + " ×" + qtyStr)) {
                    StockServer.reply(player, nonce, false, "msg.stock.insufficient_funds");
                    return;
                }
                order.escrow = need;
            }
            case SELL -> {
                if (position.available() < qtyMicro) {
                    StockServer.reply(player, nonce, false, "msg.stock.not_enough_stock",
                            PriceMath.formatQty(position.available()));
                    return;
                }
                position.locked += qtyMicro;
                order.escrow = qtyMicro;
            }
            case SHORT -> {
                if (position.shortQuantity + qtyMicro > maxPos) {
                    StockServer.reply(player, nonce, false, "msg.stock.position_limit", PriceMath.formatQty(maxPos));
                    return;
                }
                long need = saturatedAdd(buyTotal, StockMarketConfig.fee(buyTotal));
                if (!debit(player.getUUID(), need, "股市限价卖空保证金 " + def.symbol + " ×" + qtyStr)) {
                    StockServer.reply(player, nonce, false, "msg.stock.insufficient_funds");
                    return;
                }
                order.escrow = need;
            }
            case COVER -> {
                if (position.availableShort() < qtyMicro) {
                    StockServer.reply(player, nonce, false, "msg.stock.not_enough_short",
                            PriceMath.formatQty(position.availableShort()));
                    return;
                }
                position.shortLocked += qtyMicro;
                order.escrow = qtyMicro;
            }
        }

        data.addOrder(order);
        MarketMakerEngine.rebuildOrderBook(data, def, quote);
        if (MarketEngine.canMatch(def, quote)) {
            matchSymbol(player.level().getServer(), data, def, quote);
        }
        data.revision++;
        data.markDirty();
        String msgKey = switch (action) {
            case BUY -> "msg.stock.limit_buy";
            case SELL -> "msg.stock.limit_sell";
            case SHORT -> "msg.stock.limit_short";
            case COVER -> "msg.stock.limit_cover";
        };
        StockServer.reply(player, nonce, true, msgKey, def.symbol, qtyStr, PriceMath.formatPrice(price));
    }

    static void cancel(ServerPlayer player, StockMarketSavedData data, long orderId, long nonce) {
        Order order = data.order(orderId);
        if (order == null || !order.owner.equals(player.getUUID())) {
            StockServer.reply(player, nonce, false, "msg.stock.order_not_found");
            return;
        }
        if (order.state != Order.State.OPEN) {
            StockServer.reply(player, nonce, false, "msg.stock.order_not_open");
            return;
        }
        long rem = order.remaining();
        release(data, order, Order.State.CANCELLED);
        StockDef def = data.def(order.symbol);
        Quote quote = data.quote(order.symbol);
        if (def != null && quote != null) {
            MarketMakerEngine.rebuildOrderBook(data, def, quote);
        }
        data.revision++;
        data.markDirty();
        StockServer.reply(player, nonce, true, "msg.stock.order_cancelled", order.symbol, PriceMath.formatQty(rem));
    }

    static void release(StockMarketSavedData data, Order order, Order.State state) {
        if (order.escrow > 0L) {
            Position position = data.position(order.owner, order.symbol);
            switch (order.action) {
                case BUY, SHORT -> credit(order.owner, order.escrow, "股市撤单退款 " + order.symbol);
                case SELL -> position.locked = Math.max(0L, position.locked - order.escrow);
                case COVER -> position.shortLocked = Math.max(0L, position.shortLocked - order.escrow);
            }
            order.escrow = 0L;
        }
        order.state = state;
    }

    // ------------------------------------------------------------------ 订单簿与做市商撮合

    static void matchAll(MinecraftServer server, StockMarketSavedData data) {
        if (!StockMarketConfig.ENABLED.get()) {
            return;
        }
        for (StockDef def : data.defs().values()) {
            Quote quote = data.quote(def.symbol);
            if (MarketEngine.canMatch(def, quote)) {
                matchSymbol(server, data, def, quote);
            }
        }
    }

    static void matchSymbol(MinecraftServer server, StockMarketSavedData data, StockDef def, Quote quote) {
        if (!MarketEngine.canMatch(def, quote)) {
            return;
        }
        List<Order> open = data.openOrdersOf(def.symbol);
        if (open.isEmpty()) {
            return;
        }
        open.sort((a, b) -> {
            if (a.isBidOrder() != b.isBidOrder()) {
                return a.isBidOrder() ? -1 : 1;
            }
            return a.isBidOrder() ? Long.compare(b.price, a.price) : Long.compare(a.price, b.price);
        });
        long nowMs = MarketEngine.nowMillis();
        int minHoldSec = StockMarketConfig.realFeedMinHoldSeconds();
        int realSpreadBps = StockMarketConfig.realFeedSpreadBps();
        for (Order order : open) {
            if (order.state != Order.State.OPEN) {
                continue;
            }
            if (def.isRealFeed() && (order.action == Order.Action.SELL || order.action == Order.Action.COVER)) {
                Position ownerPos = data.positionOrNull(order.owner, def.symbol);
                if (RealFeedPolicy.holdCooldownRemainingSeconds(def, ownerPos, order.action, nowMs, minHoldSec) > 0L) {
                    continue;
                }
            }
            boolean bidSide = order.isBidOrder();
            long matchPrice;
            if (def.isRealFeed()) {
                matchPrice = bidSide
                        ? (quote.askPrices[0] > 0L ? quote.askPrices[0]
                                : RealFeedPolicy.realFeedAsk1(quote.price, realSpreadBps))
                        : (quote.bidPrices[0] > 0L ? quote.bidPrices[0]
                                : RealFeedPolicy.realFeedBid1(quote.price, realSpreadBps));
            } else {
                matchPrice = quote.price;
            }
            boolean crosses = bidSide ? order.price >= matchPrice : order.price <= matchPrice;
            if (crosses) {
                fill(server, data, order, matchPrice, def, quote);
            }
        }
        MarketMakerEngine.rebuildOrderBook(data, def, quote);
    }

    private static void fill(MinecraftServer server, StockMarketSavedData data, Order order, long priceMicro,
            StockDef def, Quote quote) {
        long qtyMicro = order.remaining();
        if (qtyMicro <= 0L) {
            order.state = Order.State.FILLED;
            return;
        }
        Position position = data.position(order.owner, order.symbol);
        long maxPos = StockMarketConfig.maxPositionMicro();
        long fee;
        long totalCoins;

        switch (order.action) {
            case BUY -> {
                long room = maxPos - position.quantity;
                if (room <= 0L) {
                    release(data, order, Order.State.CANCELLED);
                    notify(server, order.owner, Component.translatable("msg.stock.order_cancelled_limit"));
                    return;
                }
                qtyMicro = Math.min(qtyMicro, room);
                totalCoins = PriceMath.buyCoinsCeil(priceMicro, qtyMicro);
                if (totalCoins <= 0L) {
                    return;
                }
                fee = StockMarketConfig.fee(totalCoins);
                long escrowPart = proportional(order.escrow, Math.max(1L, order.remaining()), qtyMicro);
                long actual = saturatedAdd(totalCoins, fee);
                if (escrowPart < actual && !debit(order.owner, actual - escrowPart, "股市买多补扣 " + order.symbol)) {
                    release(data, order, Order.State.CANCELLED);
                    notify(server, order.owner, Component.translatable("msg.stock.order_cancelled_limit"));
                    return;
                }
                order.escrow = Math.max(0L, order.escrow - escrowPart);
                if (escrowPart > actual) {
                    credit(order.owner, escrowPart - actual, "股市买多差额退回 " + order.symbol);
                }
                position.quantity += qtyMicro;
                position.cost = saturatedAdd(position.cost, actual);
                position.lastLongOpenAt = MarketEngine.nowMillis();
            }
            case SELL -> {
                qtyMicro = Math.min(qtyMicro, position.quantity);
                if (qtyMicro <= 0L) {
                    release(data, order, Order.State.CANCELLED);
                    return;
                }
                totalCoins = PriceMath.sellCoinsFloor(priceMicro, qtyMicro);
                fee = StockMarketConfig.fee(totalCoins);
                long proceeds = totalCoins - fee;
                if (totalCoins <= 0L || proceeds <= 0L) {
                    return;
                }
                long costRemoved = proportional(position.cost, position.quantity, qtyMicro);
                position.quantity = Math.max(0L, position.quantity - qtyMicro);
                position.locked = Math.max(0L, position.locked - qtyMicro);
                position.cost = Math.max(0L, position.cost - costRemoved);
                order.escrow = Math.max(0L, order.escrow - qtyMicro);
                credit(order.owner, proceeds,
                        "股市限价平多成交 " + order.symbol + " ×" + PriceMath.formatQty(qtyMicro));
            }
            case SHORT -> {
                long room = maxPos - position.shortQuantity;
                if (room <= 0L) {
                    release(data, order, Order.State.CANCELLED);
                    return;
                }
                qtyMicro = Math.min(qtyMicro, room);
                long entryProceeds = PriceMath.sellCoinsFloor(priceMicro, qtyMicro);
                long margin = PriceMath.buyCoinsCeil(priceMicro, qtyMicro);
                if (entryProceeds <= 0L || margin <= 0L) {
                    return;
                }
                totalCoins = entryProceeds;
                fee = StockMarketConfig.fee(margin);
                long escrowPart = proportional(order.escrow, Math.max(1L, order.remaining()), qtyMicro);
                long need = saturatedAdd(margin, fee);
                if (escrowPart < need && !debit(order.owner, need - escrowPart, "股市卖空补足保证金 " + order.symbol)) {
                    release(data, order, Order.State.CANCELLED);
                    notify(server, order.owner, Component.translatable("msg.stock.order_cancelled_limit"));
                    return;
                }
                order.escrow = Math.max(0L, order.escrow - escrowPart);
                if (escrowPart > need) {
                    credit(order.owner, escrowPart - need, "股市卖空保证金差额退回 " + order.symbol);
                }
                position.shortQuantity += qtyMicro;
                position.shortProceeds = saturatedAdd(position.shortProceeds, entryProceeds);
                position.shortMargin = saturatedAdd(position.shortMargin, margin);
                position.lastShortOpenAt = MarketEngine.nowMillis();
            }
            case COVER -> {
                qtyMicro = Math.min(qtyMicro, position.shortQuantity);
                if (qtyMicro <= 0L) {
                    release(data, order, Order.State.CANCELLED);
                    return;
                }
                totalCoins = PriceMath.buyCoinsCeil(priceMicro, qtyMicro);
                if (totalCoins <= 0L) {
                    return;
                }
                fee = StockMarketConfig.fee(totalCoins);
                long entryProceeds = proportional(position.shortProceeds, position.shortQuantity, qtyMicro);
                long marginReleased = proportional(position.shortMargin, position.shortQuantity, qtyMicro);
                long pnl = entryProceeds - totalCoins;
                long payout = Math.max(0L, marginReleased + pnl - fee);
                position.shortQuantity = Math.max(0L, position.shortQuantity - qtyMicro);
                position.shortLocked = Math.max(0L, position.shortLocked - qtyMicro);
                position.shortProceeds = Math.max(0L, position.shortProceeds - entryProceeds);
                position.shortMargin = Math.max(0L, position.shortMargin - marginReleased);
                order.escrow = Math.max(0L, order.escrow - qtyMicro);
                credit(order.owner, payout,
                        "股市限价平空结算 " + order.symbol + " ×" + PriceMath.formatQty(qtyMicro));
            }
            default -> {
                return;
            }
        }

        data.fund += fee;
        order.filled += qtyMicro;
        order.traded = saturatedAdd(order.traded, totalCoins);
        order.execPrice = priceMicro;
        order.state = order.filled >= order.quantity ? Order.State.FILLED : Order.State.OPEN;
        quote.trade(priceMicro, barVolumeOf(qtyMicro));
        MarketEngine.applyImpact(data, def, quote, qtyMicro, order.isBidOrder());
        data.revision++;
        data.markDirty();

        notify(server, order.owner, Component.translatable("msg.stock.order_filled",
                order.symbol, PriceMath.formatQty(qtyMicro), totalCoins));
        ServerPlayer online = server.getPlayerList().getPlayer(order.owner);
        if (online != null) {
            StockServer.sendSnapshot(online);
        }
    }

    /** 空单强平巡检：当股价相对空单开仓均价涨幅超过强平线（默认 +85%）时自动平空返还剩余保证金。 */
    static void checkShortLiquidations(MinecraftServer server, StockMarketSavedData data) {
        int liqBps = StockMarketConfig.SHORT_LIQUIDATION_BPS.get();
        for (Map.Entry<UUID, Map<String, Position>> ownerEntry : data.allPositions().entrySet()) {
            UUID owner = ownerEntry.getKey();
            for (Map.Entry<String, Position> posEntry : ownerEntry.getValue().entrySet()) {
                String symbol = posEntry.getKey();
                Position pos = posEntry.getValue();
                if (pos.shortQuantity <= 0L) {
                    continue;
                }
                Quote quote = data.quote(symbol);
                if (quote == null) {
                    continue;
                }
                StockDef def = data.def(symbol);
                if (def != null && def.isRealFeed() && MarketEngine.liveFeedStatus(def, quote) != FeedStatus.LIVE) {
                    continue;
                }
                long avgEntry = Math.max(1L, pos.averageShortPrice());
                long riseBps = BigInteger.valueOf(quote.price - avgEntry)
                        .multiply(BigInteger.valueOf(10_000L))
                        .divide(BigInteger.valueOf(avgEntry))
                        .longValue();
                if (riseBps >= liqBps) {
                    long qty = pos.shortQuantity;
                    long coverCost = Math.max(1L, PriceMath.buyCoinsCeil(quote.price, qty));
                    long fee = StockMarketConfig.fee(coverCost);
                    long pnl = pos.shortProceeds - coverCost;
                    long remain = Math.max(0L, pos.shortMargin + pnl - fee);
                    pos.shortQuantity = 0L;
                    pos.shortLocked = 0L;
                    pos.shortProceeds = 0L;
                    pos.shortMargin = 0L;
                    if (remain > 0L) {
                        credit(owner, remain, "股市空单强平退回保证金 " + symbol);
                    }
                    notify(server, owner, Component.translatable("msg.stock.short_liquidated",
                            symbol, PriceMath.formatQty(qty), remain));
                    ServerPlayer online = server.getPlayerList().getPlayer(owner);
                    if (online != null) {
                        StockServer.sendSnapshot(online);
                    }
                }
            }
        }
    }

    static void expireOrders(MinecraftServer server, StockMarketSavedData data) {
        long now = MarketEngine.nowMillis();
        for (Order order : new ArrayList<>(data.orders())) {
            if (order.state != Order.State.OPEN || order.expireAt <= 0L || now < order.expireAt) {
                continue;
            }
            release(data, order, Order.State.EXPIRED);
            data.revision++;
            data.markDirty();
            notify(server, order.owner, Component.translatable("msg.stock.order_expired", order.symbol));
            ServerPlayer online = server.getPlayerList().getPlayer(order.owner);
            if (online != null) {
                StockServer.sendSnapshot(online);
            }
        }
    }

    private static boolean tradable(ServerPlayer player, StockDef def, Quote quote, boolean marketOrder, long nonce) {
        if (!StockMarketConfig.ENABLED.get()) {
            StockServer.reply(player, nonce, false, "msg.stock.closed");
            return false;
        }
        if (def.halted) {
            StockServer.reply(player, nonce, false, "msg.stock.halted");
            return false;
        }
        if (def.isRealFeed()) {
            if (!StockMarketConfig.realFeedEnabled()) {
                StockServer.reply(player, nonce, false, "msg.stock.feed_disabled");
                return false;
            }
            FeedStatus status = MarketEngine.liveFeedStatus(def, quote);
            if (status.blocksLimitOrder()) {
                StockServer.reply(player, nonce, false, "msg.stock.feed_stale_paused", def.symbol);
                return false;
            }
            if (marketOrder && status.blocksMarketOrder()) {
                StockServer.reply(player, nonce, false, "msg.stock.feed_market_closed", def.symbol);
                return false;
            }
            return true;
        }
        if (!MarketEngine.sessionOpen()) {
            StockServer.reply(player, nonce, false, "msg.stock.session_closed");
            return false;
        }
        return true;
    }

    static void record(UUID owner, StockMarketSavedData data, String symbol, Order.Action action, long priceMicro,
            long qtyMicro, long totalCoins, long escrow, boolean market, Order.State state) {
        Order order = new Order();
        order.id = data.allocateOrderId();
        order.owner = owner;
        order.symbol = symbol;
        order.action = action;
        order.buy = action == Order.Action.BUY || action == Order.Action.COVER;
        order.price = priceMicro;
        order.execPrice = state == Order.State.FILLED ? priceMicro : 0L;
        order.quantity = qtyMicro;
        order.filled = state == Order.State.FILLED ? qtyMicro : 0L;
        order.traded = totalCoins;
        order.escrow = escrow;
        order.createdAt = MarketEngine.nowMillis();
        order.market = market;
        order.state = state;
        data.addOrder(order);
    }

    private static long barVolumeOf(long qtyMicro) {
        return Math.max(1L, (qtyMicro + PriceMath.QTY_SCALE / 2L) / PriceMath.QTY_SCALE);
    }

    static long proportional(long totalAmount, long totalQuantity, long partQuantity) {
        if (totalQuantity <= 0L || partQuantity <= 0L || totalAmount <= 0L) {
            return 0L;
        }
        return BigInteger.valueOf(totalAmount)
                .multiply(BigInteger.valueOf(partQuantity))
                .divide(BigInteger.valueOf(totalQuantity))
                .longValue();
    }

    static boolean credit(UUID target, long amount, String reason) {
        if (amount <= 0L) {
            return true;
        }
        if (tryCredit(target, amount, reason)) {
            return true;
        }
        MinecraftServer server = StockMarketMod.currentServer();
        if (server != null) {
            StockMarketSavedData.get(server).addPendingPayout(target, amount);
            return true;
        }
        return false;
    }

    static void retryPendingPayouts(StockMarketSavedData data) {
        if (data.pendingPayouts().isEmpty()) {
            return;
        }
        var iterator = data.pendingPayouts().entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            if (entry.getValue() <= 0L || tryCredit(entry.getKey(), entry.getValue(), "股市待补发款")) {
                iterator.remove();
                data.markDirty();
            }
        }
    }

    private static boolean tryCredit(UUID target, long amount, String reason) {
        if (amount <= 0L) {
            return true;
        }
        ApiResult<Long> result = ModuleShopApi.economy().add(target, amount, reason);
        if (result.isOk()) {
            return true;
        }
        if (result.code() == ApiErrorCode.LIMIT_EXCEEDED) {
            return ModuleShopApi.mail().sendMoneyMail(target, amount, "股市", reason).isOk();
        }
        return false;
    }

    static boolean debit(UUID target, long amount, String reason) {
        if (amount <= 0L) {
            return true;
        }
        ApiResult<Long> result = ModuleShopApi.economy().take(target, amount, reason);
        return result.isOk();
    }

    static void notify(MinecraftServer server, UUID target, Component message) {
        ServerPlayer player = server.getPlayerList().getPlayer(target);
        if (player != null) {
            player.sendSystemMessage(message);
        }
    }

    static long safeMultiply(long a, long b) {
        if (a <= 0L || b <= 0L || a > Long.MAX_VALUE / b) {
            return -1L;
        }
        return a * b;
    }

    static long saturatedAdd(long a, long b) {
        long sum = a + b;
        return sum < 0L ? Long.MAX_VALUE : sum;
    }
}
