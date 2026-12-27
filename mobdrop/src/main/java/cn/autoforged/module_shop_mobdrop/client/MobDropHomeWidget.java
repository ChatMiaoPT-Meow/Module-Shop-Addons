package cn.autoforged.module_shop_mobdrop.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgetKit;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import cn.autoforged.module_shop_mobdrop.data.MobDropSavedData.PlayerDropStats;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine.LossMode;
import io.github.humbleui.skija.Canvas;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 发现首页 / 个人页「讨伐悬赏」模块化小组件（API 1.9.0 · WWDC25 液态玻璃规范）。
 *
 * <p>宿主负责统一绘制 Tier 2/3 液态玻璃外壳（{@code hostDrawsCardChrome() == true}），
 * 本组件内部仅绘制文字、图标与语义状态药丸，绝不填充不透明背景或边缘装饰横条。
 */
final class MobDropHomeWidget {
    static final String WIDGET_ID = "module_shop_mobdrop_bounty";
    private static final ItemStack BOUNTY_ICON = new ItemStack(Items.IRON_SWORD);

    private MobDropHomeWidget() {
    }

    static void register() {
        HomeWidgetKit.builder(WIDGET_ID)
                .displayName(() -> Component.translatable("widget.module_shop_mobdrop.bounty"))
                .sizes(HomeWidget.Size.SMALL, HomeWidget.Size.MEDIUM, HomeWidget.Size.LARGE)
                .defaultSize(HomeWidget.Size.SMALL)
                .order(48)
                .tooltip(MobDropHomeWidget::buildTooltip)
                .openModuleOnClick(MobDropClient.MODULE_ID)
                .menuActions(ctx -> List.of(
                        HomeWidget.MenuAction.of(
                                "open_bounty",
                                Component.translatable("widget.module_shop_mobdrop.action_open"),
                                () -> ctx.openModule(MobDropClient.MODULE_ID)),
                        HomeWidget.MenuAction.of(
                                "refresh_bounty",
                                Component.translatable("widget.module_shop_mobdrop.action_refresh"),
                                MobDropClientState::requestSync)
                ))
                .renderer(MobDropHomeWidget::render)
                .register();
    }

    private static Component buildTooltip(HomeWidget.Context ctx) {
        if (!MobDropClientState.received) {
            return Component.translatable("widget.module_shop_mobdrop.bounty.tip_sync");
        }
        PlayerDropStats s = MobDropClientState.stats;
        String cur = activeCurrency(ctx);
        return Component.translatable(
                "widget.module_shop_mobdrop.bounty.tip",
                V2.money(s.todayEarned) + " " + cur,
                s.todayKills,
                V2.money(s.totalEarned) + " " + cur
        );
    }

    private static void render(Canvas c, HomeWidget.Context ctx) {
        float pad = ctx.pad();
        float ix = ctx.x() + pad;
        float iw = Math.max(24.0F, ctx.w() - pad * 2.0F);
        float bottom = ctx.y() + ctx.h() - pad;

        MobDropConfigData cfg = MobDropClientState.config;
        PlayerDropStats s = MobDropClientState.stats;
        String cur = activeCurrency(ctx);
        String star = starCurrency(ctx);
        String title = tr("widget.module_shop_mobdrop.bounty");
        String badge = !MobDropClientState.received
                ? tr("widget.module_shop_mobdrop.syncing")
                : tr(cfg.enabled ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off");
        int badgeColor = !MobDropClientState.received
                ? ShopTheme.text2()
                : (cfg.enabled ? ShopTheme.green() : ShopTheme.red());

        float top = HomeWidgetKit.header(c, ctx, title, badge, badgeColor);
        String earnedStr = MobDropClientState.received ? V2.money(s.todayEarned) + " " + cur : "—";
        String killsSub = MobDropClientState.received
                ? tr("widget.module_shop_mobdrop.today_kills_fmt", s.todayKills)
                : tr("widget.module_shop_mobdrop.bounty.tip_sync");

        if (ctx.size() == HomeWidget.Size.SMALL) {
            float midY = Math.min(bottom - 18.0F, top + Math.max(14.0F, (bottom - top) * 0.42F));
            V2.bold(c, earnedStr, 10.5F, ShopTheme.adaptiveAccent(ShopTheme.gold()),
                    ix, midY, iw, Text.Align.LEFT);
            V2.text(c, killsSub, V2.FS_XS, ShopTheme.text2(),
                    ix, bottom - 4.0F, iw, Text.Align.LEFT);
            return;
        }

        if (ctx.size() == HomeWidget.Size.MEDIUM) {
            float rowY = top + Math.max(14.0F, (bottom - top) * 0.34F);
            float iconOff = HomeWidgetKit.iconBox(c, ctx.items(), BOUNTY_ICON, ix, rowY, ShopTheme.gold());
            float textX = ix + iconOff;
            float textW = Math.max(20.0F, iw - iconOff);
            V2.bold(c, earnedStr, 11.5F, ShopTheme.adaptiveAccent(ShopTheme.gold()),
                    textX, rowY - 3.0F, textW, Text.Align.LEFT);
            V2.medium(c, killsSub, V2.FS_XS, ShopTheme.text2(),
                    textX, rowY + 8.0F, textW, Text.Align.LEFT);

            float pillX = ix;
            float pillCy = bottom - 5.5F;
            float rightLim = ix + iw;
            if (MobDropClientState.received) {
                if (cfg.antiFarm.enabled && pillX + 46.0F <= rightLim) {
                    pillX += HomeWidgetKit.pillLeft(c,
                            tr("gui.module_shop_mobdrop.antifarm_on"), ShopTheme.accent(), pillX, pillCy) + 4.0F;
                }
                if (cfg.deathLoss != null && cfg.deathLoss.enabled && pillX + 54.0F <= rightLim) {
                    HomeWidgetKit.pillLeft(c,
                            tr("widget.module_shop_mobdrop.death_drop_short", shortDeathRule(cfg.deathLoss, star)),
                            ShopTheme.red(), pillX, pillCy);
                } else if (rightLim - pillX >= 42.0F) {
                    float avail = rightLim - pillX;
                    String totalText = tr("gui.module_shop_mobdrop.stat_total_earned") + " " + V2.money(s.totalEarned);
                    V2.text(c, totalText, V2.FS_XS, ShopTheme.text3(),
                            pillX, pillCy, avail, Text.Align.RIGHT);
                }
            }
            return;
        }

        // LARGE (2x2)
        float heroY = top + 16.0F;
        float iconOff = HomeWidgetKit.iconBox(c, ctx.items(), BOUNTY_ICON, ix, heroY, ShopTheme.gold());
        float textX = ix + iconOff;
        float textW = Math.max(20.0F, iw - iconOff);
        V2.text(c, tr("gui.module_shop_mobdrop.stat_today_earned"), V2.FS_XS, ShopTheme.text3(),
                textX, heroY - 6.5F, textW, Text.Align.LEFT);
        V2.bold(c, earnedStr, 12.5F, ShopTheme.adaptiveAccent(ShopTheme.gold()),
                textX, heroY + 6.0F, textW, Text.Align.LEFT);

        float divY = heroY + 19.0F;
        Draw.hairline(c, ix, divY, iw, Draw.alpha(ShopTheme.borderDim(), 0.55F));

        // 2x2 subtle metrics (no nested glassCard — flat translucent cells with zero extra blur)
        float gridTop = divY + 8.0F;
        float footerReserve = 18.0F;
        float gridH = Math.max(36.0F, bottom - footerReserve - gridTop);
        float gap = 5.0F;
        float cellW = (iw - gap) * 0.5F;
        float cellH = (gridH - gap) * 0.5F;
        drawMiniMetric(c, ix, gridTop, cellW, cellH,
                tr("gui.module_shop_mobdrop.stat_today_kills"),
                MobDropClientState.received ? String.valueOf(s.todayKills) : "—",
                ShopTheme.accent());
        drawMiniMetric(c, ix + cellW + gap, gridTop, cellW, cellH,
                tr("gui.module_shop_mobdrop.stat_total_earned"),
                MobDropClientState.received ? V2.money(s.totalEarned) + " " + cur : "—",
                ShopTheme.green());
        drawMiniMetric(c, ix, gridTop + cellH + gap, cellW, cellH,
                tr("gui.module_shop_mobdrop.stat_max_drop"),
                MobDropClientState.received ? V2.money(s.maxSingleDrop) + " " + cur : "—",
                ShopTheme.text(), false);
        drawMiniMetric(c, ix + cellW + gap, gridTop + cellH + gap, cellW, cellH,
                tr("widget.module_shop_mobdrop.rule_count_label"),
                MobDropClientState.received ? String.valueOf(MobDropClientState.rules().size()) : "—",
                ShopTheme.text2(), false);

        // Bottom pill summary
        float pillX = ix;
        float pillCy = bottom - 5.5F;
        float rightLim = ix + iw;
        if (MobDropClientState.received && cfg.antiFarm.enabled && pillX + 46.0F <= rightLim) {
            pillX += HomeWidgetKit.pillLeft(c,
                    tr("gui.module_shop_mobdrop.antifarm_on"), ShopTheme.accent(), pillX, pillCy) + 4.0F;
        }
        if (MobDropClientState.received && cfg.deathLoss != null && cfg.deathLoss.enabled && pillX + 54.0F <= rightLim) {
            HomeWidgetKit.pillLeft(c,
                    tr("widget.module_shop_mobdrop.death_drop_short", shortDeathRule(cfg.deathLoss, star)),
                    ShopTheme.red(), pillX, pillCy);
        } else if (MobDropClientState.received && rightLim - pillX >= 40.0F) {
            float avail = rightLim - pillX;
            V2.text(c, tr("gui.module_shop_mobdrop.foot_left",
                            MobDropClientState.rules().size(), cfg.aggregateWindowSeconds, cur),
                    V2.FS_XS, ShopTheme.text3(), pillX, pillCy, avail, Text.Align.RIGHT);
        }
    }

    private static void drawMiniMetric(Canvas c, float x, float y, float w, float h,
                                       String label, String value, int valueColor) {
        drawMiniMetric(c, x, y, w, h, label, value, valueColor, true);
    }

    private static void drawMiniMetric(Canvas c, float x, float y, float w, float h,
                                       String label, String value, int valueColor, boolean semanticAccent) {
        int bg = Draw.alpha(ShopTheme.borderDim(), ShopTheme.dark() ? 0.16F : 0.12F);
        Draw.fill(c, x, y, w, h, ShopTheme.STAGE_CARD_R, bg);
        V2.text(c, label, V2.FS_XS, ShopTheme.text3(), x + 6.0F, y + Math.min(8.5F, h * 0.34F),
                Math.max(12.0F, w - 12.0F), Text.Align.LEFT);
        int fg = semanticAccent ? ShopTheme.adaptiveAccent(valueColor) : valueColor;
        V2.semibold(c, value, V2.FS, fg,
                x + 6.0F, y + Math.min(h - 7.5F, h * 0.70F),
                Math.max(12.0F, w - 12.0F), Text.Align.LEFT);
    }

    private static String shortDeathRule(DeathLossConfig dl, String starCurrency) {
        return switch (LossMode.parse(dl.mode)) {
            case FIXED -> V2.money(dl.fixedAmount) + " " + starCurrency;
            case RANGE -> V2.money(dl.minLoss) + "~" + V2.money(dl.maxLoss) + " " + starCurrency;
            case PERCENT -> MobDropClientState.formatPercent(dl.percent) + "%";
        };
    }

    private static String activeCurrency(HomeWidget.Context ctx) {
        if (ctx != null && ctx.activeCurrency() != null) {
            String n = ctx.activeCurrency().displayName();
            if (n != null && !n.isBlank()) {
                return n;
            }
        }
        return MobDropClientState.currencyName;
    }

    private static String starCurrency(HomeWidget.Context ctx) {
        if (ctx != null) {
            String n = ctx.currencyName();
            if (n != null && !n.isBlank()) {
                return n;
            }
        }
        return MobDropClientState.starCurrencyName;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}
