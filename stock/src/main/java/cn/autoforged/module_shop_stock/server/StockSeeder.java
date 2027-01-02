package cn.autoforged.module_shop_stock.server;

import cn.autoforged.module_shop_stock.StockMarket;
import cn.autoforged.module_shop_stock.StockMarketConfig;
import cn.autoforged.module_shop_stock.data.StockMarketSavedData;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.Quote;
import cn.autoforged.module_shop_stock.market.StockDef;
import cn.autoforged.module_shop_stock.market.feed.FeedSymbolNormalizer;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 开服时把 {@code config/module_shop_stock/stocks.json} 里声明的股票合并进存档。
 */
public final class StockSeeder {
    private static final Logger LOG = LoggerFactory.getLogger("module_shop_stock/seeder");

    private StockSeeder() {
    }

    public static void backupLegacy(MinecraftServer server) {
        try {
            Path data = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve("data").resolve("module_shop_stock.dat");
            if (!Files.isRegularFile(data)) {
                return;
            }
            CompoundTag tag;
            try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(data)))) {
                tag = NbtIo.read(in, NbtAccounter.UNLIMITED);
            }
            String format = tag.getString("format");
            if (StockMarketSavedData.FORMAT.equals(format)) {
                return;
            }
            // 任何 < zip-3.0 的旧档（zip-2.3 / zip-2.2 / 更早）均先备份为 module_shop_stock.dat.pre-3.0.bak
            Path backup = data.resolveSibling("module_shop_stock.dat.pre-3.0.bak");
            if (Files.exists(backup)) {
                return;
            }
            Files.copy(data, backup);
            LOG.info("检测到旧版股市存档（format={}），已自动备份为 {}；加载时将无损升级至 3.0 定点小数/碎股格式",
                    format.isEmpty() ? "无" : format, backup.getFileName());
        } catch (IOException | RuntimeException e) {
            LOG.warn("备份旧股市存档失败：{}", e.getMessage());
        }
    }

    public static void load(MinecraftServer server) {
        StockMarketSavedData data = StockMarketSavedData.get(server);
        data.seedIfEmpty();
        Path path = FMLPaths.CONFIGDIR.get().resolve("module_shop_stock").resolve("stocks.json");
        if (!Files.isRegularFile(path)) {
            startRealFeeds(data);
            return;
        }
        try {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(raw);
            if (!root.isJsonArray()) {
                LOG.warn("stocks.json 顶层必须是数组，已跳过");
                return;
            }
            int added = 0;
            int updated = 0;
            JsonArray array = root.getAsJsonArray();
            for (JsonElement element : array) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject object = element.getAsJsonObject();
                String symbol = StockMarket.normalizeSymbol(string(object, "symbol", ""));
                if (!StockMarket.isValidSymbol(symbol)) {
                    LOG.warn("stocks.json：非法代码 {}，已跳过", symbol);
                    continue;
                }
                String name = string(object, "name", symbol);
                String sector = string(object, "sector", "");
                double baseReal = clampDouble(object, "base", 100.0D, 0.0001D, 1_000_000_000.0D);
                long base = PriceMath.fromDouble(baseReal);
                double vol = clampDouble(object, "vol", 0.022D, 0.002D, 0.35D);
                long depth = object.has("depth") || !object.has("float")
                        ? clampLong(object, "depth", 3_500L, 100L, 1_000_000L)
                        : Math.max(100L, clampLong(object, "float", 700_000L, 20_000L, 200_000_000L) / 200L);
                PriceSource priceSource = PriceSource.parse(string(object, "priceSource", "SIMULATED"));
                String externalSymbol = priceSource.isRealFeed()
                        ? FeedSymbolNormalizer.normalize(priceSource, string(object, "externalSymbol", ""))
                        : "";
                if (priceSource.isRealFeed() && externalSymbol.isEmpty()) {
                    LOG.warn("stocks.json：{} 的外部代码无效，已回退为 SIMULATED", symbol);
                    priceSource = PriceSource.SIMULATED;
                }
                double priceScale = StockDef.sanitizeScale(clampDouble(object, "priceScale", 1.0D,
                        StockDef.MIN_PRICE_SCALE, StockDef.MAX_PRICE_SCALE));
                String providerOverride = string(object, "providerOverride", "auto").trim();
                if (providerOverride.isEmpty()) {
                    providerOverride = "auto";
                }
                StockDef existing = data.def(symbol);
                if (existing == null) {
                    data.putDef(new StockDef(symbol, name, null, sector, base, vol, depth,
                            priceSource, externalSymbol, priceScale, providerOverride));
                    added++;
                } else {
                    existing.name = name.isEmpty() ? existing.name : name;
                    if (!sector.isEmpty()) {
                        existing.sector = sector;
                    }
                    existing.basePrice = base;
                    existing.volatility = vol;
                    existing.depth = depth;
                    if (object.has("priceSource")) {
                        existing.priceSource = priceSource;
                        existing.externalSymbol = externalSymbol;
                    }
                    if (object.has("priceScale")) {
                        existing.priceScale = priceScale;
                    }
                    if (object.has("providerOverride")) {
                        existing.providerOverride = providerOverride;
                    }
                    updated++;
                }
            }
            data.markDirty();
            LOG.info("stocks.json：新增 {} 只，更新 {} 只", added, updated);
        } catch (IOException | RuntimeException e) {
            LOG.warn("读取 stocks.json 失败：{}", e.getMessage());
        }
        MarketEngine.recomputeIndex(data);
        data.revision++;
        data.markDirty();
        startRealFeeds(data);
        LOG.info("股市就绪：{} 只股票，手续费 {} bps", data.defs().size(), StockMarketConfig.FEE_BPS.get());
    }

    private static void startRealFeeds(StockMarketSavedData data) {
        LiveFeedService.syncTargets(data.defs().values());
        boolean hasReal = false;
        for (StockDef def : data.defs().values()) {
            if (def.isRealFeed() && def.enabled) {
                Quote quote = MarketEngine.quoteOf(data, def);
                LiveFeedService.requestBackfillIfNeeded(def, quote);
                hasReal = true;
            }
        }
        if (hasReal) {
            LiveFeedService.triggerImmediateRefresh(null);
        }
    }

    private static String string(JsonObject object, String key, String fallback) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() ? fallback : element.getAsString();
    }

    private static long clampLong(JsonObject object, String key, long fallback, long min, long max) {
        try {
            JsonElement element = object.get(key);
            long value = element == null || element.isJsonNull() ? fallback : element.getAsLong();
            return Math.max(min, Math.min(max, value));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static double clampDouble(JsonObject object, String key, double fallback, double min, double max) {
        try {
            JsonElement element = object.get(key);
            double value = element == null || element.isJsonNull() ? fallback : element.getAsDouble();
            if (!Double.isFinite(value)) {
                return fallback;
            }
            return Math.max(min, Math.min(max, value));
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
