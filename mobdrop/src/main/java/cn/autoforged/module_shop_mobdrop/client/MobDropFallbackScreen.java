package cn.autoforged.module_shop_mobdrop.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 纯原版 {@link GuiGraphics} 回退界面（无任何 AtomLib / Skija 引用）：
 * 在非 Windows 或 AtomLib 降级时自动启用，支持查看统计、掉落规则与死亡掉星币规则，OP 可快捷切换开关与热重载。
 */
public final class MobDropFallbackScreen extends Screen {
    private static final int PAGE_SIZE = 7;
    private int page = 0;

    public MobDropFallbackScreen() {
        super(Component.translatable("gui.module_shop_mobdrop.title"));
    }

    @Override
    protected void init() {
        super.init();
        MobDropClientState.requestSync();
        rebuildWidgets();
    }

    public void refreshFromState() {
        rebuildWidgets();
    }

    @Override
    protected void rebuildWidgets() {
        clearWidgets();
        int panelW = Math.min(460, this.width - 24);
        int left = (this.width - panelW) / 2;
        int top = 22;

        int bx = left;
        if (MobDropClientState.isAdmin) {
            MobDropConfigData cfg = MobDropClientState.config;
            addRenderableWidget(Button.builder(
                    Component.translatable(cfg.enabled ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off"),
                    b -> MobDropClientState.sendToggleEnabled()
            ).bounds(bx, top, 66, 18).build());
            bx += 70;

            addRenderableWidget(Button.builder(
                    Component.translatable(cfg.antiFarm.enabled ? "gui.module_shop_mobdrop.antifarm_on" : "gui.module_shop_mobdrop.antifarm_off"),
                    b -> MobDropClientState.sendToggleAntiFarm()
            ).bounds(bx, top, 76, 18).build());
            bx += 80;

            addRenderableWidget(Button.builder(
                    Component.translatable(cfg.deathLoss.enabled ? "gui.module_shop_mobdrop.death_on" : "gui.module_shop_mobdrop.death_off"),
                    b -> MobDropClientState.sendToggleDeathLoss()
            ).bounds(bx, top, 82, 18).build());
            bx += 86;

            addRenderableWidget(Button.builder(
                    Component.translatable("gui.module_shop_mobdrop.btn_reload"),
                    b -> MobDropClientState.sendReload()
            ).bounds(bx, top, 66, 18).build());
        }

        addRenderableWidget(Button.builder(
                Component.translatable("gui.module_shop_mobdrop.btn_back"),
                b -> ShopModules.back()
        ).bounds(left + panelW - 64, top, 64, 18).build());

        List<MobDropRule> rules = MobDropClientState.rules();
        int maxPage = Math.max(0, (rules.size() - 1) / PAGE_SIZE);
        this.page = Math.max(0, Math.min(this.page, maxPage));

        int footerY = this.height - 28;
        Button prev = addRenderableWidget(Button.builder(
                Component.translatable("gui.module_shop_mobdrop.btn_prev"),
                b -> {
                    this.page = Math.max(0, this.page - 1);
                    rebuildWidgets();
                }).bounds(left, footerY, 64, 18).build());
        prev.active = this.page > 0;

        Button next = addRenderableWidget(Button.builder(
                Component.translatable("gui.module_shop_mobdrop.btn_next"),
                b -> {
                    this.page = Math.min(maxPage, this.page + 1);
                    rebuildWidgets();
                }).bounds(left + 70, footerY, 64, 18).build());
        next.active = this.page < maxPage;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        int panelW = Math.min(460, this.width - 24);
        int left = (this.width - panelW) / 2;

        g.fill(left - 6, 12, left + panelW + 6, this.height - 8, 0xCC181B24);
        g.drawCenteredString(this.font, this.title, this.width / 2, 8, 0xFFF2C15A);

        var s = MobDropClientState.stats;
        String cur = MobDropClientState.currencyName;
        String statLine = Component.translatable("gui.module_shop_mobdrop.stat_today_earned").getString() + ": "
                + s.todayEarned + " " + cur + " (" + s.todayKills + ")  |  "
                + Component.translatable("gui.module_shop_mobdrop.stat_total_earned").getString() + ": "
                + s.totalEarned + " " + cur + "  |  "
                + Component.translatable("gui.module_shop_mobdrop.stat_max_drop").getString() + ": "
                + s.maxSingleDrop + " " + cur;
        g.drawString(this.font, statLine, left, 46, 0xFFE6E8EE, false);

        DeathLossConfig dl = MobDropClientState.config.deathLoss;
        String deathSummary = formatDeathSummary(dl, MobDropClientState.starCurrencyName);
        g.drawString(this.font, deathSummary, left, 58, dl.enabled ? 0xFFFF9A8B : 0xFF9AA3B2, false);

        List<MobDropRule> rules = MobDropClientState.rules();
        int start = this.page * PAGE_SIZE;
        int end = Math.min(rules.size(), start + PAGE_SIZE);
        int y = 74;
        for (int i = start; i < end; i++) {
            MobDropRule r = rules.get(i);
            int bg = (i % 2 == 0) ? 0x44262B3A : 0x22262B3A;
            g.fill(left, y, left + panelW, y + 16, bg);
            String label = (r.displayName != null && !r.displayName.isBlank()) ? r.displayName : r.target;
            String info = r.minAmount + "~" + r.maxAmount + " " + cur + "  (" + Math.round(r.chance * 100.0D) + "%)";
            g.drawString(this.font, label, left + 4, y + 4, r.enabled ? 0xFFFFFFFF : 0xFF888E99, false);
            int infoW = this.font.width(info);
            g.drawString(this.font, info, left + panelW - infoW - 4, y + 4, r.enabled ? 0xFFF2C15A : 0xFF777C86, false);
            y += 18;
        }

        String notice = MobDropClientState.activeNotice();
        if (!notice.isEmpty()) {
            int nw = this.font.width(notice);
            g.drawString(this.font, notice, left + panelW - nw, this.height - 23,
                    MobDropClientState.noticeOk ? 0xFF7BE0A8 : 0xFFFF8080, false);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private static String formatDeathSummary(DeathLossConfig dl, String star) {
        if (dl == null || !dl.enabled) {
            return Component.translatable("gui.module_shop_mobdrop.death_off").getString();
        }
        String rule = switch (DeathLossEngine.LossMode.parse(dl.mode)) {
            case FIXED -> dl.fixedAmount + " " + star;
            case RANGE -> dl.minLoss + "~" + dl.maxLoss + " " + star;
            case PERCENT -> MobDropClientState.formatPercent(dl.percent) + "%";
        };
        return Component.translatable("gui.module_shop_mobdrop.death_pill_active", rule).getString();
    }

    @Override
    public void onClose() {
        ShopModules.back();
    }
}
