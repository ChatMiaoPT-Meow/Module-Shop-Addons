package cn.autoforged.module_shop_stock;

import cn.autoforged.module_shop_stock.network.StockMarketNetwork;
import cn.autoforged.module_shop_stock.server.LiveFeedService;
import cn.autoforged.module_shop_stock.server.MarketEngine;
import cn.autoforged.module_shop_stock.server.NewsEngine;
import cn.autoforged.module_shop_stock.server.StockSeeder;
import cn.autoforged.module_shop_stock.server.StockServer;
import javax.annotation.Nullable;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;

/** 模组商店附属 · 虚拟股市与实盘联通行情（Fabric 26.3，v2.6.0）。 */
public final class StockMarketMod implements ModInitializer {
    public static final String MODID = "module_shop_stock";
    private static volatile MinecraftServer currentServer;

    @Override
    public void onInitialize() {
        checkApiVersion();
        StockMarketConfig.SPEC.load();
        StockMarketNetwork.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            currentServer = server;
            StockSeeder.backupLegacy(server);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            currentServer = server;
            StockSeeder.load(server);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            LiveFeedService.reset();
            MarketEngine.reset();
            NewsEngine.reset();
            StockServer.clearSubscribers();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            LiveFeedService.reset();
            currentServer = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(MarketEngine::tick);
    }

    @Nullable
    public static MinecraftServer currentServer() {
        return currentServer;
    }

    static void checkApiVersion() {
        try {
            if (!cn.autoforged.module_shop.api.ApiVersion.atLeast(1, 9)) {
                throw new IllegalStateException("股市附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），当前版本："
                        + cn.autoforged.module_shop.api.ApiVersion.describe());
            }
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "当前附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），请升级模块商店本体！", e);
        }
    }
}
