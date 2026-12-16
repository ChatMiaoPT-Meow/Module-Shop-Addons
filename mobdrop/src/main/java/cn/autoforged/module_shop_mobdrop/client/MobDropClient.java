package cn.autoforged.module_shop_mobdrop.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * 客户端入口：将「打怪掉钱」页面注册到模块商店左侧功能栏，并分发服务端同步包。
 */
public final class MobDropClient {
    public static final String MODULE_ID = "module_shop_mobdrop";

    private MobDropClient() {
    }

    public static void init(IEventBus modBus) {
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() ->
                ShopModules.registerPage(
                        MODULE_ID,
                        () -> Component.translatable("tab.module_shop_mobdrop.title"),
                        MobDropPage::new,
                        MobDropFallbackScreen::new
                )));
        MobDropTour.registerIfEnabled();
    }

    public static void handle(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        String type = tag.getString("type");
        switch (type) {
            case "snapshot" -> {
                MobDropClientState.applySnapshot(tag);
                if (Minecraft.getInstance().screen instanceof MobDropFallbackScreen fallback) {
                    fallback.refreshFromState();
                }
            }
            case "notice" -> {
                MobDropClientState.applyNotice(tag);
                if (Minecraft.getInstance().screen instanceof MobDropFallbackScreen fallback) {
                    fallback.refreshFromState();
                }
            }
            default -> {
            }
        }
    }
}
