package cn.autoforged.module_shop_stock;

import cn.autoforged.module_shop_stock.network.StockMarketNetwork;
import cn.autoforged.module_shop_stock.server.LiveFeedService;
import cn.autoforged.module_shop_stock.server.MarketEngine;
import cn.autoforged.module_shop_stock.server.NewsEngine;
import cn.autoforged.module_shop_stock.server.StockSeeder;
import cn.autoforged.module_shop_stock.server.StockServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 模组商店附属 · 虚拟股市（v2.2 订单簿做市撮合 + 多空双向交易 + 24股/120新闻版）。 */
@Mod(StockMarketMod.MODID)
public class StockMarketMod {
    public static final String MODID = "module_shop_stock";

    public StockMarketMod(IEventBus modBus, ModContainer container) {
        checkApiVersion();
        container.registerConfig(ModConfig.Type.SYNCED, StockMarketConfig.SPEC, MODID + "-server.toml");
        modBus.addListener(StockMarketNetwork::register);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> MarketEngine.tick(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerAboutToStartEvent event) -> StockSeeder.backupLegacy(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> StockSeeder.load(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            LiveFeedService.reset();
            MarketEngine.reset();
            NewsEngine.reset();
            StockServer.clearSubscribers();
        });
        if (FMLEnvironment.getDist() == Dist.CLIENT) {
            cn.autoforged.module_shop_stock.client.StockMarketClient.init(modBus);
        }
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
