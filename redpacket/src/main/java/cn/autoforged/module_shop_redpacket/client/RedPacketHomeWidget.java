package cn.autoforged.module_shop_redpacket.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgetKit;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import io.github.humbleui.skija.Canvas;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 发现首页与个人页「红包大厅」响应式小组件（API 1.9.0 / Apple WWDC25 Liquid Glass）。
 *
 * <p>严格遵守宿主卡片契约：{@code hostDrawsCardChrome() == true}，内部不画不透明底板与边缘装饰横条。
 * 仅在 {@code Dist.CLIENT} 且 AtomLib 可用时注册。
 */
final class RedPacketHomeWidget {
    private static final String WIDGET_ID = "redpacket_lobby";
    private static final int RED_A = 0xFFE0434D;
    private static final int RED_B = 0xFFF08A3C;
    private static final int SEAL = 0xFFFFC94A;
    private static final long STATUS_REFRESH_MS = 15_000L;

    private RedPacketHomeWidget() {
    }

    static void register() {
        HomeWidgetKit.builder(WIDGET_ID)
                .displayName(() -> Component.translatable("widget.module_shop_redpacket.lobby"))
                .sizes(HomeWidget.Size.SMALL, HomeWidget.Size.MEDIUM)
                .defaultSize(HomeWidget.Size.SMALL)
                .order(48)
                .tooltip(() -> Component.translatable("widget.module_shop_redpacket.lobby.tip"))
                .openModuleOnClick(RedPacketClient.MODULE_ID)
                .renderer(RedPacketHomeWidget::render)
                .register();
    }

    private static void render(Canvas c, HomeWidget.Context ctx) {
        if (Minecraft.getInstance().player != null) {
            RedPacketState.refreshStatus(RedPacketState.statusLoaded ? STATUS_REFRESH_MS : 1_500L);
        }

        boolean loaded = RedPacketState.statusLoaded;
        int claimable = loaded ? Math.max(0, RedPacketState.claimableCount) : 0;
        int active = loaded ? Math.max(0, RedPacketState.activeTotal) : 0;
        int pwCount = loaded ? Math.max(0, RedPacketState.passwordCount) : 0;

        String badge;
        int badgeColor;
        if (!loaded) {
            badge = tr("widget.module_shop_redpacket.badge_syncing");
            badgeColor = ShopTheme.text3();
        } else if (claimable > 0) {
            badge = tr("widget.module_shop_redpacket.badge_claimable");
            badgeColor = RED_A;
        } else if (active > 0) {
            badge = tr("widget.module_shop_redpacket.badge_claimed");
            badgeColor = ShopTheme.green();
        } else {
            badge = tr("widget.module_shop_redpacket.badge_idle");
            badgeColor = ShopTheme.text3();
        }

        float ix = ctx.x() + ctx.pad();
        float iw = Math.max(24.0F, ctx.w() - ctx.pad() * 2.0F);
        float top = HomeWidgetKit.header(c, ctx, tr("widget.module_shop_redpacket.lobby"), badge, badgeColor);
        float bottom = ctx.y() + ctx.h() - ctx.pad();
        boolean compact = ctx.size() == HomeWidget.Size.SMALL || ctx.w() < 168.0F;

        if (compact) {
            renderSmall(c, ix, top, iw, bottom - top, loaded, claimable, active, pwCount);
        } else {
            renderMedium(c, ctx, ix, top, iw, bottom - top, loaded, claimable, active, pwCount);
        }
    }

    private static void renderSmall(Canvas c, float ix, float top, float iw, float bodyH,
            boolean loaded, int claimable, int active, int pwCount) {
        float subCy = top + Math.max(12.0F, bodyH - 5.5F);
        float midCy = top + Math.max(12.0F, (subCy - 7.0F - top) * 0.5F);

        float iconSize = bodyH >= 52.0F ? 20.0F : 17.0F;
        drawEnvelope(c, ix, midCy - iconSize * 0.5F, iconSize, loaded && claimable > 0);

        float kx = ix + iconSize + 6.0F;
        float kwMax = Math.max(16.0F, iw - iconSize - 6.0F);
        String kpi = loaded ? Integer.toString(claimable > 0 ? claimable : active) : "—";
        int kpiColor = !loaded ? ShopTheme.text3()
                : claimable > 0 ? ShopTheme.adaptiveAccent(RED_A)
                : active > 0 ? ShopTheme.adaptiveAccent(ShopTheme.green())
                : ShopTheme.text();
        float kpiSize = iw >= 80.0F ? 13.5F : 11.5F;
        float kw = V2.bold(c, kpi, kpiSize, kpiColor, kx, midCy, kwMax, Text.Align.LEFT);
        if (loaded && kwMax - kw - 3.0F >= 16.0F) {
            String unit = tr(claimable > 0
                    ? "widget.module_shop_redpacket.kpi_unit"
                    : "widget.module_shop_redpacket.kpi_unit_active");
            V2.medium(c, unit, V2.FS_XS, ShopTheme.text2(), kx + kw + 3.0F, midCy + 1.0F,
                    kwMax - kw - 3.0F, Text.Align.LEFT);
        }

        String sub;
        if (!loaded) {
            sub = tr("widget.module_shop_redpacket.sub_loading");
        } else if (claimable > 0 && pwCount > 0) {
            sub = tr("widget.module_shop_redpacket.sub_password", pwCount, active);
        } else if (claimable > 0) {
            sub = tr("widget.module_shop_redpacket.sub_active", active);
        } else if (active > 0) {
            sub = tr("widget.module_shop_redpacket.sub_all_claimed");
        } else {
            sub = tr("widget.module_shop_redpacket.sub_empty");
        }
        V2.text(c, sub, V2.FS_XS, ShopTheme.text3(), ix, subCy, iw, Text.Align.LEFT);
    }

    private static void renderMedium(Canvas c, HomeWidget.Context ctx, float ix, float top, float iw, float bodyH,
            boolean loaded, int claimable, int active, int pwCount) {
        float footCy = top + Math.max(12.0F, bodyH - 5.0F);
        float midCy = top + Math.max(13.0F, (footCy - 9.0F - top) * 0.5F);

        float iconSize = bodyH >= 56.0F ? 26.0F : 22.0F;
        drawEnvelope(c, ix, midCy - iconSize * 0.5F, iconSize, loaded && claimable > 0);

        float kx = ix + iconSize + 7.0F;
        float leftZoneW = Math.min(92.0F, iw * 0.42F);
        float kwMax = Math.max(20.0F, leftZoneW - iconSize - 10.0F);
        String kpi = loaded ? Integer.toString(claimable > 0 ? claimable : active) : "—";
        int kpiColor = !loaded ? ShopTheme.text3()
                : claimable > 0 ? ShopTheme.adaptiveAccent(RED_A)
                : active > 0 ? ShopTheme.adaptiveAccent(ShopTheme.green())
                : ShopTheme.text();
        V2.bold(c, kpi, 14.0F, kpiColor, kx, midCy - 4.0F, kwMax, Text.Align.LEFT);
        String unit = !loaded ? tr("widget.module_shop_redpacket.badge_syncing")
                : tr(claimable > 0
                        ? "widget.module_shop_redpacket.kpi_unit"
                        : "widget.module_shop_redpacket.kpi_unit_active");
        V2.medium(c, unit, V2.FS_XS, ShopTheme.text2(), kx, midCy + 7.5F, kwMax, Text.Align.LEFT);

        float divX = ix + leftZoneW;
        float divH = Math.min(26.0F, Math.max(16.0F, bodyH - 22.0F));
        Draw.fill(c, divX, midCy - divH * 0.5F, 0.5F, divH, 0.0F, Draw.alpha(ShopTheme.borderDim(), 0.55F));

        float rx = divX + 9.0F;
        float rw = Math.max(24.0F, ix + iw - rx);
        String line1;
        String line2;
        if (!loaded) {
            line1 = tr("widget.module_shop_redpacket.sub_loading");
            line2 = tr("widget.module_shop_redpacket.med_tap_send");
        } else if (claimable > 0) {
            String greeting = RedPacketState.latestGreeting;
            line1 = greeting != null && !greeting.isEmpty()
                    ? greeting
                    : tr("msg.module_shop_redpacket.default_greeting");
            String sender = RedPacketState.latestSender;
            if (pwCount > 0 && sender != null && !sender.isEmpty()) {
                line2 = tr("widget.module_shop_redpacket.med_from", sender) + " · "
                        + tr("widget.module_shop_redpacket.med_password_hint", pwCount);
            } else if (sender != null && !sender.isEmpty()) {
                line2 = tr("widget.module_shop_redpacket.med_from", sender);
            } else if (pwCount > 0) {
                line2 = tr("widget.module_shop_redpacket.med_password_hint", pwCount);
            } else {
                line2 = tr("widget.module_shop_redpacket.sub_active", active);
            }
        } else if (active > 0) {
            line1 = tr("widget.module_shop_redpacket.med_active_title", active);
            line2 = tr("widget.module_shop_redpacket.sub_all_claimed");
        } else {
            line1 = tr("widget.module_shop_redpacket.med_empty_title");
            line2 = tr("widget.module_shop_redpacket.med_tap_send");
        }
        V2.semibold(c, line1, V2.FS_S, ShopTheme.text(), rx, midCy - 5.0F, rw, Text.Align.LEFT);
        V2.text(c, line2, V2.FS_XS, ShopTheme.text2(), rx, midCy + 6.0F, rw, Text.Align.LEFT);

        String go = tr("widget.module_shop_redpacket.med_go");
        float goW = V2.width(go, V2.FS_XS, ShopTheme.medium());
        V2.medium(c, go, V2.FS_XS, ctx.hovered() ? ShopTheme.adaptiveAccent(RED_A) : ShopTheme.text3(),
                ix + iw - goW, footCy, goW + 2.0F, Text.Align.LEFT);
        String cur = ctx.currencyName();
        if (cur == null || cur.isEmpty()) {
            cur = RedPacketState.currencyName("");
        }
        String balText = tr("gui.module_shop_redpacket.balance_short", V2.money(ctx.activeBalance()) + " " + cur);
        V2.text(c, balText, V2.FS_XS, ShopTheme.text3(), ix, footCy, Math.max(20.0F, iw - goW - 8.0F), Text.Align.LEFT);
    }

    private static void drawEnvelope(Canvas c, float x, float y, float size, boolean live) {
        float r = Math.max(4.0F, size * 0.24F);
        int top = live ? RED_A : Draw.lerp(RED_A, ShopTheme.text3(), 0.28F);
        int bot = live ? RED_B : Draw.lerp(RED_B, ShopTheme.text3(), 0.35F);
        Draw.gradientV(c, x, y, size, size, r, top, bot);
        Draw.fill(c, x + size * 0.14F, y + size * 0.44F, size * 0.72F, 0.8F, 0.4F, Draw.alpha(0xFFFFFFFF, 0.35F));
        float seal = size * 0.30F;
        Draw.fill(c, x + (size - seal) * 0.5F, y + size * 0.52F, seal, seal, seal * 0.5F,
                live ? SEAL : Draw.alpha(SEAL, 0.75F));
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}
