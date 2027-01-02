package com.atoms.Bshop.blind.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import com.atoms.Bshop.blind.BlindAuctionMod;
import com.atoms.Bshop.blind.client.ui.BlindSound;
import com.atoms.Bshop.blind.network.BlindAuctionNetwork;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingContext;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 客户端入口（Fabric ClientModInitializer 严格隔离）：商店侧栏内容页 + 首页小组件 + 回退界面 + 快捷键 + 客户端收发包。 */
public final class BlindAuctionClient implements ClientModInitializer {
    public static final String MODULE_ID = "module_shop_blind";
    public static final KeyMapping.Category KEY_CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath(BlindAuctionMod.MODID, "blind"));
    public static KeyMapping OPEN_BLIND_KEY;

    @Override
    public void onInitializeClient() {
        BlindAuctionNetwork.setClientSender(payload -> {
            if (ClientPlayNetworking.canSend(payload.type())) {
                ClientPlayNetworking.send(payload);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(BlindAuctionNetwork.SnapshotPacket.TYPE,
                (pkt, ctx) -> BlindAuctionState.apply(pkt.tag()));
        ClientPlayNetworking.registerGlobalReceiver(BlindAuctionNetwork.ToastPacket.TYPE,
                (pkt, ctx) -> BlindAuctionState.pushToast(pkt.message()));

        ShopModules.registerPage(MODULE_ID,
                () -> Component.translatable("module_shop_blind.nav.title"),
                BlindAuctionPage::new,
                BlindAuctionScreen::new);
        BlindVaultHomeWidget.register();

        OPEN_BLIND_KEY = new KeyMapping("key.module_shop_blind.open", InputConstants.Type.KEYBOARD,
                InputConstants.KEY_B, KEY_CATEGORY);
        KeyMappingHelper.registerKeyMapping(OPEN_BLIND_KEY, KeyMappingContext.IN_GAME);

        ClientTickEvents.END_CLIENT_TICK.register(BlindAuctionClient::onClientTick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            BlindAuctionState.reset();
            BlindSound.resetTracking();
        });
        if (BlindRealTour.enabled()) {
            ClientTickEvents.END_CLIENT_TICK.register(BlindRealTour::onClientTick);
        }
    }

    private static void onClientTick(Minecraft mc) {
        boolean uiVisible = mc.gui.screen() instanceof BlindAuctionScreen
                || (mc.gui.screen() != null && BlindAuctionPage.visibleOn(mc.gui.screen()) != null);
        BlindSound.pollStateTransitions(uiVisible);
        if (OPEN_BLIND_KEY == null) return;
        while (OPEN_BLIND_KEY.consumeClick()) {
            if (mc.gui.screen() == null && mc.player != null) {
                BlindSound.selectOption();
                mc.gui.setScreen(new BlindAuctionScreen());
            }
        }
    }
}
