package com.atoms.Bshop.blind.client;

import cn.autoforged.module_shop.api.client.ShopTheme;
import com.atoms.Bshop.blind.client.ui.VanillaGfx;
import com.atoms.Bshop.blind.client.view.BlindVaultRouterView;
import com.atoms.Bshop.blind.network.BlindAuctionNetwork;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * 独立盲仓界面：快捷键打开，以及商店内容页不可用时的回退界面。
 * AtomLib 可用时与商店页同样用 Skija 绘制；不可用时退回原版 GuiGraphicsExtractor。ESC 回到上一个界面。
 */
public class BlindAuctionScreen extends Screen {
    private static final int W = 280;
    private static final int H = 182;
    private final BlindVaultRouterView view = new BlindVaultRouterView();
    private final Screen parent;
    private Boolean atom;

    public BlindAuctionScreen() {
        super(Component.translatable("module_shop_blind.nav.title"));
        this.parent = Minecraft.getInstance().gui.screen();
    }

    @Override
    protected void init() {
        BlindAuctionNetwork.requestSync();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (atom == null) {
            atom = ShopTheme.atomLibAvailable();
        }
        if (!atom) {
            super.extractBackground(g, mouseX, mouseY, partialTick);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        int x = (this.width - W) / 2;
        int y = (this.height - H) / 2;
        if (atom == null) {
            atom = ShopTheme.atomLibAvailable();
        }
        if (atom) {
            SkiaScreenPainter.paint(g, view, this.width, this.height, x, y, W, H, mouseX, mouseY);
        } else {
            g.fill(0, 0, this.width, this.height, 0x7A080C16);
            VanillaGfx gfx = new VanillaGfx(g);
            gfx.fill(x - 9, y - 9, W + 18, H + 18, 0, ShopTheme.borderDim());
            gfx.fill(x - 8, y - 8, W + 16, H + 16, 0, ShopTheme.content());
            view.render(gfx, x, y, W, H, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean isDoubleClick) {
        int button = switch (event.button()) {
            case InputConstants.MOUSE_BUTTON_LEFT -> 0;
            case InputConstants.MOUSE_BUTTON_RIGHT -> 1;
            case InputConstants.MOUSE_BUTTON_MIDDLE -> 2;
            default -> event.button();
        };
        if (view.mouseClicked(event.x(), event.y(), button)) return true;
        return super.mouseClicked(event, isDoubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (view.keyPressed(event.key(), event.keycode(), event.modifiers())) return true;
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        boolean handled = false;
        for (char unit : event.codepointAsString().toCharArray()) {
            handled |= view.charTyped(unit, 0);
        }
        if (handled) return true;
        return super.charTyped(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        BlindAuctionState.setKeypadOpen(false);
        Minecraft.getInstance().gui.setScreen(this.parent);
    }
}
