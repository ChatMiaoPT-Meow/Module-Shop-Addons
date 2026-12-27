package cn.autoforged.module_shop_quest.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgetKit;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop_quest.QuestMod;
import io.github.humbleui.skija.Canvas;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 发现首页 / 个人页「通行证进度」响应式小组件（仅客户端加载）。
 * <p>
 * 支持 {@link HomeWidget.Size#SMALL}（1×1）与 {@link HomeWidget.Size#MEDIUM}（2×1），
 * 宿主统一绘制 Apple WWDC25 液态玻璃卡片外壳，内部严禁自绘不透明底板或装饰性边缘横条。
 */
public final class QuestHomeWidget {
    private static final String WIDGET_ID = "quest_pass_progress";
    private static final ItemStack PASS_ICON = new ItemStack(Items.NETHER_STAR);

    private QuestHomeWidget() {
    }

    public static void register() {
        HomeWidgetKit.builder(WIDGET_ID)
                .displayName(() -> Component.translatable("widget.module_shop_quest.pass_progress"))
                .sizes(HomeWidget.Size.SMALL, HomeWidget.Size.MEDIUM)
                .defaultSize(HomeWidget.Size.MEDIUM)
                .defaultEnabled(true)
                .hostChrome(true)
                .order(45)
                .tooltip(() -> Component.translatable("widget.module_shop_quest.pass_progress.tip"))
                .openModuleOnClick(QuestMod.MODID)
                .menuActions(ctx -> List.of(
                        HomeWidget.MenuAction.of(
                                "open_pass",
                                Component.translatable("widget.module_shop_quest.open_pass"),
                                () -> ctx.openModule(QuestMod.MODID))
                ))
                .renderer(QuestHomeWidget::render)
                .register();
    }

    private static void render(Canvas c, HomeWidget.Context ctx) {
        float x = ctx.x();
        float y = ctx.y();
        float w = ctx.w();
        float h = ctx.h();
        float pad = Math.min(ctx.pad(), Math.min(w, h) * 0.14F);
        float ix = x + pad;
        float iw = Math.max(24.0F, w - pad * 2.0F);
        String title = Component.translatable("widget.module_shop_quest.pass_progress").getString();

        if (!QuestClientState.received()) {
            float top = HomeWidgetKit.header(c, ctx, title,
                    Component.translatable("widget.module_shop_quest.syncing").getString(),
                    ShopTheme.text3());
            V2.text(c, Component.translatable("widget.module_shop_quest.not_synced").getString(),
                    V2.FS_XS, ShopTheme.text2(), ix, top + Math.max(10.0F, (y + h - top - pad) * 0.5F),
                    iw, Text.Align.LEFT);
            return;
        }

        int lv = QuestClientState.currentLevel();
        int maxLv = Math.max(1, QuestClientState.maxLevel());
        long pts = QuestClientState.seasonPoints();
        long prevReq = QuestClientState.levelPrevReq();
        long nextReq = QuestClientState.levelNextReq();
        boolean maxed = lv >= maxLv || nextReq <= prevReq;
        float ratio = maxed ? 1.0F : Math.max(0.0F, Math.min(1.0F, (float) (pts - prevReq) / (float) (nextReq - prevReq)));

        int claimable = QuestClientState.totalClaimable();
        int questClaimable = QuestClientState.countQuestClaimable(QuestClientState.dailyRows())
                + QuestClientState.countQuestClaimable(QuestClientState.weeklyRows());
        int passClaimable = QuestClientState.countPassClaimable();

        String badge = claimable > 0
                ? Component.translatable("widget.module_shop_quest.claimable_badge", claimable).getString()
                : ("Lv." + lv + "/" + maxLv);
        int badgeColor = claimable > 0 ? ShopTheme.green() : ShopTheme.gold();

        float top = HomeWidgetKit.header(c, ctx, title, badge, badgeColor);
        float barY = y + h - pad - 15.0F;
        float footCy = y + h - pad - 3.5F;

        if (ctx.size() == HomeWidget.Size.SMALL || iw < 138.0F) {
            float kpiCy = top + Math.max(11.0F, (barY - top) * 0.48F);
            String lvTxt = "Lv." + lv;
            float lvW = V2.bold(c, lvTxt, 12.0F, ShopTheme.text(), ix, kpiCy, iw * 0.72F, Text.Align.LEFT);
            if (iw - lvW >= 24.0F) {
                V2.text(c, "/" + maxLv, V2.FS_S, ShopTheme.text3(), ix + lvW + 2.0F, kpiCy + 1.5F,
                        Math.max(16.0F, iw - lvW - 2.0F), Text.Align.LEFT);
            }
            HomeWidgetKit.progressBar(c, ix, barY, iw, ratio,
                    claimable > 0 ? ShopTheme.green() : ShopTheme.accent());

            String sub = maxed
                    ? Component.translatable("widget.module_shop_quest.maxed_short", V2.money(pts)).getString()
                    : (claimable > 0
                    ? Component.translatable("widget.module_shop_quest.claimable_short", claimable).getString()
                    : (V2.money(Math.max(0L, pts - prevReq)) + " / " + V2.money(Math.max(1L, nextReq - prevReq))));
            int subColor = claimable > 0 ? ShopTheme.adaptiveAccent(ShopTheme.green()) : ShopTheme.text2();
            V2.medium(c, sub, V2.FS_XS, subColor, ix, footCy, iw, Text.Align.LEFT);
            return;
        }

        // MEDIUM (2×1)：图标槽 + 主等级指标 + 任务可领概览 + 进度条 + 底部双侧元数据
        float rowCy = top + Math.max(14.0F, (barY - top) * 0.48F);
        float iconOff = HomeWidgetKit.iconBox(c, ctx.items(), PASS_ICON, ix, rowCy, ShopTheme.gold());
        float textX = ix + iconOff;
        float textW = Math.max(40.0F, iw - iconOff);

        String lvMain = "Lv." + lv;
        float lvW = V2.bold(c, lvMain, 13.0F, ShopTheme.text(), textX, rowCy - 1.0F, textW * 0.55F, Text.Align.LEFT);
        V2.text(c, "/ " + maxLv, V2.FS_S, ShopTheme.text3(), textX + lvW + 3.0F, rowCy + 1.0F,
                Math.max(20.0F, textW * 0.40F), Text.Align.LEFT);

        String rightSummary = questClaimable > 0
                ? Component.translatable("widget.module_shop_quest.daily_short", questClaimable).getString()
                : QuestClientState.seasonName();
        int rightColor = questClaimable > 0 ? ShopTheme.adaptiveAccent(ShopTheme.gold()) : ShopTheme.text2();
        V2.medium(c, rightSummary, V2.FS_S, rightColor, textX, rowCy, textW, Text.Align.RIGHT);

        HomeWidgetKit.progressBar(c, ix, barY, iw, ratio,
                claimable > 0 ? ShopTheme.green() : ShopTheme.accent());

        String ptsLeft = maxed
                ? Component.translatable("widget.module_shop_quest.maxed_short", V2.money(pts)).getString()
                : Component.translatable("widget.module_shop_quest.pts_label",
                V2.money(Math.max(0L, pts - prevReq)),
                V2.money(Math.max(1L, nextReq - prevReq))).getString();
        V2.text(c, ptsLeft, V2.FS_XS, ShopTheme.text2(), ix, footCy, iw * 0.58F, Text.Align.LEFT);

        String footRight;
        int footRightColor;
        if (claimable > 0) {
            footRight = passClaimable > 0
                    ? Component.translatable("widget.module_shop_quest.claimable_short", claimable).getString()
                    : Component.translatable("widget.module_shop_quest.daily_short", questClaimable).getString();
            footRightColor = ShopTheme.adaptiveAccent(ShopTheme.green());
        } else {
            footRight = Component.translatable("widget.module_shop_quest.click_to_open").getString();
            footRightColor = ShopTheme.text3();
        }
        V2.medium(c, footRight, V2.FS_XS, footRightColor, ix + iw * 0.55F, footCy, iw * 0.45F, Text.Align.RIGHT);
    }
}
