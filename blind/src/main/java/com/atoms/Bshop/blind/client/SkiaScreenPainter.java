package com.atoms.Bshop.blind.client;

import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.SkiaFrame;
import com.atoms.Bshop.blind.client.ui.SkiaGfx;
import com.atoms.Bshop.blind.client.view.BlindVaultRouterView;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** 独立盲仓界面的 AtomLib 绘制路径（Tier 5 强隔离液态玻璃弹窗 + 克制暗幕）。单独成类：只有确认 AtomLib 可用后才会加载。 */
final class SkiaScreenPainter {
    private SkiaScreenPainter() {}

    static void paint(GuiGraphicsExtractor g, BlindVaultRouterView view, int vw, int vh, int x, int y, int w, int h,
                      int mouseX, int mouseY) {
        SkiaFrame.draw(g, canvas -> {
            Draw.fill(canvas, 0.0F, 0.0F, vw, vh, 0.0F, 0x7A080C16);
            ShopTheme.dialogPanel(canvas, x - 10.0F, y - 10.0F, w + 20.0F, h + 20.0F);
            SkiaGfx gfx = new SkiaGfx(canvas);
            view.render(gfx, x, y, w, h, mouseX, mouseY);
        });
    }
}
