package cn.autoforged.module_shop_redpacket.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop_redpacket.network.RedPacketNetwork;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/** 客户端入口（Fabric ClientModInitializer 严格隔离）：商店侧栏内容页、首页小组件、断线重置与客户端收发包。 */
public final class RedPacketClient implements ClientModInitializer {
    public static final String MODULE_ID = "module_shop_redpacket";

    @Override
    public void onInitializeClient() {
        RedPacketNetwork.setClientSender(payload -> {
            if (ClientPlayNetworking.canSend(payload.type())) {
                ClientPlayNetworking.send(payload);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(RedPacketNetwork.Response.TYPE,
                (payload, ctx) -> handle(payload.tag()));

        // AtomLib 可用：画在商店右侧内容区（RedPacketPage）；不可用：点了打开原版回退界面。
        ShopModules.registerPage(MODULE_ID,
                () -> Component.translatable("tab.module_shop_redpacket.red_packet"),
                RedPacketPage::new,
                RedPacketSendScreen::new);
        if (ShopTheme.atomLibAvailable()) {
            RedPacketHomeWidget.register();
        }
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> RedPacketState.clear());
    }

    public static void handle(CompoundTag tag) {
        Minecraft mc = Minecraft.getInstance();
        switch (tag.getStringOr("type", "")) {
            case "status" -> RedPacketState.applyStatus(tag);
            case "send_result" -> {
                boolean ok = RedPacketState.applyResult(tag);
                if (mc.gui.screen() instanceof RedPacketSendScreen screen) {
                    screen.onResult(ok);
                }
            }
            case "detail" -> {
                RedPacketState.lastDetail = tag;
                if (mc.gui.screen() instanceof RedPacketDetailAtomScreen screen) {
                    screen.replace(tag);
                } else if (mc.gui.screen() instanceof RedPacketDetailScreen screen) {
                    screen.replace(tag);
                } else if (ShopTheme.atomLibAvailable()) {
                    mc.gui.setScreen(new RedPacketDetailAtomScreen(tag, mc.gui.screen()));
                } else {
                    mc.gui.setScreen(new RedPacketDetailScreen(tag, mc.gui.screen()));
                }
            }
            default -> {
            }
        }
    }
}
