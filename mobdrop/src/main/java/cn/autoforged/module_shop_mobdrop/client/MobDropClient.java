package cn.autoforged.module_shop_mobdrop.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop_mobdrop.network.MobDropNetwork;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/**
 * Fabric 26.3 客户端入口：注册网络收发、商店「打怪掉钱」页面与首页/个人页小组件。
 */
public final class MobDropClient implements ClientModInitializer {
    public static final String MODULE_ID = "module_shop_mobdrop";

    @Override
    public void onInitializeClient() {
        MobDropNetwork.bindClientSender(ClientPlayNetworking::send);
        ClientPlayNetworking.registerGlobalReceiver(MobDropNetwork.Response.TYPE,
                (payload, context) -> handle(payload.tag()));

        ShopModules.registerPage(
                MODULE_ID,
                () -> Component.translatable("tab.module_shop_mobdrop.title"),
                MobDropPage::new,
                MobDropFallbackScreen::new
        );
        if (ShopTheme.atomLibAvailable()) {
            MobDropHomeWidget.register();
        }
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> MobDropClientState.reset());
        MobDropTour.registerIfEnabled();
    }

    public static void handle(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        String type = tag.getStringOr("type", "");
        switch (type) {
            case "snapshot" -> {
                MobDropClientState.applySnapshot(tag);
                if (Minecraft.getInstance().gui.screen() instanceof MobDropFallbackScreen fallback) {
                    fallback.refreshFromState();
                }
            }
            case "notice" -> {
                MobDropClientState.applyNotice(tag);
                if (Minecraft.getInstance().gui.screen() instanceof MobDropFallbackScreen fallback) {
                    fallback.refreshFromState();
                }
            }
            default -> {
            }
        }
    }
}
