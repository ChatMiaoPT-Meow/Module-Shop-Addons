package cn.autoforged.module_shop_stock.server;

import cn.autoforged.module_shop_stock.StockMarket;
import cn.autoforged.module_shop_stock.StockMarketConfig;
import cn.autoforged.module_shop_stock.data.StockMarketSavedData;
import cn.autoforged.module_shop_stock.market.AuditEntry;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.Order;
import cn.autoforged.module_shop_stock.market.Position;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.RealFeedPresets;
import cn.autoforged.module_shop_stock.market.StockDef;
import cn.autoforged.module_shop_stock.market.bars.BarPeriod;
import cn.autoforged.module_shop_stock.market.feed.ExternalQuote;
import cn.autoforged.module_shop_stock.market.feed.FeedSymbolNormalizer;
import cn.autoforged.module_shop_stock.market.feed.RealFeedPolicy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * v3.0 管理员服务：支持单字段智能识别一键添加实盘标的（{@code autoAdd}/{@code testFeed}）、
 * 旧虚拟股批量安全清理（{@code pruneLegacySimulated}）及停复牌/上下市/分红/全量刷新。
 */
public final class AdminService {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_stock/admin");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int NAME_MAX = 24;
    private static final int SECTOR_MAX = 8;

    private AdminService() {
    }

    static void handle(ServerPlayer player, MinecraftServer server, StockMarketSavedData data, CompoundTag tag,
            long nonce) {
        if (!Commands.LEVEL_GAMEMASTERS.check(player.permissions())) {
            StockServer.reply(player, nonce, false, "msg.stock.no_permission");
            return;
        }
        String action = tag.getStringOr("action", "");
        switch (action) {
            case "autoAdd" -> autoAdd(player, server, data, tag, nonce);
            case "add" -> {
                String ext = tag.getStringOr("externalSymbol", "").trim();
                if (!ext.isEmpty() && (tag.getStringOr("name", "").trim().isEmpty()
                        || tag.getStringOr("symbol", "").trim().isEmpty()
                        || tag.getStringOr("base", "").trim().isEmpty())) {
                    autoAdd(player, server, data, tag, nonce);
                } else {
                    add(player, server, data, tag, nonce);
                }
            }
            case "edit" -> edit(player, server, data, tag, nonce);
            case "remove" -> remove(player, server, data, tag, nonce);
            case "toggleEnabled" -> toggleEnabled(player, server, data, tag, nonce);
            case "toggleHalt" -> toggleHalt(player, server, data, tag, nonce);
            case "news" -> news(player, server, data, tag, nonce);
            case "dividend" -> dividend(player, server, data, nonce);
            case "refreshFeed" -> refreshFeed(player, data, tag, nonce);
            case "testFeed" -> testFeed(player, server, tag, nonce);
            case "pruneLegacySimulated" -> pruneLegacySimulated(player, server, data, nonce);
            default -> StockServer.reply(player, nonce, false, "msg.stock.failed");
        }
    }

    // ------------------------------------------------------------------ 1-Field 智能一键添加实盘标的

    private static void autoAdd(ServerPlayer player, MinecraftServer server, StockMarketSavedData data,
            CompoundTag tag, long nonce) {
        if (!StockMarketConfig.realFeedEnabled()) {
            StockServer.reply(player, nonce, false, "msg.stock.feed_disabled");
            return;
        }
        String rawExt = tag.getStringOr("externalSymbol", "").trim();
        if (rawExt.isEmpty()) {
            StockServer.reply(player, nonce, false, "msg.stock.external_symbol_invalid");
            return;
        }
        ResolvedTarget resolved = resolveExternalTarget(rawExt, tag.getStringOr("priceSource", ""));
        if (resolved == null) {
            StockServer.reply(player, nonce, false, "msg.stock.external_symbol_invalid");
            return;
        }

        String rawSymbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        String finalSymbol = rawSymbol.isEmpty() ? resolved.suggestedSymbol() : rawSymbol;
        if (!StockMarket.isValidSymbol(finalSymbol)) {
            StockServer.reply(player, nonce, false, "msg.stock.symbol_invalid");
            return;
        }
        if (data.def(finalSymbol) != null) {
            StockServer.reply(player, nonce, false, "msg.stock.symbol_exists", finalSymbol);
            return;
        }
        String overrideName = tag.getStringOr("name", "").trim();
        if (overrideName.length() > NAME_MAX) {
            StockServer.reply(player, nonce, false, "msg.stock.name_invalid", NAME_MAX);
            return;
        }
        String overrideSector = tag.getStringOr("sector", "").trim();
        if (overrideSector.length() > SECTOR_MAX) {
            StockServer.reply(player, nonce, false, "msg.stock.sector_invalid", SECTOR_MAX);
            return;
        }
        String finalSector = overrideSector.isEmpty() ? resolved.sector() : overrideSector;
        String providerOverride = tag.getStringOr("providerOverride", "").trim();
        if (providerOverride.isEmpty()) {
            providerOverride = "auto";
        }

        UUID playerId = player.getUUID();
        String actorName = player.getGameProfile().name();
        String finalProviderOverride = providerOverride;
        LiveFeedService.testFeedAsync(resolved.priceSource(), resolved.externalSymbol(), 1.0D, finalProviderOverride,
                res -> server.execute(() -> {
                    ServerPlayer online = server.getPlayerList().getPlayer(playerId);
                    if (!res.ok() || res.quote() == null) {
                        if (online != null) {
                            String err = res.error() == null || res.error().isBlank() ? "timeout" : res.error();
                            StockServer.reply(online, nonce, false, "msg.stock.auto_add_failed",
                                    resolved.externalSymbol(), err);
                        }
                        return;
                    }
                    StockMarketSavedData liveData = StockMarketSavedData.get(server);
                    if (liveData.def(finalSymbol) != null) {
                        if (online != null) {
                            StockServer.reply(online, nonce, false, "msg.stock.symbol_exists", finalSymbol);
                        }
                        return;
                    }
                    ExternalQuote q = res.quote();
                    RealFeedPresets.Preset preset = RealFeedPresets.byExternalSymbol(resolved.externalSymbol());
                    String chosenName = chooseDisplayName(overrideName, q.displayName(), resolved.fallbackName(), finalSymbol);
                    String nameKey = (overrideName.isEmpty() && preset != null) ? preset.nameKey() : null;

                    long priceMicro = q.scaledPrice(1.0D);
                    long prevCloseMicro = q.scaledPrevClose(1.0D, priceMicro);
                    long dayOpenMicro = q.scaledDayOpen(1.0D, priceMicro);
                    long dayHighMicro = Math.max(priceMicro, q.scaledDayHigh(1.0D, priceMicro));
                    long dayLowMicro = Math.max(1L, Math.min(priceMicro, q.scaledDayLow(1.0D, priceMicro)));

                    StockDef def = new StockDef(finalSymbol, chosenName, nameKey, finalSector,
                            Math.max(1L, prevCloseMicro), 0.03D, 5_000L,
                            resolved.priceSource(), resolved.externalSymbol(), 1.0D, finalProviderOverride);
                    liveData.putDef(def);

                    Quote quote = liveData.ensureQuote(def, 1L, PriceMath.MAX_PRICE_MICRO);
                    quote.price = priceMicro;
                    quote.prevPrice = priceMicro;
                    quote.exact = priceMicro;
                    quote.fairPrice = priceMicro;
                    quote.prevClose = prevCloseMicro;
                    quote.dayOpen = dayOpenMicro;
                    quote.dayHigh = dayHighMicro;
                    quote.dayLow = dayLowMicro;
                    quote.rawExternalPrice = q.price();
                    quote.feedProviderName = q.providerName();
                    quote.marketVolume = q.marketVolumeLong();
                    quote.lastFeedEpochSec = q.fetchedEpochSec() > 0L
                            ? q.fetchedEpochSec() : System.currentTimeMillis() / 1000L;
                    quote.feedStatus = (resolved.priceSource() == PriceSource.REAL_STOCK && !q.marketOpen())
                            ? FeedStatus.MARKET_CLOSED : FeedStatus.LIVE;
                    quote.sample(System.currentTimeMillis() / 1000L,
                            StockMarketConfig.BAR_SECONDS.get(), StockMarketConfig.BAR_LIMIT.get());
                    MarketMakerEngine.rebuildOrderBook(liveData, def, quote);

                    // 先同步目标列表再写入刚拿到的新鲜快照，防止首跳短暂进入 STALE_PAUSED
                    LiveFeedService.syncTargets(liveData.defs().values());
                    LiveFeedService.seedLiveQuote(def.symbol, q);
                    LiveFeedService.requestBackfillIfNeeded(def, quote);

                    MarketEngine.recomputeIndex(liveData);
                    liveData.revision++;
                    liveData.markDirty();
                    audit(server, actorName, "autoAdd", def.logName()
                            + " [" + def.priceSource.name() + " " + def.externalSymbol + "] "
                            + PriceMath.formatPrice(priceMicro) + " (" + q.providerName() + ")");
                    if (online != null) {
                        StockServer.reply(online, nonce, true, "msg.stock.added",
                                finalSymbol, PriceMath.formatPrice(priceMicro));
                    }
                    StockServer.afterAdminChange(server, liveData);
                }));
    }

    private static void add(ServerPlayer player, MinecraftServer server, StockMarketSavedData data, CompoundTag tag,
            long nonce) {
        String symbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        if (!StockMarket.isValidSymbol(symbol)) {
            StockServer.reply(player, nonce, false, "msg.stock.symbol_invalid");
            return;
        }
        if (data.def(symbol) != null) {
            StockServer.reply(player, nonce, false, "msg.stock.symbol_exists", symbol);
            return;
        }
        StockDef def = readDef(symbol, null, tag, nonce, player);
        if (def == null) {
            return;
        }
        data.putDef(def);
        Quote quote = data.ensureQuote(def, StockMarketConfig.minPriceMicro(), StockMarketConfig.maxPriceMicro());
        quote.prevClose = quote.price;
        quote.dayOpen = quote.price;
        quote.dayHigh = quote.price;
        quote.dayLow = quote.price;
        if (def.isRealFeed()) {
            LiveFeedService.syncTargets(data.defs().values());
            LiveFeedService.requestBackfillIfNeeded(def, quote);
            LiveFeedService.triggerImmediateRefresh(def.symbol);
        }
        MarketEngine.recomputeIndex(data);
        data.revision++;
        data.markDirty();
        String sourceDesc = def.isRealFeed()
                ? " [" + def.priceSource.name() + " " + def.externalSymbol + "]"
                : "";
        audit(server, player, "add", def.logName() + " 基准价 " + PriceMath.formatPrice(def.basePrice) + sourceDesc);
        StockServer.reply(player, nonce, true, "msg.stock.added", symbol, PriceMath.formatPrice(def.basePrice));
        StockServer.afterAdminChange(server, data);
    }

    private static void edit(ServerPlayer player, MinecraftServer server, StockMarketSavedData data, CompoundTag tag,
            long nonce) {
        String symbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        StockDef existing = data.def(symbol);
        if (existing == null) {
            StockServer.reply(player, nonce, false, "msg.stock.unknown_symbol", symbol);
            return;
        }
        StockDef edited = readDef(symbol, existing, tag, nonce, player);
        if (edited == null) {
            return;
        }
        edited.enabled = existing.enabled;
        edited.halted = existing.halted;
        boolean feedChanged = existing.priceSource != edited.priceSource
                || !java.util.Objects.equals(existing.externalSymbol, edited.externalSymbol)
                || Double.compare(existing.priceScale, edited.priceScale) != 0
                || !java.util.Objects.equals(existing.providerOverride, edited.providerOverride);
        data.putDef(edited);

        Quote quote = data.quote(symbol);
        if (quote != null) {
            if (feedChanged) {
                LiveFeedService.invalidateSymbol(symbol);
                if (edited.isRealFeed()) {
                    quote.feedStatus = FeedStatus.STALE_PAUSED;
                    quote.rawExternalPrice = 0.0D;
                    quote.feedProviderName = "";
                    quote.lastFeedEpochSec = 0L;
                    quote.marketVolume = 0L;
                    for (BarPeriod period : BarPeriod.all()) {
                        quote.book.series(period).clear();
                    }
                } else {
                    quote.feedStatus = FeedStatus.SIMULATED;
                    quote.rawExternalPrice = 0.0D;
                    quote.feedProviderName = "";
                    quote.lastFeedEpochSec = 0L;
                    quote.marketVolume = 0L;
                }
            }
            if (!edited.isRealFeed()) {
                long min = MarketEngine.lowerBound(edited, quote);
                long max = MarketEngine.upperBound(edited, quote);
                long clamped = Math.max(min, Math.min(max, quote.price));
                if (clamped != quote.price) {
                    quote.moveTo(clamped);
                }
                quote.prevClose = Math.max(1L, Math.min(quote.prevClose, edited.basePrice * 4L));
            }
            MarketMakerEngine.rebuildOrderBook(data, edited, quote);
        }
        LiveFeedService.syncTargets(data.defs().values());
        if (edited.isRealFeed() && quote != null) {
            LiveFeedService.requestBackfillIfNeeded(edited, quote);
            LiveFeedService.triggerImmediateRefresh(symbol);
        }
        MarketEngine.recomputeIndex(data);
        data.revision++;
        data.markDirty();
        String sourceDesc = edited.isRealFeed()
                ? " [" + edited.priceSource.name() + " " + edited.externalSymbol + "]"
                : "";
        audit(server, player, "edit", edited.logName() + " 基准价 " + PriceMath.formatPrice(edited.basePrice) + sourceDesc);
        StockServer.reply(player, nonce, true, "msg.stock.updated", symbol);
        StockServer.afterAdminChange(server, data);
    }

    private static StockDef readDef(String symbol, @Nullable StockDef existing, CompoundTag tag, long nonce,
            ServerPlayer player) {
        String name = tag.getStringOr("name", "").trim();
        if (name.isEmpty() && existing != null) {
            name = existing.name;
        }
        if (name.isEmpty() || name.length() > NAME_MAX) {
            StockServer.reply(player, nonce, false, "msg.stock.name_invalid", NAME_MAX);
            return null;
        }
        String sector = tag.getStringOr("sector", "").trim();
        if (sector.isEmpty() && existing != null) {
            sector = existing.sector;
        }
        if (sector.length() > SECTOR_MAX) {
            StockServer.reply(player, nonce, false, "msg.stock.sector_invalid", SECTOR_MAX);
            return null;
        }

        String rawSource = tag.getStringOr("priceSource", "").trim();
        String rawExt = tag.getStringOr("externalSymbol", "").trim();
        PriceSource priceSource;
        String externalSymbol = "";
        double priceScale = 1.0D;
        String providerOverride = "auto";

        if (rawSource.isEmpty() && existing != null) {
            priceSource = existing.priceSource;
        } else if ("AUTO".equalsIgnoreCase(rawSource) && !rawExt.isEmpty()) {
            ResolvedTarget det = resolveExternalTarget(rawExt, "");
            if (det == null) {
                StockServer.reply(player, nonce, false, "msg.stock.external_symbol_invalid");
                return null;
            }
            priceSource = det.priceSource();
            externalSymbol = det.externalSymbol();
            if (sector.isEmpty()) {
                sector = det.sector();
            }
        } else {
            priceSource = PriceSource.parse(rawSource);
        }

        if (priceSource.isRealFeed()) {
            if (externalSymbol.isEmpty()) {
                String srcExt = rawExt.isEmpty() && existing != null ? existing.externalSymbol : rawExt;
                externalSymbol = FeedSymbolNormalizer.normalize(priceSource, srcExt);
            }
            if (externalSymbol.isEmpty()) {
                StockServer.reply(player, nonce, false, "msg.stock.external_symbol_invalid");
                return null;
            }
            double fallbackScale = (existing != null && existing.isRealFeed()) ? existing.priceScale : 1.0D;
            priceScale = readPriceScale(tag, fallbackScale);
            String rawOverride = tag.getStringOr("providerOverride", "").trim();
            if (!rawOverride.isEmpty()) {
                providerOverride = rawOverride;
            } else if (existing != null && existing.providerOverride != null && !existing.providerOverride.isBlank()) {
                providerOverride = existing.providerOverride;
            }
        }

        String baseRaw = tag.getStringOr("base", "").trim();
        long baseMicro;
        if (baseRaw.isEmpty()) {
            baseMicro = existing != null ? existing.basePrice : PriceMath.fromDouble(100.0D);
        } else {
            baseMicro = PriceMath.parsePriceMicro(baseRaw);
        }
        long maxBase = priceSource.isRealFeed() ? RealFeedPolicy.MAX_SCALED_PRICE : StockMarketConfig.maxPriceMicro();
        if (baseMicro < 1L || baseMicro > maxBase) {
            StockServer.reply(player, nonce, false, "msg.stock.base_invalid");
            return null;
        }

        String volRaw = tag.getStringOr("vol", "").trim();
        double volatility = volRaw.isEmpty()
                ? (existing != null ? existing.volatility : 0.03D)
                : parseDouble(volRaw, -1.0D);
        if (volatility < 0.002D || volatility > 0.35D) {
            StockServer.reply(player, nonce, false, "msg.stock.vol_invalid");
            return null;
        }

        String depthRaw = tag.getStringOr("depth", "").trim();
        long depth = depthRaw.isEmpty()
                ? (existing != null ? existing.depth : 5_000L)
                : parseLong(depthRaw, -1L);
        if (depth < 100L || depth > 1_000_000L) {
            StockServer.reply(player, nonce, false, "msg.stock.depth_invalid");
            return null;
        }
        String nameKey = (existing != null && name.equals(existing.name)) ? existing.nameKey : null;
        return new StockDef(symbol, name, nameKey, sector, baseMicro, volatility, depth,
                priceSource, externalSymbol, priceScale, providerOverride);
    }

    private static double readPriceScale(CompoundTag tag, double fallback) {
        if (!tag.contains("priceScale")) {
            return RealFeedPolicy.preservePriceScaleOnEdit(false, Double.NaN, fallback);
        }
        if (tag.get("priceScale") instanceof StringTag) {
            String raw = tag.getStringOr("priceScale", "").trim();
            return RealFeedPolicy.preservePriceScaleOnEdit(!raw.isEmpty(), parseDouble(raw, -1.0D), fallback);
        }
        double value = tag.getDoubleOr("priceScale", 0.0D);
        return RealFeedPolicy.preservePriceScaleOnEdit(Double.isFinite(value) && value > 0.0D, value, fallback);
    }

    // ------------------------------------------------------------------ 清理无持仓旧虚拟股

    private static void pruneLegacySimulated(ServerPlayer player, MinecraftServer server, StockMarketSavedData data,
            long nonce) {
        List<String> toRemove = new ArrayList<>();
        int skipped = 0;
        for (StockDef def : data.defs().values()) {
            if (def.isRealFeed()) {
                continue;
            }
            int holders = data.holderCount(def.symbol);
            int openOrders = data.openOrdersOf(def.symbol).size();
            if (holders == 0 && openOrders == 0) {
                toRemove.add(def.symbol);
            } else {
                skipped++;
            }
        }
        if (toRemove.isEmpty()) {
            if (skipped > 0) {
                StockServer.reply(player, nonce, false, "msg.stock.pruned_simulated_blocked", skipped);
            } else {
                StockServer.reply(player, nonce, true, "msg.stock.pruned_simulated_none");
            }
            return;
        }
        for (String sym : toRemove) {
            LiveFeedService.invalidateSymbol(sym);
            data.removeDef(sym);
            for (java.util.Set<String> list : data.watchlists()) {
                list.remove(sym);
            }
        }
        MarketEngine.recomputeIndex(data);
        data.revision++;
        data.markDirty();
        audit(server, player, "pruneLegacySimulated", "清理 " + toRemove.size() + " 只旧虚拟股，跳过 " + skipped + " 只");
        if (skipped > 0) {
            StockServer.reply(player, nonce, true, "msg.stock.pruned_simulated_partial", toRemove.size(), skipped);
        } else {
            StockServer.reply(player, nonce, true, "msg.stock.pruned_simulated", toRemove.size());
        }
        StockServer.afterAdminChange(server, data);
    }

    // ------------------------------------------------------------------ 常规管理动作

    private static void toggleEnabled(ServerPlayer player, MinecraftServer server, StockMarketSavedData data,
            CompoundTag tag, long nonce) {
        String symbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        StockDef def = data.def(symbol);
        if (def == null) {
            StockServer.reply(player, nonce, false, "msg.stock.unknown_symbol", symbol);
            return;
        }
        def.enabled = !def.enabled;
        if (!def.enabled) {
            cancelOrdersOf(server, data, symbol, "msg.stock.order_cancelled_delist");
        }
        if (def.isRealFeed()) {
            LiveFeedService.syncTargets(data.defs().values());
            if (def.enabled) {
                Quote quote = MarketEngine.quoteOf(data, def);
                LiveFeedService.requestBackfillIfNeeded(def, quote);
                LiveFeedService.triggerImmediateRefresh(symbol);
            }
        }
        MarketEngine.recomputeIndex(data);
        data.revision++;
        data.markDirty();
        audit(server, player, def.enabled ? "list" : "delist", def.logName());
        StockServer.reply(player, nonce, true, def.enabled ? "msg.stock.listed" : "msg.stock.delisted_ok", symbol);
        StockServer.afterAdminChange(server, data);
    }

    private static void toggleHalt(ServerPlayer player, MinecraftServer server, StockMarketSavedData data,
            CompoundTag tag, long nonce) {
        String symbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        StockDef def = data.def(symbol);
        if (def == null) {
            StockServer.reply(player, nonce, false, "msg.stock.unknown_symbol", symbol);
            return;
        }
        def.halted = !def.halted;
        if (def.halted) {
            cancelOrdersOf(server, data, symbol, "msg.stock.order_cancelled_halt");
        }
        data.revision++;
        data.markDirty();
        audit(server, player, def.halted ? "halt" : "resume", def.logName());
        StockServer.reply(player, nonce, true, def.halted ? "msg.stock.halted_ok" : "msg.stock.resumed_ok", symbol);
        StockServer.afterAdminChange(server, data);
    }

    private static void remove(ServerPlayer player, MinecraftServer server, StockMarketSavedData data, CompoundTag tag,
            long nonce) {
        String symbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        StockDef def = data.def(symbol);
        if (def == null) {
            StockServer.reply(player, nonce, false, "msg.stock.unknown_symbol", symbol);
            return;
        }
        int holders = data.holderCount(symbol);
        int openOrders = data.openOrdersOf(symbol).size();
        boolean force = tag.getBooleanOr("force", false);
        if ((holders > 0 || openOrders > 0) && !force) {
            StockServer.reply(player, nonce, false, "msg.stock.remove_blocked", holders, openOrders);
            return;
        }
        Quote quote = data.quote(symbol);
        long priceMicro = quote == null ? def.basePrice : quote.price;

        cancelOrdersOf(server, data, symbol, "msg.stock.order_cancelled_remove");

        int liquidated = 0;
        long paid = 0L;
        for (Map.Entry<UUID, Map<String, Position>> entry : new ArrayList<>(data.allPositions().entrySet())) {
            Position position = entry.getValue().get(symbol);
            if (position == null || position.isEmpty()) {
                continue;
            }
            long longProceeds = position.quantity > 0L
                    ? Math.max(0L, PriceMath.sellCoinsFloor(priceMicro, position.quantity)) : 0L;
            long shortPayout = 0L;
            if (position.shortQuantity > 0L) {
                long coverCost = Math.max(0L, PriceMath.buyCoinsCeil(priceMicro, position.shortQuantity));
                shortPayout = Math.max(0L, position.shortMargin + (position.shortProceeds - coverCost));
            }
            long totalPayout = longProceeds + shortPayout;
            if (totalPayout > 0L) {
                TradeService.credit(entry.getKey(), totalPayout, "股市下市清算 " + symbol);
                paid += totalPayout;
            }
            TradeService.notify(server, entry.getKey(), Component.translatable("msg.stock.liquidated",
                    symbol, PriceMath.formatQty(position.quantity + position.shortQuantity), totalPayout));
            data.dropPosition(entry.getKey(), symbol);
            liquidated++;
        }

        LiveFeedService.invalidateSymbol(symbol);
        data.removeDef(symbol);
        for (java.util.Set<String> list : data.watchlists()) {
            list.remove(symbol);
        }
        MarketEngine.recomputeIndex(data);
        data.revision++;
        data.markDirty();
        audit(server, player, "remove", def.logName() + " 清算 " + liquidated + " 人 / " + paid);
        StockServer.reply(player, nonce, true, "msg.stock.removed", symbol, liquidated, paid);
        StockServer.afterAdminChange(server, data);
    }

    private static void cancelOrdersOf(MinecraftServer server, StockMarketSavedData data, String symbol, String key) {
        for (Order order : data.openOrdersOf(symbol)) {
            long remaining = order.remaining();
            TradeService.release(data, order, Order.State.CANCELLED);
            TradeService.notify(server, order.owner,
                    Component.translatable(key, symbol, PriceMath.formatQty(remaining)));
        }
    }

    private static void news(ServerPlayer player, MinecraftServer server, StockMarketSavedData data, CompoundTag tag,
            long nonce) {
        String symbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        StockDef def = data.def(symbol);
        if (def == null) {
            StockServer.reply(player, nonce, false, "msg.stock.unknown_symbol", symbol);
            return;
        }
        if (def.isRealFeed()) {
            StockServer.reply(player, nonce, false, "msg.stock.real_news_blocked", symbol);
            return;
        }
        String text = tag.getStringOr("text", "").trim();
        if (text.isEmpty() || text.length() > 60) {
            StockServer.reply(player, nonce, false, "msg.stock.news_invalid");
            return;
        }
        int percent = (int) parseLong(tag.getStringOr("impact", ""), 0L);
        percent = Math.max(-30, Math.min(30, percent));
        NewsEngine.applyNewsImpact(server, data, def, percent, text, player.getGameProfile().name());
        StockServer.reply(player, nonce, true, "msg.stock.news_ok", symbol, percent);
    }

    private static void dividend(ServerPlayer player, MinecraftServer server, StockMarketSavedData data, long nonce) {
        long fund = data.fund;
        if (fund <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.fund_empty");
            return;
        }
        long totalValue = 0L;
        List<long[]> weights = new ArrayList<>();
        List<UUID> owners = new ArrayList<>();
        for (Map.Entry<UUID, Map<String, Position>> entry : data.allPositions().entrySet()) {
            long value = 0L;
            for (Map.Entry<String, Position> held : entry.getValue().entrySet()) {
                if (held.getValue().quantity <= 0L) {
                    continue;
                }
                Quote quote = data.quote(held.getKey());
                if (quote != null) {
                    long posVal = PriceMath.sellCoinsFloor(quote.price, held.getValue().quantity);
                    if (posVal > 0L) {
                        value = TradeService.saturatedAdd(value, posVal);
                    }
                }
            }
            if (value > 0L) {
                owners.add(entry.getKey());
                weights.add(new long[]{value, 0L});
                totalValue = TradeService.saturatedAdd(totalValue, value);
            }
        }
        if (totalValue <= 0L) {
            StockServer.reply(player, nonce, false, "msg.stock.no_holders");
            return;
        }
        long distributed = 0L;
        for (int i = 0; i < owners.size(); i++) {
            long share = TradeService.proportional(fund, totalValue, weights.get(i)[0]);
            if (i == owners.size() - 1) {
                share = fund - distributed;
            }
            if (share <= 0L) {
                continue;
            }
            TradeService.credit(owners.get(i), share, "股市分红");
            TradeService.notify(server, owners.get(i), Component.translatable("msg.stock.dividend_paid", share));
            distributed += share;
        }
        data.fund = Math.max(0L, data.fund - distributed);
        data.revision++;
        data.markDirty();
        audit(server, player, "dividend", "派发 " + distributed + " 给 " + owners.size() + " 人");
        StockServer.reply(player, nonce, true, "msg.stock.dividend_ok", distributed, owners.size());
        StockServer.afterAdminChange(server, data);
    }

    private static void refreshFeed(ServerPlayer player, StockMarketSavedData data, CompoundTag tag, long nonce) {
        if (!StockMarketConfig.realFeedEnabled()) {
            StockServer.reply(player, nonce, false, "msg.stock.feed_disabled");
            return;
        }
        String symbol = StockMarket.normalizeSymbol(tag.getStringOr("symbol", ""));
        LiveFeedService.syncTargets(data.defs().values());
        LiveFeedService.triggerImmediateRefresh(symbol.isEmpty() ? null : symbol);
        StockServer.reply(player, nonce, true, "msg.stock.feed_refresh_started");
    }

    private static void testFeed(ServerPlayer player, MinecraftServer server, CompoundTag tag, long nonce) {
        if (!StockMarketConfig.realFeedEnabled()) {
            StockServer.reply(player, nonce, false, "msg.stock.feed_disabled");
            return;
        }
        String rawExt = tag.getStringOr("externalSymbol", "").trim();
        ResolvedTarget resolved = resolveExternalTarget(rawExt, tag.getStringOr("priceSource", ""));
        if (resolved == null) {
            StockServer.reply(player, nonce, false, "msg.stock.external_symbol_invalid");
            return;
        }
        String override = tag.getStringOr("providerOverride", "").trim();
        if (override.isEmpty()) {
            override = "auto";
        }
        UUID playerId = player.getUUID();
        LiveFeedService.testFeedAsync(resolved.priceSource(), resolved.externalSymbol(), 1.0D, override,
                res -> server.execute(() -> {
                    ServerPlayer online = server.getPlayerList().getPlayer(playerId);
                    if (online == null) {
                        return;
                    }
                    CompoundTag ft = new CompoundTag();
                    ft.putString("type", "feedTest");
                    ft.putLong("nonce", nonce);
                    ft.putString("externalSymbol", resolved.externalSymbol());
                    ft.putString("suggestedSymbol", resolved.suggestedSymbol());
                    ft.putString("priceSource", resolved.priceSource().name());
                    ft.putString("sector", resolved.sector());
                    if (res.ok() && res.quote() != null) {
                        ExternalQuote q = res.quote();
                        long priceMicro = q.scaledPrice(1.0D);
                        FeedStatus st = (resolved.priceSource() == PriceSource.REAL_STOCK && !q.marketOpen())
                                ? FeedStatus.MARKET_CLOSED
                                : FeedStatus.LIVE;
                        String name = chooseDisplayName("", q.displayName(), resolved.fallbackName(),
                                resolved.suggestedSymbol());
                        ft.putBoolean("ok", true);
                        ft.putString("name", name);
                        ft.putLong("priceMicro", priceMicro);
                        ft.putDouble("rawPrice", q.price());
                        ft.putLong("marketVolume", q.marketVolumeLong());
                        ft.putString("provider", q.providerName());
                        ft.putString("feedStatus", st.name());
                        ft.putString("error", "");
                        StockServer.sendFeedTest(online, ft);
                        StockServer.reply(online, nonce, true, "msg.stock.feed_test_ok_v3",
                                name, resolved.externalSymbol(), PriceMath.formatPrice(priceMicro),
                                q.providerName(), st.name());
                    } else {
                        String err = res.error() == null || res.error().isBlank() ? "timeout" : res.error();
                        ft.putBoolean("ok", false);
                        ft.putString("name", resolved.fallbackName());
                        ft.putLong("priceMicro", 0L);
                        ft.putDouble("rawPrice", 0.0D);
                        ft.putLong("marketVolume", 0L);
                        ft.putString("provider", "");
                        ft.putString("feedStatus", FeedStatus.STALE_PAUSED.name());
                        ft.putString("error", err);
                        StockServer.sendFeedTest(online, ft);
                        StockServer.reply(online, nonce, false, "msg.stock.feed_test_failed",
                                resolved.externalSymbol(), err);
                    }
                }));
    }

    // ------------------------------------------------------------------ 解析辅助

    private record ResolvedTarget(
            PriceSource priceSource,
            String externalSymbol,
            String suggestedSymbol,
            String sector,
            String fallbackName) {
    }

    @Nullable
    private static ResolvedTarget resolveExternalTarget(String rawExt, String rawSource) {
        if (rawExt == null || rawExt.isBlank()) {
            return null;
        }
        String src = rawSource == null ? "" : rawSource.trim();
        if (src.isEmpty() || "AUTO".equalsIgnoreCase(src)) {
            FeedSymbolNormalizer.AutoDetectResult det = FeedSymbolNormalizer.detect(rawExt);
            if (det == null) {
                return null;
            }
            return new ResolvedTarget(det.priceSource(), det.externalSymbol(),
                    det.suggestedSymbol(), det.sector(), det.fallbackName());
        }
        PriceSource ps = PriceSource.parse(src);
        if (!ps.isRealFeed()) {
            FeedSymbolNormalizer.AutoDetectResult det = FeedSymbolNormalizer.detect(rawExt);
            if (det == null) {
                return null;
            }
            return new ResolvedTarget(det.priceSource(), det.externalSymbol(),
                    det.suggestedSymbol(), det.sector(), det.fallbackName());
        }
        String norm = FeedSymbolNormalizer.normalize(ps, rawExt);
        if (norm.isEmpty()) {
            return null;
        }
        RealFeedPresets.Preset preset = RealFeedPresets.byExternalSymbol(norm);
        String suggested = preset != null ? preset.symbol() : FeedSymbolNormalizer.suggestedGameSymbol(ps, norm);
        String sector = preset != null ? preset.sector() : FeedSymbolNormalizer.sectorFor(ps, norm);
        String fallbackName = preset != null ? preset.defaultName()
                : (ps == PriceSource.REAL_CRYPTO ? FeedSymbolNormalizer.cryptoBase(norm)
                        : (norm.startsWith("us") ? norm.substring(2) : norm.toUpperCase()));
        return new ResolvedTarget(ps, norm, suggested, sector, fallbackName);
    }

    static String chooseDisplayName(String userOverride, String apiDisplayName, String fallbackName, String symbol) {
        String candidate = userOverride != null && !userOverride.isBlank()
                ? userOverride.trim()
                : (apiDisplayName != null && !apiDisplayName.isBlank()
                        ? apiDisplayName.trim()
                        : (fallbackName != null && !fallbackName.isBlank() ? fallbackName.trim() : symbol));
        if (candidate.length() > NAME_MAX) {
            candidate = candidate.substring(0, NAME_MAX).trim();
        }
        return candidate.isEmpty() ? symbol : candidate;
    }

    private static void audit(MinecraftServer server, ServerPlayer actor, String action, String detail) {
        audit(server, actor.getGameProfile().name(), action, detail);
    }

    private static void audit(MinecraftServer server, String actorName, String action, String detail) {
        StockMarketSavedData data = StockMarketSavedData.get(server);
        data.addAudit(new AuditEntry(System.currentTimeMillis(), actorName, action, detail));
        String line = STAMP.format(LocalDateTime.now()) + " " + actorName + " " + action + " " + detail;
        Path dir = FabricLoader.getInstance().getGameDir().resolve("logs");
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("module_shop_stock-admin.log"), line + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            LOG.warn("写入管理日志失败：{}", e.getMessage());
        }
        LOG.info(line);
    }

    private static long parseLong(String text, long fallback) {
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseDouble(String text, double fallback) {
        try {
            double value = Double.parseDouble(text.trim());
            return Double.isFinite(value) ? value : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
