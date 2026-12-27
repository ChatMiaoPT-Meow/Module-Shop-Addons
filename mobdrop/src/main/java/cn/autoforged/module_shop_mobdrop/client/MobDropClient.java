package cn.autoforged.module_shop_mobdrop.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop_mobdrop.network.MobDropNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.common.NeoForge;

/**
 * 客户端入口：将「打怪掉钱」页面注册到模块商店拓展目录，注册首页/个人页小组件，并分发服务端同步包。
 */
public final class MobDropClient {
    public static final String MODULE_ID = "module_shop_mobdrop";

    private MobDropClient() {
    }

    public static void init(IEventBus modBus) {
        MobDropNetwork.bindClientSender(payload -> ClientPacketDistributor.sendToServer(payload));
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
            ShopModules.registerPage(
                    MODULE_ID,
                    () -> Component.translatable("tab.module_shop_mobdrop.title"),
                    MobDropPage::new,
                    MobDropFallbackScreen::new
            );
            if (ShopTheme.atomLibAvailable()) {
                MobDropHomeWidget.register();
            }
        }));
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> MobDropClientState.reset());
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
