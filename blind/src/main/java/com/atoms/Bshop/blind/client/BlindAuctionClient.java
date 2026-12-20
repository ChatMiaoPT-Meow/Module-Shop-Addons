package com.atoms.Bshop.blind.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import com.atoms.Bshop.blind.BlindAuctionMod;
import com.atoms.Bshop.blind.client.ui.BlindSound;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;

/** 客户端入口：商店侧栏内容页（AtomLib）+ 回退界面 + 快捷键 + 可选实机自动截屏巡检器。 */
public final class BlindAuctionClient {
    public static final String MODULE_ID = "module_shop_blind";
    public static final KeyMapping.Category KEY_CATEGORY = new KeyMapping.Category(
            Identifier.fromNamespaceAndPath(BlindAuctionMod.MODID, "blind"));
    public static KeyMapping OPEN_BLIND_KEY;

    private BlindAuctionClient() {}

    public static void init(IEventBus modBus) {
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() ->
                ShopModules.registerPage(MODULE_ID,
                        () -> Component.translatable("module_shop_blind.nav.title"),
                        BlindAuctionPage::new,
                        BlindAuctionScreen::new)));
        modBus.addListener(BlindAuctionClient::onRegisterKeys);
        NeoForge.EVENT_BUS.addListener(BlindAuctionClient::onClientTick);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> {
            BlindAuctionState.reset();
            BlindSound.resetTracking();
        });
        if (BlindRealTour.enabled()) {
            NeoForge.EVENT_BUS.addListener(BlindRealTour::onClientTick);
        }
    }

    private static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.registerCategory(KEY_CATEGORY);
        OPEN_BLIND_KEY = new KeyMapping("key.module_shop_blind.open", InputConstants.Type.KEYBOARD,
                InputConstants.KEY_B, KEY_CATEGORY);
        event.register(OPEN_BLIND_KEY);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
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
