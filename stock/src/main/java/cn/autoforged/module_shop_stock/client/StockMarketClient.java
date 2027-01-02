package cn.autoforged.module_shop_stock.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop_stock.network.StockMarketNetwork;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/** Fabric 26.3 客户端入口：注册网络接收器、商店内容页、首页小组件与登出重置。 */
public final class StockMarketClient implements ClientModInitializer {
    public static final String MODULE_ID = "module_shop_stock";

    @Override
    public void onInitializeClient() {
        StockMarketNetwork.registerClientSender(ClientPlayNetworking::send);
        ClientPlayNetworking.registerGlobalReceiver(StockMarketNetwork.Response.TYPE,
                (payload, context) -> handle(payload.tag()));

        ShopModules.registerPage(MODULE_ID,
                () -> Component.translatable("tab.module_shop_stock.market"),
                StockMarketPage::new,
                StockMarketFallbackScreen::new);
        StockMarketHomeWidget.register();

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            StockMarketState.reset();
            StockMarketHomeWidget.reset();
        });
        if (StockRealTour.enabled()) {
            ClientTickEvents.END_CLIENT_TICK.register(StockRealTour::onClientTick);
        }
    }

    public static void handle(CompoundTag tag) {
        StockMarketState.apply(tag);
    }
}
