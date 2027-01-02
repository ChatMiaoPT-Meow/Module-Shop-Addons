package cn.autoforged.module_shop_stock.server;

import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop.api.view.BalanceView;
import cn.autoforged.module_shop_stock.StockMarketConfig;
import cn.autoforged.module_shop_stock.data.StockMarketSavedData;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import cn.autoforged.module_shop_stock.network.StockMarketNetwork;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * v3.0 请求路由与协议载荷（定点价格 priceMicro / 碎股 qtyMicro / 按金额下单 / 真实市场成交量 / 单字段实盘识别）。
 */
public final class StockServer {
    private static final Map<UUID, Long> SUBSCRIBERS = new LinkedHashMap<>();
    private static final Map<UUID, Long> LAST_SNAPSHOT = new LinkedHashMap<>();
    private static final long SUBSCRIBE_TTL_MS = 90_000L;
    /** 市价单防极端跳空容忍阈值（100 bps = 1%），避免 0.01 实时跳动误拒正常点击。 */
    private static final long MARKET_SLIPPAGE_TOLERANCE_BPS = 100L;

    private StockServer() {
    }

    private static boolean throttled(Map<UUID, Long> map, UUID player, long windowMs) {
        long now = System.currentTimeMillis();
        Long last = map.get(player);
        if (last != null && now - last < windowMs) {
            return true;
        }
        map.put(player, now);
        if (map.size() > 256) {
            map.entrySet().removeIf(entry -> now - entry.getValue() > 60_000L);
        }
        return false;
    }

    public static void handleRequest(ServerPlayer player, CompoundTag tag) {
        MinecraftServer server = player.level().getServer();
        StockMarketSavedData data = StockMarketSavedData.get(server);
        switch (tag.getStringOr("type", "")) {
            case "snapshot" -> {
                subscribe(player);
                if (!throttled(LAST_SNAPSHOT, player.getUUID(), 300L)) {
                    sendSnapshot(player);
                }
            }
            case "chart" -> ChartService.handle(player, data, tag);
            case "trade" -> trade(player, data, tag);
            case "cancel" -> {
                TradeService.cancel(player, data, tag.getLongOr("orderId", 0L), tag.getLongOr("nonce", 0L));
                sendSnapshot(player);
            }
            case "watch" -> {
                String symbol = tag.getStringOr("symbol", "");
                if (data.def(symbol) != null) {
                    data.toggleWatch(player.getUUID(), symbol);
                    data.revision++;
                    data.markDirty();
                }
                sendSnapshot(player);
            }
            case "board" -> sendBoard(player, data, server);
            case "admin" -> {
                if (Commands.LEVEL_GAMEMASTERS.check(player.permissions())) {
                    sendAdminData(player, data);
                } else {
                    reply(player, 0L, false, "msg.stock.no_permission");
                }
            }
            case "adminAction" -> AdminService.handle(player, server, data, tag, tag.getLongOr("nonce", 0L));
            case "heartbeat" -> subscribe(player);
            default -> {
            }
        }
    }

    private static void trade(ServerPlayer player, StockMarketSavedData data, CompoundTag tag) {
        String symbol = tag.getStringOr("symbol", "");
        StockDef def = data.def(symbol);
        long nonce = tag.getLongOr("nonce", 0L);
        if (def == null) {
            reply(player, nonce, false, "msg.stock.unknown_symbol", symbol);
            sendSnapshot(player);
            return;
        }
        Quote quote = MarketEngine.quoteOf(data, def);
        Order.Action action = switch (tag.getStringOr("side", "")) {
            case "sell" -> Order.Action.SELL;
            case "short" -> Order.Action.SHORT;
            case "cover" -> Order.Action.COVER;
            default -> Order.Action.BUY;
        };
        long amountCoins = tag.getLongOr("amountCoins", 0L);
        long qtyMicro = tag.contains("qtyMicro") ? tag.getLongOr("qtyMicro", 0L) : tag.getLongOr("quantity", 0L);
        boolean limitKind = "limit".equals(tag.getStringOr("kind", ""));

        if (limitKind) {
            long limitPriceMicro = tag.getLongOr("price", 0L);
            if (amountCoins > 0L) {
                TradeService.limitByAmount(player, data, def, quote, action, amountCoins, limitPriceMicro, nonce);
            } else {
                TradeService.limit(player, data, def, quote, action, qtyMicro, limitPriceMicro, nonce);
            }
        } else {
            boolean realBlocked = def.isRealFeed()
                    && (!StockMarketConfig.realFeedEnabled()
                            || MarketEngine.liveFeedStatus(def, quote).blocksMarketOrder());
            long expected = tag.getLongOr("expectedPrice", 0L);
            if (!realBlocked && expected > 0L && exceedsSlippageTolerance(expected, quote.price)) {
                reply(player, nonce, false, "msg.stock.price_changed");
                sendSnapshot(player);
                return;
            }
            if (amountCoins > 0L) {
                TradeService.marketByAmount(player, data, def, quote, action, amountCoins, nonce);
            } else {
                TradeService.market(player, data, def, quote, action, qtyMicro, nonce);
            }
        }
        sendSnapshot(player);
    }

    static boolean exceedsSlippageTolerance(long expectedPriceMicro, long currentPriceMicro) {
        if (expectedPriceMicro <= 0L || currentPriceMicro <= 0L) {
            return false;
        }
        long diff = Math.abs(expectedPriceMicro - currentPriceMicro);
        return diff * 10_000L > MARKET_SLIPPAGE_TOLERANCE_BPS * currentPriceMicro;
    }

    public static void sendSnapshot(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        StockMarketSavedData data = StockMarketSavedData.get(server);
        CompoundTag out = baseTag("snapshot", data);
        out.putBoolean("admin", Commands.LEVEL_GAMEMASTERS.check(player.permissions()));
        out.putLong("priceScaleFactor", PriceMath.PRICE_SCALE);
        out.putLong("qtyScaleFactor", PriceMath.QTY_SCALE);
        out.putInt("maxTradeQuantity", StockMarketConfig.MAX_TRADE_QUANTITY.get());
        out.putLong("maxTradeQtyMicro", StockMarketConfig.maxTradeQtyMicro());
        out.putInt("maxOpenOrders", StockMarketConfig.MAX_OPEN_ORDERS.get());
        out.putLong("maxPosition", StockMarketConfig.MAX_POSITION.get());
        out.putLong("maxPositionMicro", StockMarketConfig.maxPositionMicro());
        out.putInt("feeBps", StockMarketConfig.FEE_BPS.get());
        out.putLong("minFee", StockMarketConfig.MIN_FEE.get());
        out.putLong("fund", data.fund);
        out.putInt("barSeconds", StockMarketConfig.BAR_SECONDS.get());
        out.putBoolean("realFeedEnabled", StockMarketConfig.realFeedEnabled());
        out.putInt("realFeedMinHoldSeconds", StockMarketConfig.realFeedMinHoldSeconds());
        out.putInt("realFeedSpreadBps", StockMarketConfig.realFeedSpreadBps());

        BalanceView balance = ModuleShopApi.economy().balanceView(player.getUUID());
        String currency = ModuleShopApi.economy().currencyName();
        if (currency == null || currency.isBlank()) {
            currency = balance == null || balance.currencyName() == null ? "" : balance.currencyName();
        }
        out.putLong("balance", balance == null ? 0L : balance.balance());
        out.putString("currency", currency);

        out.put("defs", defsTag(data));
        out.put("quotes", quotesTag(data, false));
        out.put("positions", positionsTag(data, player.getUUID()));
        out.put("orders", ordersTag(data.recentOrders(player.getUUID(), 18)));
        ListTag watch = new ListTag();
        for (String symbol : data.watchlist(player.getUUID())) {
            watch.add(StringTag.valueOf(symbol));
        }
        out.put("watch", watch);
        StockMarketNetwork.sendToPlayer(player, out);
    }

    public static void broadcastMarket(MinecraftServer server, StockMarketSavedData data) {
        long now = System.currentTimeMillis();
        SUBSCRIBERS.entrySet().removeIf(entry -> now - entry.getValue() > SUBSCRIBE_TTL_MS);
        if (SUBSCRIBERS.isEmpty()) {
            return;
        }
        CompoundTag template = baseTag("market", data);
        template.put("quotes", quotesTag(data, true));
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (SUBSCRIBERS.containsKey(player.getUUID())) {
                CompoundTag message = template.copy();
                ChartService.attachDelta(message, player.getUUID(), data);
                StockMarketNetwork.sendToPlayer(player, message);
            }
        }
    }

    public static void afterAdminChange(MinecraftServer server, StockMarketSavedData data) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendSnapshot(player);
            if (Commands.LEVEL_GAMEMASTERS.check(player.permissions())) {
                sendAdminData(player, data);
            }
        }
        broadcastMarket(server, data);
    }

    private static void subscribe(ServerPlayer player) {
        SUBSCRIBERS.put(player.getUUID(), System.currentTimeMillis());
    }

    public static void clearSubscribers() {
        SUBSCRIBERS.clear();
        ChartService.clear();
    }

    private static void sendBoard(ServerPlayer player, StockMarketSavedData data, MinecraftServer server) {
        List<long[]> values = new ArrayList<>();
        List<UUID> owners = new ArrayList<>();
        for (Map.Entry<UUID, Map<String, Position>> entry : data.allPositions().entrySet()) {
            long cost = 0L;
            long value = 0L;
            for (Map.Entry<String, Position> held : entry.getValue().entrySet()) {
                Position position = held.getValue();
                if (position.isEmpty()) {
                    continue;
                }
                Quote quote = data.quote(held.getKey());
                if (quote != null) {
                    if (position.quantity > 0L) {
                        cost = TradeService.saturatedAdd(cost, position.cost);
                        long longVal = Math.max(0L, PriceMath.sellCoinsFloor(quote.price, position.quantity));
                        value = TradeService.saturatedAdd(value, longVal);
                    }
                    if (position.shortQuantity > 0L) {
                        cost = TradeService.saturatedAdd(cost, position.shortMargin);
                        long coverCost = Math.max(0L, PriceMath.buyCoinsCeil(quote.price, position.shortQuantity));
                        long shortVal = Math.max(0L, position.shortMargin + (position.shortProceeds - coverCost));
                        value = TradeService.saturatedAdd(value, shortVal);
                    }
                }
            }
            if (cost > 0L) {
                owners.add(entry.getKey());
                values.add(new long[]{value, cost});
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < owners.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparingLong((Integer i) -> {
            long[] pair = values.get(i);
            return pair[1] <= 0L ? Long.MIN_VALUE : (pair[0] - pair[1]) * 10_000L / pair[1];
        }).reversed());

        CompoundTag out = new CompoundTag();
        out.putString("type", "board");
        ListTag rows = new ListTag();
        int limit = Math.min(20, order.size());
        for (int i = 0; i < limit; i++) {
            int index = order.get(i);
            long[] pair = values.get(index);
            CompoundTag row = new CompoundTag();
            row.putString("name", nameOf(server, owners.get(index)));
            row.putLong("value", pair[0]);
            row.putLong("cost", pair[1]);
            row.putLong("pct", pair[1] <= 0L ? 0L : (pair[0] - pair[1]) * 10_000L / pair[1]);
            row.putBoolean("me", owners.get(index).equals(player.getUUID()));
            rows.add(row);
        }
        out.put("rows", rows);
        out.putLong("fund", data.fund);
        StockMarketNetwork.sendToPlayer(player, out);
    }

    private static void sendAdminData(ServerPlayer player, StockMarketSavedData data) {
        CompoundTag out = new CompoundTag();
        out.putString("type", "admin");
        ListTag stocks = new ListTag();
        int legacySimulated = 0;
        int prunableSimulated = 0;
        for (StockDef def : data.defs().values()) {
            Quote quote = data.quote(def.symbol);
            int holders = data.holderCount(def.symbol);
            int openOrderCount = data.openOrdersOf(def.symbol).size();
            if (!def.isRealFeed()) {
                legacySimulated++;
                if (holders == 0 && openOrderCount == 0) {
                    prunableSimulated++;
                }
            }
            CompoundTag item = new CompoundTag();
            item.putString("symbol", def.symbol);
            item.putString("name", def.name);
            item.putString("sector", def.sector);
            item.putLong("base", def.basePrice);
            item.putDouble("vol", def.volatility);
            item.putLong("depth", def.depth);
            item.putBoolean("enabled", def.enabled);
            item.putBoolean("halted", def.halted);
            item.putInt("holders", holders);
            item.putInt("orders", openOrderCount);
            item.putLong("price", quote == null ? def.basePrice : quote.price);
            item.putLong("marketVolume", quote == null ? 0L : quote.marketVolume);
            item.putString("priceSource", (def.priceSource == null ? PriceSource.SIMULATED : def.priceSource).name());
            item.putString("externalSymbol", def.externalSymbol == null ? "" : def.externalSymbol);
            item.putDouble("priceScale", def.priceScale);
            item.putString("providerOverride", def.providerOverride == null ? "auto" : def.providerOverride);
            FeedStatus fs = quote == null || quote.feedStatus == null
                    ? (def.isRealFeed() ? FeedStatus.STALE_PAUSED : FeedStatus.SIMULATED)
                    : quote.feedStatus;
            item.putString("feedStatus", fs.name());
            item.putLong("lastFeedEpochSec", quote == null ? 0L : quote.lastFeedEpochSec);
            item.putDouble("rawExternalPrice", quote == null ? 0.0D : quote.rawExternalPrice);
            item.putString("feedProviderName", quote == null || quote.feedProviderName == null ? "" : quote.feedProviderName);
            stocks.add(item);
        }
        out.putInt("legacySimulatedCount", legacySimulated);
        out.putInt("prunableSimulatedCount", prunableSimulated);
        out.put("stocks", stocks);
        ListTag audit = new ListTag();
        List<cn.autoforged.module_shop_stock.market.AuditEntry> entries = data.audit();
        for (int i = entries.size() - 1; i >= 0 && audit.size() < 20; i--) {
            CompoundTag item = new CompoundTag();
            item.putLong("time", entries.get(i).time);
            item.putString("actor", entries.get(i).actor);
            item.putString("action", entries.get(i).action);
            item.putString("detail", entries.get(i).detail);
            audit.add(item);
        }
        out.put("audit", audit);
        StockMarketNetwork.sendToPlayer(player, out);
    }

    public static void sendFeedTest(ServerPlayer player, CompoundTag feedTestTag) {
        StockMarketNetwork.sendToPlayer(player, feedTestTag);
    }

    private static String nameOf(MinecraftServer server, UUID uuid) {
        ServerPlayer online = server.getPlayerList().getPlayer(uuid);
        if (online != null) {
            return online.getGameProfile().name();
        }
        var cache = server.services().nameToIdCache();
        if (cache != null) {
            var resolved = cache.get(uuid);
            if (resolved.isPresent()) {
                return resolved.get().name();
            }
        }
        return uuid.toString().substring(0, 8);
    }

    private static CompoundTag baseTag(String type, StockMarketSavedData data) {
        CompoundTag out = new CompoundTag();
        out.putString("type", type);
        out.putBoolean("enabled", StockMarketConfig.ENABLED.get());
        out.putBoolean("session", MarketEngine.sessionOpen());
        out.putLong("revision", data.revision);
        out.putLong("index", data.index);
        List<Long> history = data.indexHistory();
        long previous = history.size() >= 2 ? history.get(history.size() - 2) : data.index;
        out.putLong("indexPrev", previous);
        out.putString("newsSymbol", data.lastNewsSymbol == null ? "" : data.lastNewsSymbol);
        out.putInt("newsImpact", data.lastNewsImpact);
        out.putString("newsText", data.lastNewsText == null ? "" : data.lastNewsText);
        out.putLong("newsAt", data.lastNewsAt);
        ListTag feed = new ListTag();
        for (CompoundTag item : data.newsFeed) {
            feed.add(item.copy());
        }
        out.put("newsFeed", feed);
        return out;
    }

    private static ListTag defsTag(StockMarketSavedData data) {
        ListTag list = new ListTag();
        for (StockDef def : data.defs().values()) {
            CompoundTag item = new CompoundTag();
            item.putString("symbol", def.symbol);
            item.putString("name", def.name);
            if (def.nameKey != null) {
                item.putString("nameKey", def.nameKey);
            }
            item.putString("sector", def.sector);
            item.putLong("base", def.basePrice);
            item.putDouble("vol", def.volatility);
            item.putLong("depth", def.depth);
            item.putBoolean("enabled", def.enabled);
            item.putBoolean("halted", def.halted);
            item.putString("priceSource", (def.priceSource == null ? PriceSource.SIMULATED : def.priceSource).name());
            item.putString("externalSymbol", def.externalSymbol == null ? "" : def.externalSymbol);
            item.putDouble("priceScale", def.priceScale);
            item.putString("providerOverride", def.providerOverride == null ? "auto" : def.providerOverride);
            list.add(item);
        }
        return list;
    }

    private static ListTag quotesTag(StockMarketSavedData data, boolean lean) {
        ListTag list = new ListTag();
        for (StockDef def : data.defs().values()) {
            Quote quote = MarketEngine.quoteOf(data, def);
            CompoundTag item = new CompoundTag();
            item.putString("symbol", def.symbol);
            item.putLong("price", quote.price);
            item.putLong("prev", quote.prevPrice);
            item.putLong("volume", quote.volume);
            item.putLong("marketVolume", quote.marketVolume);
            item.putLongArray("bp", quote.bidPrices);
            item.putLongArray("bv", quote.bidVolumes);
            item.putLongArray("ap", quote.askPrices);
            item.putLongArray("av", quote.askVolumes);
            if (!lean || def.isRealFeed()) {
                item.putLong("prevClose", quote.prevClose);
                item.putLong("dayOpen", quote.dayOpen);
                item.putLong("dayHigh", quote.dayHigh);
                item.putLong("dayLow", quote.dayLow);
            }
            if (def.isRealFeed()) {
                FeedStatus fs = quote.feedStatus == null ? FeedStatus.STALE_PAUSED : quote.feedStatus;
                item.putString("feedStatus", fs.name());
                item.putLong("lastFeedEpochSec", quote.lastFeedEpochSec);
                item.putDouble("rawExternalPrice", quote.rawExternalPrice);
                item.putString("feedProviderName", quote.feedProviderName == null ? "" : quote.feedProviderName);
            } else if (!lean) {
                item.putString("feedStatus", FeedStatus.SIMULATED.name());
            }
            list.add(item);
        }
        return list;
    }

    private static ListTag positionsTag(StockMarketSavedData data, UUID owner) {
        ListTag list = new ListTag();
        for (Map.Entry<String, Position> entry : data.positions(owner).entrySet()) {
            Position position = entry.getValue();
            if (position.isEmpty()) {
                continue;
            }
            CompoundTag item = new CompoundTag();
            item.putString("symbol", entry.getKey());
            item.putLong("quantity", position.quantity);
            item.putLong("locked", position.locked);
            item.putLong("cost", position.cost);
            item.putLong("avgCostMicro", position.averageCost());
            item.putLong("shortQuantity", position.shortQuantity);
            item.putLong("shortLocked", position.shortLocked);
            item.putLong("shortProceeds", position.shortProceeds);
            item.putLong("shortMargin", position.shortMargin);
            item.putLong("avgShortPriceMicro", position.averageShortPrice());
            if (position.lastLongOpenAt > 0L) {
                item.putLong("lastLongOpenAt", position.lastLongOpenAt);
            }
            if (position.lastShortOpenAt > 0L) {
                item.putLong("lastShortOpenAt", position.lastShortOpenAt);
            }
            list.add(item);
        }
        return list;
    }

    private static ListTag ordersTag(List<Order> orders) {
        ListTag list = new ListTag();
        for (Order order : orders) {
            CompoundTag item = new CompoundTag();
            item.putLong("id", order.id);
            item.putString("symbol", order.symbol);
            item.putBoolean("buy", order.buy);
            item.putString("action", order.action.name());
            item.putBoolean("market", order.market);
            item.putLong("price", order.averagePrice());
            item.putLong("quantity", order.quantity);
            item.putLong("filled", order.filled);
            item.putString("state", order.state.name());
            item.putLong("createdAt", order.createdAt);
            item.putLong("expireAt", order.expireAt);
            list.add(item);
        }
        return list;
    }

    public static void reply(ServerPlayer player, long nonce, boolean ok, String key, Object... args) {
        CompoundTag out = new CompoundTag();
        out.putString("type", "result");
        out.putLong("nonce", nonce);
        out.putBoolean("ok", ok);
        out.putString("message", key);
        ListTag values = new ListTag();
        for (Object arg : args) {
            values.add(StringTag.valueOf(String.valueOf(arg)));
        }
        out.put("args", values);
        StockMarketNetwork.sendToPlayer(player, out);
    }
}
