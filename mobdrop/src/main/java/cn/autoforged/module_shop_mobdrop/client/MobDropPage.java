package cn.autoforged.module_shop_mobdrop.client;

import cn.autoforged.module_shop.api.client.AddonFrame;
import cn.autoforged.module_shop.api.client.AddonPage;
import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.ListTable;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop.client.ui.widget.SkiaTextField;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine.LossMode;
import cn.autoforged.module_shop_mobdrop.server.DropRuleMatcher;
import cn.autoforged.module_shop_mobdrop.server.DropRuleMatcher.MatcherKind;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 「打怪掉钱 & 死亡掉星币」商店侧栏页面（UI v2 全皮肤自适应）：
 * <ul>
 *     <li><b>掉落总览</b>：个人今日/累计收益卡片、防刷与死亡掉币状态标签、可搜索可排序的掉落规则表；</li>
 *     <li><b>打怪配置（OP）</b>：打怪总开关与多层防刷怪塔开关、参数调节、规则增删改与 JSON 热重载；</li>
 *     <li><b>死亡掉落（OP）</b>：死亡掉落星币开关、百分比/固定/区间模式切换、自由化数值填写与实时试算预览。</li>
 * </ul>
 */
public final class MobDropPage implements AddonPage {
    private static final float PAD = 8.0F;
    private static final float GAP = 5.0F;

    /** 最近一次绘制时间戳（仅供开发期 {@link MobDropTour} 判断页面处于活跃渲染状态）。 */
    static volatile long lastRenderTimeMs = 0L;

    private static final ListTable OVERVIEW_TABLE = new ListTable();
    private static final ListTable ADMIN_TABLE = new ListTable();

    private record HitZone(float x, float y, float w, float h, Runnable action) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final List<HitZone> hitZones = new ArrayList<>();
    private final float[] segHovers = new float[3];
    private float[][] segRects = new float[0][];
    private float segY;

    private boolean syncRequestedThisOpen;
    private long lastSyncRequestMs;
    private List<MobDropRule> filteredOverview = List.of();
    private List<MobDropRule> adminRulesSnapshot = List.of();

    // Tab 0 搜索框
    private SkiaTextField searchField;

    // Tab 1 打怪掉钱配置输入框
    private SkiaTextField aggSecField;
    private SkiaTextField lootingPctField;
    private SkiaTextField chunkWinField;
    private SkiaTextField chunkFullField;
    private SkiaTextField chunkMaxField;
    private SkiaTextField ruleTargetField;
    private SkiaTextField ruleMinField;
    private SkiaTextField ruleMaxField;
    private SkiaTextField ruleChanceField;

    // Tab 2 死亡掉落星币配置输入框
    private SkiaTextField deathPercentField;
    private SkiaTextField deathFixedField;
    private SkiaTextField deathMinField;
    private SkiaTextField deathMaxField;
    private SkiaTextField deathProtectedField;
    private SkiaTextField deathPvpRatioField;
    private SkiaTextField deathCooldownField;

    @Override
    public void init(AddonPageHost host) {
        this.searchField = buildField(host, 64, "gui.module_shop_mobdrop.search_hint",
                MobDropClientState.searchQuery, v -> MobDropClientState.searchQuery = v, 0, true);

        this.aggSecField = buildField(host, 3, "3", MobDropClientState.draftAggSec,
                v -> { MobDropClientState.draftAggSec = v; MobDropClientState.draftDirty = true; }, 1, false);
        this.lootingPctField = buildField(host, 4, "15", MobDropClientState.draftLootingPct,
                v -> { MobDropClientState.draftLootingPct = v; MobDropClientState.draftDirty = true; }, 1, false);
        this.chunkWinField = buildField(host, 5, "300", MobDropClientState.draftChunkWindow,
                v -> { MobDropClientState.draftChunkWindow = v; MobDropClientState.draftDirty = true; }, 1, false);
        this.chunkFullField = buildField(host, 5, "20", MobDropClientState.draftChunkFull,
                v -> { MobDropClientState.draftChunkFull = v; MobDropClientState.draftDirty = true; }, 1, false);
        this.chunkMaxField = buildField(host, 5, "40", MobDropClientState.draftChunkMax,
                v -> { MobDropClientState.draftChunkMax = v; MobDropClientState.draftDirty = true; }, 1, false);

        this.ruleTargetField = buildField(host, 96, "gui.module_shop_mobdrop.hint_target",
                MobDropClientState.ruleTarget, v -> MobDropClientState.ruleTarget = v, 0, true);
        this.ruleMinField = buildField(host, 10, "gui.module_shop_mobdrop.hint_min",
                MobDropClientState.ruleMin, v -> MobDropClientState.ruleMin = v, 1, false);
        this.ruleMaxField = buildField(host, 10, "gui.module_shop_mobdrop.hint_max",
                MobDropClientState.ruleMax, v -> MobDropClientState.ruleMax = v, 1, false);
        this.ruleChanceField = buildField(host, 3, "gui.module_shop_mobdrop.hint_chance",
                MobDropClientState.ruleChancePct, v -> MobDropClientState.ruleChancePct = v, 1, false);

        this.deathPercentField = buildField(host, 6, "10", MobDropClientState.deathDraftPercent,
                v -> { MobDropClientState.deathDraftPercent = v; MobDropClientState.deathDraftDirty = true; }, 2, false);
        this.deathFixedField = buildField(host, 12, "50", MobDropClientState.deathDraftFixed,
                v -> { MobDropClientState.deathDraftFixed = v; MobDropClientState.deathDraftDirty = true; }, 1, false);
        this.deathMinField = buildField(host, 12, "0", MobDropClientState.deathDraftMin,
                v -> { MobDropClientState.deathDraftMin = v; MobDropClientState.deathDraftDirty = true; }, 1, false);
        this.deathMaxField = buildField(host, 12, "0", MobDropClientState.deathDraftMax,
                v -> { MobDropClientState.deathDraftMax = v; MobDropClientState.deathDraftDirty = true; }, 1, false);
        this.deathProtectedField = buildField(host, 12, "0", MobDropClientState.deathDraftProtected,
                v -> { MobDropClientState.deathDraftProtected = v; MobDropClientState.deathDraftDirty = true; }, 1, false);
        this.deathPvpRatioField = buildField(host, 3, "100", MobDropClientState.deathDraftPvpRatioPct,
                v -> { MobDropClientState.deathDraftPvpRatioPct = v; MobDropClientState.deathDraftDirty = true; }, 1, false);
        this.deathCooldownField = buildField(host, 5, "0", MobDropClientState.deathDraftCooldownSec,
                v -> { MobDropClientState.deathDraftCooldownSec = v; MobDropClientState.deathDraftDirty = true; }, 1, false);

        this.syncRequestedThisOpen = false;
    }

    /** filterMode: 0 = 任意文本，1 = 仅整数，2 = 整数或小数（如百分比 2.5）。 */
    private static SkiaTextField buildField(AddonPageHost host, int maxLen, String hintKeyOrLiteral,
                                            String initial, Consumer<String> onChange,
                                            int filterMode, boolean clearable) {
        String hint = hintKeyOrLiteral.startsWith("gui.")
                ? Component.translatable(hintKeyOrLiteral).getString() : hintKeyOrLiteral;
        SkiaTextField f = new SkiaTextField(host.screen(), host.font(), maxLen)
                .placeholder(hint)
                .fontSize(V2.FS_S)
                .clearable(clearable);
        if (filterMode == 1) {
            f.filteredBox().setFilter(s -> s.chars().allMatch(Character::isDigit));
        } else if (filterMode == 2) {
            f.filteredBox().setFilter(s -> s.matches("[0-9]*\\.?[0-9]*"));
        }
        f.setValue(initial == null ? "" : initial);
        f.onChange(onChange);
        host.registerInput(f.editBox());
        return f;
    }

    private List<SkiaTextField> allFields() {
        List<SkiaTextField> list = new ArrayList<>(17);
        if (searchField != null) list.add(searchField);
        list.addAll(mobAdminFields());
        list.addAll(deathAdminFields());
        return list;
    }

    private List<SkiaTextField> mobAdminFields() {
        List<SkiaTextField> list = new ArrayList<>(9);
        if (aggSecField != null) list.add(aggSecField);
        if (lootingPctField != null) list.add(lootingPctField);
        if (chunkWinField != null) list.add(chunkWinField);
        if (chunkFullField != null) list.add(chunkFullField);
        if (chunkMaxField != null) list.add(chunkMaxField);
        if (ruleTargetField != null) list.add(ruleTargetField);
        if (ruleMinField != null) list.add(ruleMinField);
        if (ruleMaxField != null) list.add(ruleMaxField);
        if (ruleChanceField != null) list.add(ruleChanceField);
        return list;
    }

    private List<SkiaTextField> deathAdminFields() {
        List<SkiaTextField> list = new ArrayList<>(7);
        if (deathPercentField != null) list.add(deathPercentField);
        if (deathFixedField != null) list.add(deathFixedField);
        if (deathMinField != null) list.add(deathMinField);
        if (deathMaxField != null) list.add(deathMaxField);
        if (deathProtectedField != null) list.add(deathProtectedField);
        if (deathPvpRatioField != null) list.add(deathPvpRatioField);
        if (deathCooldownField != null) list.add(deathCooldownField);
        return list;
    }

    private static void syncField(SkiaTextField field, String expected) {
        if (field != null && !field.isFocused()) {
            String safe = expected == null ? "" : expected;
            if (!field.value().equals(safe)) {
                field.setValue(safe);
            }
        }
    }

    private static void hideAll(List<SkiaTextField> fields) {
        for (SkiaTextField f : fields) {
            f.visible(false);
        }
    }

    // ------------------------------------------------------------------ 渲染

    @Override
    public void render(Canvas c, AddonFrame f) {
        lastRenderTimeMs = System.currentTimeMillis();
        if (!this.syncRequestedThisOpen) {
            this.syncRequestedThisOpen = true;
            long now = System.currentTimeMillis();
            if (!MobDropClientState.received || (now - this.lastSyncRequestMs) >= 2_500L) {
                this.lastSyncRequestMs = now;
                MobDropClientState.requestSync();
            }
        }
        this.hitZones.clear();

        String currency = liveCurrency(f.host());
        String starCurrency = liveStarCurrency(f.host());
        float x = f.x();
        float y = f.y();
        float w = f.w();
        float bodyTop = y + V2.BAR;
        float footY = y + f.h() - V2.FOOT;
        float bodyH = Math.max(40.0F, footY - bodyTop);

        int tab = MobDropClientState.isAdmin ? Math.max(0, Math.min(2, MobDropClientState.activeTab)) : 0;
        drawToolbar(c, f, currency, starCurrency, tab);

        if (tab == 0) {
            hideAll(mobAdminFields());
            hideAll(deathAdminFields());
            drawOverview(c, f, x, bodyTop, w, bodyH, currency, starCurrency);
        } else if (tab == 1) {
            if (this.searchField != null) this.searchField.visible(false);
            hideAll(deathAdminFields());
            drawAdmin(c, f, x, bodyTop, w, bodyH, currency);
        } else {
            if (this.searchField != null) this.searchField.visible(false);
            hideAll(mobAdminFields());
            drawDeathAdmin(c, f, x, bodyTop, w, bodyH, starCurrency);
        }

        String notice = MobDropClientState.activeNotice();
        String leftFoot = tr("gui.module_shop_mobdrop.foot_left",
                MobDropClientState.rules().size(),
                MobDropClientState.config.aggregateWindowSeconds,
                currency);
        String rightFoot = notice.isEmpty() ? tr("gui.module_shop_mobdrop.foot_right") : notice;
        drawFooter(c, x, footY, w, leftFoot, rightFoot, notice.isEmpty() ? ShopTheme.text3()
                : (MobDropClientState.noticeOk ? ShopTheme.green() : ShopTheme.red()));
    }

    private void drawToolbar(Canvas c, AddonFrame f, String currency, String starCurrency, int activeTab) {
        float x = f.x();
        float y = f.y();
        float w = f.w();
        float cy = y + V2.BAR / 2.0F;
        Draw.fill(c, x, y, w, V2.BAR, 0, ShopTheme.sidebar());
        Draw.hairline(c, x, y + V2.BAR - 0.5F, w, ShopTheme.borderDim());

        float tx = x + PAD;
        String title = tr("gui.module_shop_mobdrop.title");
        float tw = V2.width(title, V2.FS_T, true);
        V2.bold(c, title, V2.FS_T, ShopTheme.text(), tx, cy, tw + 4.0F, Text.Align.LEFT);
        tx += tw + 6.0F;

        // 右侧余额先占位，决定中间留给分段器与徽章的可用宽度
        String balStr = V2.money(f.host().activeBalance()) + " " + currency;
        float balW = V2.width(balStr, V2.FS_S, true);
        float rightEdge = x + w - PAD;
        V2.bold(c, balStr, V2.FS_S, ShopTheme.gold(), rightEdge - balW, cy, balW + 2.0F, Text.Align.RIGHT);
        rightEdge -= balW + 8.0F;

        float segLeftBound = rightEdge;
        if (MobDropClientState.isAdmin) {
            String[] labels = {
                    tr("gui.module_shop_mobdrop.tab_overview"),
                    tr("gui.module_shop_mobdrop.tab_admin"),
                    tr("gui.module_shop_mobdrop.tab_death")
            };
            float estW = V2.width(labels[0], V2.FS_S, true)
                    + V2.width(labels[1], V2.FS_S, true)
                    + V2.width(labels[2], V2.FS_S, true) + 46.0F;
            float sx = Math.max(tx + 4.0F, rightEdge - estW);
            this.segY = y + (V2.BAR - V2.CTRL) / 2.0F;
            for (int i = 0; i < 3; i++) {
                boolean overSeg = i < this.segRects.length
                        && f.mouseX() >= this.segRects[i][0]
                        && f.mouseX() < this.segRects[i][0] + this.segRects[i][1]
                        && f.mouseY() >= this.segY && f.mouseY() < this.segY + V2.CTRL;
                this.segHovers[i] = overSeg ? 1.0F : 0.0F;
            }
            this.segRects = V2.segmented(c, labels, activeTab, sx, this.segY, this.segHovers);
            segLeftBound = sx - 6.0F;
        } else {
            this.segRects = new float[0][];
        }

        MobDropConfigData cfg = MobDropClientState.config;
        if (tx + 34.0F < segLeftBound) {
            tx += V2.tag(c,
                    tr(cfg.enabled ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off"),
                    cfg.enabled ? ShopTheme.green() : ShopTheme.red(),
                    tx, cy);
        }
        if (tx + 42.0F < segLeftBound) {
            tx += V2.tag(c,
                    tr(cfg.antiFarm.enabled ? "gui.module_shop_mobdrop.antifarm_on" : "gui.module_shop_mobdrop.antifarm_off"),
                    cfg.antiFarm.enabled ? ShopTheme.accent() : ShopTheme.gold(),
                    tx, cy);
        }
        if (cfg.deathLoss != null && cfg.deathLoss.enabled && tx + 52.0F < segLeftBound) {
            V2.tag(c,
                    tr("gui.module_shop_mobdrop.death_pill_active", shortDeathRule(cfg.deathLoss, starCurrency)),
                    ShopTheme.red(),
                    tx, cy);
        }
    }

    // ------------------------------------------------------------------ Tab 0：掉落总览

    private void drawOverview(Canvas c, AddonFrame f, float x, float top, float w, float h,
                              String currency, String starCurrency) {
        float curY = top + 6.0F;

        // 1. 顶部 4 张统计卡片
        float cardH = 29.0F;
        float cardsW = w - PAD * 2.0F;
        float cw = (cardsW - GAP * 3.0F) / 4.0F;
        var s = MobDropClientState.stats;
        drawStatCard(c, x + PAD, curY, cw, cardH,
                tr("gui.module_shop_mobdrop.stat_today_earned"),
                V2.money(s.todayEarned) + " " + currency, ShopTheme.gold());
        drawStatCard(c, x + PAD + (cw + GAP), curY, cw, cardH,
                tr("gui.module_shop_mobdrop.stat_today_kills"),
                String.valueOf(s.todayKills), ShopTheme.accent());
        drawStatCard(c, x + PAD + (cw + GAP) * 2.0F, curY, cw, cardH,
                tr("gui.module_shop_mobdrop.stat_total_earned"),
                V2.money(s.totalEarned) + " " + currency, ShopTheme.green());
        drawStatCard(c, x + PAD + (cw + GAP) * 3.0F, curY, cw, cardH,
                tr("gui.module_shop_mobdrop.stat_max_drop"),
                V2.money(s.maxSingleDrop) + " " + currency, ShopTheme.text());
        curY += cardH + 6.0F;

        // 2. 搜索框 + 防刷 & 死亡掉币摘要徽章
        float searchW = Math.min(185.0F, Math.max(105.0F, w * 0.34F));
        if (this.searchField != null) {
            syncField(this.searchField, MobDropClientState.searchQuery);
            this.searchField.visible(true).bounds(x + PAD, curY, searchW, V2.CTRL);
            this.searchField.render(c, f.mouseX(), f.mouseY(), f.dtMs());
        }
        MobDropConfigData cfg = MobDropClientState.config;
        float px = x + PAD + searchW + 8.0F;
        float pcy = curY + V2.CTRL / 2.0F;
        float maxPx = x + w - PAD;
        if (cfg.deathLoss != null && cfg.deathLoss.enabled && px + 56.0F < maxPx) {
            String deathText = tr("gui.module_shop_mobdrop.death_pill_active", shortDeathRule(cfg.deathLoss, starCurrency));
            float pillStart = px;
            float pillW = V2.tag(c, deathText, ShopTheme.red(), px, pcy);
            px += pillW;
            if (f.mouseX() >= pillStart && f.mouseX() < pillStart + pillW
                    && f.mouseY() >= curY && f.mouseY() < curY + V2.CTRL) {
                f.host().textTooltip(Component.translatable("gui.module_shop_mobdrop.death_tip_overview",
                        shortDeathRule(cfg.deathLoss, starCurrency),
                        V2.money(cfg.deathLoss.protectedBalance),
                        starCurrency,
                        V2.money(s.totalDeathLost),
                        starCurrency));
            }
        }
        if (cfg.antiFarm.enabled) {
            if (cfg.antiFarm.blockSpawnerMobs && px + 52.0F < maxPx) {
                px += V2.tag(c, tr("gui.module_shop_mobdrop.pill_spawner"), ShopTheme.accent(), px, pcy);
            }
            if (cfg.antiFarm.requireDirectPlayerKill && px + 60.0F < maxPx) {
                px += V2.tag(c, tr("gui.module_shop_mobdrop.pill_direct"), ShopTheme.green(), px, pcy);
            }
            if (cfg.antiFarm.chunkDiminishingEnabled && px + 66.0F < maxPx) {
                V2.tag(c, tr("gui.module_shop_mobdrop.pill_chunk", cfg.antiFarm.chunkFullKills, cfg.antiFarm.chunkMaxKills),
                        ShopTheme.gold(), px, pcy);
            }
        }
        curY += V2.CTRL + 5.0F;

        // 3. 掉落规则表
        List<MobDropRule> rows = buildFilteredOverviewRules();
        this.filteredOverview = rows;

        float tableH = Math.max(30.0F, (top + h) - curY);
        boolean tight = w < 460.0F;
        float kindW = tight ? 42.0F : 52.0F;
        float rangeW = tight ? 64.0F : 84.0F;
        float chanceW = tight ? 32.0F : 40.0F;
        float lootW = tight ? 38.0F : 48.0F;
        float statusW = tight ? 36.0F : 44.0F;
        float[][] cols = V2.columns(x, w, PAD, 5.0F, 0, kindW, rangeW, chanceW, lootW, statusW);
        String[] heads = {
                tr("gui.module_shop_mobdrop.col_target"),
                tr("gui.module_shop_mobdrop.col_kind"),
                tr("gui.module_shop_mobdrop.col_range"),
                tr("gui.module_shop_mobdrop.col_chance"),
                tr("gui.module_shop_mobdrop.col_looting"),
                tr("gui.module_shop_mobdrop.col_status")
        };
        Text.Align[] aligns = {
                Text.Align.LEFT, Text.Align.LEFT, Text.Align.RIGHT,
                Text.Align.RIGHT, Text.Align.RIGHT, Text.Align.RIGHT
        };
        boolean[] sortable = {true, false, true, true, false, false};

        OVERVIEW_TABLE.layout(x, curY, w, tableH, cols, heads, aligns, sortable);
        if (rows.isEmpty()) {
            V2.tableHead(c, x, curY, w, cols, heads, aligns, OVERVIEW_TABLE.sortCol, OVERVIEW_TABLE.sortDesc);
            V2.empty(c, tr("gui.module_shop_mobdrop.empty_rules"), x, curY + V2.HEAD, w, Math.max(20.0F, tableH - V2.HEAD));
            return;
        }
        OVERVIEW_TABLE.render(c, null, f.mouseX(), f.mouseY(), f.dtMs(), rows.size(), (cv, rowIdx, ry, hover) -> {
            MobDropRule r = rows.get(rowIdx);
            float cy = ry + V2.ROW / 2.0F;
            MatcherKind kind = DropRuleMatcher.classifyTarget(r.target);
            int kindColor = kindColor(kind);

            String name = friendlyTargetName(r);
            int nameColor = r.enabled ? ShopTheme.text() : ShopTheme.text3();
            V2.text(cv, name, V2.FS, nameColor, cols[0][0], cy, cols[0][1], Text.Align.LEFT);
            V2.tag(cv, kindLabel(kind), kindColor, cols[1][0], cy);

            String range = r.minAmount == r.maxAmount
                    ? V2.money(r.minAmount) + " " + currency
                    : V2.money(r.minAmount) + "~" + V2.money(r.maxAmount) + " " + currency;
            V2.bold(cv, range, V2.FS_S, r.enabled ? ShopTheme.gold() : ShopTheme.text3(),
                    cols[2][0], cy, cols[2][1], Text.Align.RIGHT);

            String chanceStr = Math.round(r.chance * 100.0D) + "%";
            V2.text(cv, chanceStr, V2.FS_S, ShopTheme.text2(), cols[3][0], cy, cols[3][1], Text.Align.RIGHT);

            double effLoot = r.lootingBonus >= 0.0D ? r.lootingBonus : cfg.defaultLootingBonusPerLevel;
            String lootStr = effLoot <= 0.0001D ? "—" : "+" + Math.round(effLoot * 100.0D) + "%";
            V2.text(cv, lootStr, V2.FS_S, ShopTheme.text2(), cols[4][0], cy, cols[4][1], Text.Align.RIGHT);

            String stText = r.bypassAntiFarm
                    ? tr("gui.module_shop_mobdrop.rule_exempt_tag")
                    : tr(r.enabled ? "gui.module_shop_mobdrop.rule_enabled" : "gui.module_shop_mobdrop.rule_disabled");
            int stColor = r.bypassAntiFarm ? ShopTheme.accent() : (r.enabled ? ShopTheme.green() : ShopTheme.text3());
            V2.bold(cv, stText, V2.FS_XS, stColor, cols[5][0], cy, cols[5][1], Text.Align.RIGHT);

            if (rowIdx == OVERVIEW_TABLE.hoverRow()) {
                f.host().textTooltip(Component.translatable("gui.module_shop_mobdrop.tip_rule",
                        r.target,
                        r.priority,
                        Component.translatable(r.bypassAntiFarm
                                ? "gui.module_shop_mobdrop.tip_exempt_yes"
                                : "gui.module_shop_mobdrop.tip_exempt_no")));
            }
        });
    }

    private void drawStatCard(Canvas c, float x, float y, float w, float h, String label, String value, int valueColor) {
        Draw.fill(c, x, y, w, h, V2.R, ShopTheme.card());
        Draw.stroke(c, x, y, w, h, V2.R, 0.5F, ShopTheme.borderDim());
        V2.text(c, label, V2.FS_XS, ShopTheme.text3(), x + 6.0F, y + 8.5F, w - 12.0F, Text.Align.LEFT);
        V2.bold(c, value, V2.FS + 0.5F, valueColor, x + 6.0F, y + 20.5F, w - 12.0F, Text.Align.LEFT);
    }

    // ------------------------------------------------------------------ Tab 1：打怪掉钱管理（OP）

    private void drawAdmin(Canvas c, AddonFrame f, float x, float top, float w, float h, String currency) {
        float lw = Math.max(176.0F, Math.min(232.0F, w * 0.42F));
        drawAdminLeft(c, f, x, top, lw, h);
        Draw.fill(c, x + lw - 0.5F, top, 0.5F, h, 0, ShopTheme.borderDim());
        drawAdminRight(c, f, x + lw, top, w - lw, h, currency);
    }

    private void drawAdminLeft(Canvas c, AddonFrame f, float x, float top, float w, float h) {
        float ix = x + PAD;
        float iw = w - PAD * 2.0F;
        float y = top + 6.0F;

        V2.bold(c, tr("gui.module_shop_mobdrop.admin_sec_global"), V2.FS_S, ShopTheme.text(), ix, y + 4.5F, iw, Text.Align.LEFT);
        y += 12.0F;

        float rowH = 12.5F;
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.opt_enabled"),
                MobDropClientState.draftEnabled, () -> {
                    MobDropClientState.draftEnabled = !MobDropClientState.draftEnabled;
                    MobDropClientState.draftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.opt_antifarm"),
                MobDropClientState.draftAntiFarmEnabled, () -> {
                    MobDropClientState.draftAntiFarmEnabled = !MobDropClientState.draftAntiFarmEnabled;
                    MobDropClientState.draftDirty = true;
                });
        y = drawCheckRow(c, f, ix + 6.0F, y, iw - 6.0F, rowH, tr("gui.module_shop_mobdrop.opt_block_spawner"),
                MobDropClientState.draftBlockSpawner, () -> {
                    MobDropClientState.draftBlockSpawner = !MobDropClientState.draftBlockSpawner;
                    MobDropClientState.draftDirty = true;
                });
        y = drawCheckRow(c, f, ix + 6.0F, y, iw - 6.0F, rowH, tr("gui.module_shop_mobdrop.opt_block_fake"),
                MobDropClientState.draftBlockFake, () -> {
                    MobDropClientState.draftBlockFake = !MobDropClientState.draftBlockFake;
                    MobDropClientState.draftDirty = true;
                });
        y = drawCheckRow(c, f, ix + 6.0F, y, iw - 6.0F, rowH, tr("gui.module_shop_mobdrop.opt_direct_kill"),
                MobDropClientState.draftDirectKill, () -> {
                    MobDropClientState.draftDirectKill = !MobDropClientState.draftDirectKill;
                    MobDropClientState.draftDirty = true;
                });
        y = drawCheckRow(c, f, ix + 6.0F, y, iw - 6.0F, rowH, tr("gui.module_shop_mobdrop.opt_chunk_limit"),
                MobDropClientState.draftChunkLimit, () -> {
                    MobDropClientState.draftChunkLimit = !MobDropClientState.draftChunkLimit;
                    MobDropClientState.draftDirty = true;
                });
        y = drawCheckRow(c, f, ix + 6.0F, y, iw - 6.0F, rowH, tr("gui.module_shop_mobdrop.opt_boss_exempt"),
                MobDropClientState.draftBossExempt, () -> {
                    MobDropClientState.draftBossExempt = !MobDropClientState.draftBossExempt;
                    MobDropClientState.draftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.opt_actionbar"),
                MobDropClientState.draftActionBar, () -> {
                    MobDropClientState.draftActionBar = !MobDropClientState.draftActionBar;
                    MobDropClientState.draftDirty = true;
                });

        y += 4.0F;
        Draw.hairline(c, ix, y, iw, ShopTheme.borderDim());
        y += 4.0F;

        float halfW = (iw - GAP) / 2.0F;
        drawLabeledField(c, f, this.aggSecField, MobDropClientState.draftAggSec,
                tr("gui.module_shop_mobdrop.lbl_agg_sec"), ix, y, halfW);
        drawLabeledField(c, f, this.lootingPctField, MobDropClientState.draftLootingPct,
                tr("gui.module_shop_mobdrop.lbl_looting_pct"), ix + halfW + GAP, y, halfW);
        y += 23.0F;

        float thirdW = (iw - GAP * 2.0F) / 3.0F;
        drawLabeledField(c, f, this.chunkWinField, MobDropClientState.draftChunkWindow,
                tr("gui.module_shop_mobdrop.lbl_chunk_win"), ix, y, thirdW);
        drawLabeledField(c, f, this.chunkFullField, MobDropClientState.draftChunkFull,
                tr("gui.module_shop_mobdrop.lbl_chunk_full"), ix + thirdW + GAP, y, thirdW);
        drawLabeledField(c, f, this.chunkMaxField, MobDropClientState.draftChunkMax,
                tr("gui.module_shop_mobdrop.lbl_chunk_max"), ix + (thirdW + GAP) * 2.0F, y, thirdW);
        y += 25.0F;

        float btnY = Math.min(y, top + h - V2.CTRL - 6.0F);
        float bw = (iw - GAP * 2.0F) / 3.0F;
        drawActionButton(c, f, ix, btnY, bw, V2.CTRL,
                tr("gui.module_shop_mobdrop.btn_save_settings"), V2.Btn.PRIMARY, this::submitSettings);
        drawActionButton(c, f, ix + bw + GAP, btnY, bw, V2.CTRL,
                tr("gui.module_shop_mobdrop.btn_reload"), V2.Btn.NORMAL, MobDropClientState::sendReload);
        drawActionButton(c, f, ix + (bw + GAP) * 2.0F, btnY, bw, V2.CTRL,
                tr("gui.module_shop_mobdrop.btn_reset"), V2.Btn.DANGER, MobDropClientState::sendReset);
    }

    private void drawAdminRight(Canvas c, AddonFrame f, float x, float top, float w, float h, String currency) {
        float ix = x + PAD;
        float iw = w - PAD * 2.0F;
        float y = top + 6.0F;

        V2.bold(c, tr("gui.module_shop_mobdrop.admin_sec_rules"), V2.FS_S, ShopTheme.text(), ix, y + 4.5F, iw, Text.Align.LEFT);
        y += 12.0F;

        String exemptLabel = tr("gui.module_shop_mobdrop.rule_exempt_tag");
        float exemptW = Math.max(44.0F, V2.width(exemptLabel, V2.FS_XS, true) + 16.0F);
        float targetW = Math.max(80.0F, iw - exemptW - GAP);
        if (this.ruleTargetField != null) {
            syncField(this.ruleTargetField, MobDropClientState.ruleTarget);
            this.ruleTargetField.visible(true).bounds(ix, y, targetW, V2.CTRL);
            this.ruleTargetField.render(c, f.mouseX(), f.mouseY(), f.dtMs());
        }
        drawToggleChip(c, f, ix + targetW + GAP, y, exemptW, V2.CTRL, exemptLabel,
                MobDropClientState.ruleBypassAntiFarm,
                () -> MobDropClientState.ruleBypassAntiFarm = !MobDropClientState.ruleBypassAntiFarm);
        y += V2.CTRL + 4.0F;

        // 规则编辑表单 Row 2：带微型标签的 最少 / 最多 / 掉率% + [新增或更新] / [清空]
        String saveLabel = tr(MobDropClientState.editingRuleId.isEmpty()
                ? "gui.module_shop_mobdrop.btn_add_rule"
                : "gui.module_shop_mobdrop.btn_save_rule");
        String clearLabel = tr("gui.module_shop_mobdrop.btn_clear_form");
        float saveW = V2.buttonWidth(saveLabel);
        float clearW = V2.buttonWidth(clearLabel);
        float inputsW = Math.max(96.0F, iw - saveW - clearW - GAP * 4.0F);
        float numW = inputsW / 3.0F;

        drawLabeledField(c, f, this.ruleMinField, MobDropClientState.ruleMin,
                tr("gui.module_shop_mobdrop.hint_min"), ix, y, numW);
        drawLabeledField(c, f, this.ruleMaxField, MobDropClientState.ruleMax,
                tr("gui.module_shop_mobdrop.hint_max"), ix + numW + GAP, y, numW);
        drawLabeledField(c, f, this.ruleChanceField, MobDropClientState.ruleChancePct,
                tr("gui.module_shop_mobdrop.hint_chance"), ix + (numW + GAP) * 2.0F, y, numW);
        float bx = ix + (numW + GAP) * 3.0F;
        float btnRowY = y + 7.5F;
        drawActionButton(c, f, bx, btnRowY, saveW, 13.5F, saveLabel, V2.Btn.PRIMARY, this::submitRuleForm);
        drawActionButton(c, f, bx + saveW + GAP, btnRowY, clearW, 13.5F, clearLabel, V2.Btn.NORMAL, () -> {
            MobDropClientState.clearRuleForm();
            syncField(this.ruleTargetField, MobDropClientState.ruleTarget);
            syncField(this.ruleMinField, MobDropClientState.ruleMin);
            syncField(this.ruleMaxField, MobDropClientState.ruleMax);
            syncField(this.ruleChanceField, MobDropClientState.ruleChancePct);
        });
        y += 24.5F;

        List<MobDropRule> rules = new ArrayList<>(MobDropClientState.rules());
        this.adminRulesSnapshot = rules;
        float tableH = Math.max(30.0F, (top + h) - y);
        String toggleLbl = tr("gui.module_shop_mobdrop.btn_toggle");
        String editLbl = tr("gui.module_shop_mobdrop.btn_edit");
        String delLbl = tr("gui.module_shop_mobdrop.btn_delete");
        float opsW = V2.buttonWidth(toggleLbl) + V2.buttonWidth(editLbl) + V2.buttonWidth(delLbl) + 12.0F;
        float[][] cols = V2.columns(x, w, PAD, 4.0F, 0, 56.0F, 30.0F, opsW);
        String[] heads = {
                tr("gui.module_shop_mobdrop.col_target"),
                tr("gui.module_shop_mobdrop.col_range"),
                tr("gui.module_shop_mobdrop.col_chance"),
                tr("gui.module_shop_mobdrop.col_ops")
        };
        Text.Align[] aligns = {Text.Align.LEFT, Text.Align.RIGHT, Text.Align.RIGHT, Text.Align.RIGHT};
        ADMIN_TABLE.layout(x, y, w, tableH, cols, heads, aligns, null);
        if (rules.isEmpty()) {
            V2.tableHead(c, x, y, w, cols, heads, aligns, -1, false);
            V2.empty(c, tr("gui.module_shop_mobdrop.empty_rules"), x, y + V2.HEAD, w, Math.max(20.0F, tableH - V2.HEAD));
            return;
        }
        ADMIN_TABLE.render(c, null, f.mouseX(), f.mouseY(), f.dtMs(), rules.size(), (cv, rowIdx, ry, hover) -> {
            MobDropRule r = rules.get(rowIdx);
            if (r.id.equals(MobDropClientState.editingRuleId)) {
                ADMIN_TABLE.selected(cv, ry);
            }
            float cy = ry + V2.ROW / 2.0F;
            V2.text(cv, friendlyTargetName(r), V2.FS_S, r.enabled ? ShopTheme.text() : ShopTheme.text3(),
                    cols[0][0], cy, cols[0][1], Text.Align.LEFT);
            String rng = r.minAmount == r.maxAmount ? String.valueOf(r.minAmount) : r.minAmount + "~" + r.maxAmount;
            V2.bold(cv, rng, V2.FS_S, r.enabled ? ShopTheme.gold() : ShopTheme.text3(),
                    cols[1][0], cy, cols[1][1], Text.Align.RIGHT);
            V2.text(cv, Math.round(r.chance * 100.0D) + "%", V2.FS_XS, ShopTheme.text2(),
                    cols[2][0], cy, cols[2][1], Text.Align.RIGHT);

            float right = cols[3][0] + cols[3][1];
            float nextR = ADMIN_TABLE.button(cv, rowIdx, "delete", delLbl, V2.Btn.DANGER, right, ry, hover);
            nextR = ADMIN_TABLE.button(cv, rowIdx, "edit", editLbl, V2.Btn.NORMAL, nextR, ry, hover);
            ADMIN_TABLE.button(cv, rowIdx, "toggle", toggleLbl,
                    r.enabled ? V2.Btn.NORMAL : V2.Btn.PRIMARY, nextR, ry, hover);

            if (rowIdx == ADMIN_TABLE.hoverRow()) {
                f.host().textTooltip(Component.literal(r.target + " · " + rng + " " + currency));
            }
        });
    }

    // ------------------------------------------------------------------ Tab 2：死亡掉落星币管理（OP）

    private void drawDeathAdmin(Canvas c, AddonFrame f, float x, float top, float w, float h, String starCurrency) {
        float lw = Math.max(180.0F, Math.min(246.0F, w * 0.45F));
        drawDeathLeft(c, f, x, top, lw, h);
        Draw.fill(c, x + lw - 0.5F, top, 0.5F, h, 0, ShopTheme.borderDim());
        drawDeathRight(c, f, x + lw, top, w - lw, h, starCurrency);
    }

    private void drawDeathLeft(Canvas c, AddonFrame f, float x, float top, float w, float h) {
        float ix = x + PAD;
        float iw = w - PAD * 2.0F;
        float y = top + 6.0F;

        V2.bold(c, tr("gui.module_shop_mobdrop.death_sec_switch"), V2.FS_S, ShopTheme.text(), ix, y + 4.5F, iw, Text.Align.LEFT);
        y += 13.0F;

        float rowH = 13.5F;
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.death_opt_enabled"),
                MobDropClientState.deathDraftEnabled, () -> {
                    MobDropClientState.deathDraftEnabled = !MobDropClientState.deathDraftEnabled;
                    MobDropClientState.deathDraftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.death_opt_keepinv"),
                MobDropClientState.deathDraftKeepInv, () -> {
                    MobDropClientState.deathDraftKeepInv = !MobDropClientState.deathDraftKeepInv;
                    MobDropClientState.deathDraftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.death_opt_only_pvp"),
                MobDropClientState.deathDraftOnlyPvp, () -> {
                    MobDropClientState.deathDraftOnlyPvp = !MobDropClientState.deathDraftOnlyPvp;
                    MobDropClientState.deathDraftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.death_opt_pvp_transfer"),
                MobDropClientState.deathDraftPvpTransfer, () -> {
                    MobDropClientState.deathDraftPvpTransfer = !MobDropClientState.deathDraftPvpTransfer;
                    MobDropClientState.deathDraftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.death_opt_creative"),
                MobDropClientState.deathDraftExemptCreative, () -> {
                    MobDropClientState.deathDraftExemptCreative = !MobDropClientState.deathDraftExemptCreative;
                    MobDropClientState.deathDraftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.death_opt_op"),
                MobDropClientState.deathDraftExemptOp, () -> {
                    MobDropClientState.deathDraftExemptOp = !MobDropClientState.deathDraftExemptOp;
                    MobDropClientState.deathDraftDirty = true;
                });
        y = drawCheckRow(c, f, ix, y, iw, rowH, tr("gui.module_shop_mobdrop.death_opt_chat"),
                MobDropClientState.deathDraftChatNotice, () -> {
                    MobDropClientState.deathDraftChatNotice = !MobDropClientState.deathDraftChatNotice;
                    MobDropClientState.deathDraftDirty = true;
                });

        y += 5.0F;
        Draw.hairline(c, ix, y, iw, ShopTheme.borderDim());
        y += 6.0F;

        // 掉落模式自由切换：百分比 / 固定数值 / 随机区间
        V2.text(c, tr("gui.module_shop_mobdrop.death_lbl_mode"), V2.FS_XS, ShopTheme.text3(), ix, y + 3.5F, iw, Text.Align.LEFT);
        y += 9.5F;
        LossMode curMode = LossMode.parse(MobDropClientState.deathDraftMode);
        float mw = (iw - GAP * 2.0F) / 3.0F;
        drawToggleChip(c, f, ix, y, mw, V2.CTRL, tr("gui.module_shop_mobdrop.death_mode_percent"),
                curMode == LossMode.PERCENT, () -> {
                    MobDropClientState.deathDraftMode = "PERCENT";
                    MobDropClientState.deathDraftDirty = true;
                });
        drawToggleChip(c, f, ix + mw + GAP, y, mw, V2.CTRL, tr("gui.module_shop_mobdrop.death_mode_fixed"),
                curMode == LossMode.FIXED, () -> {
                    MobDropClientState.deathDraftMode = "FIXED";
                    MobDropClientState.deathDraftDirty = true;
                });
        drawToggleChip(c, f, ix + (mw + GAP) * 2.0F, y, mw, V2.CTRL, tr("gui.module_shop_mobdrop.death_mode_range"),
                curMode == LossMode.RANGE, () -> {
                    MobDropClientState.deathDraftMode = "RANGE";
                    MobDropClientState.deathDraftDirty = true;
                });

        // 底部保存 / 重载 / 恢复默认按钮
        float btnY = top + h - V2.CTRL - 6.0F;
        float saveW = Math.max(66.0F, iw * 0.44F);
        float otherW = (iw - saveW - GAP * 2.0F) / 2.0F;
        drawActionButton(c, f, ix, btnY, saveW, V2.CTRL,
                tr("gui.module_shop_mobdrop.btn_save_death"), V2.Btn.PRIMARY, this::submitDeathSettings);
        drawActionButton(c, f, ix + saveW + GAP, btnY, otherW, V2.CTRL,
                tr("gui.module_shop_mobdrop.btn_reload"), V2.Btn.NORMAL, MobDropClientState::sendReload);
        drawActionButton(c, f, ix + saveW + otherW + GAP * 2.0F, btnY, otherW, V2.CTRL,
                tr("gui.module_shop_mobdrop.btn_reset"), V2.Btn.DANGER, MobDropClientState::sendReset);
    }

    private void drawDeathRight(Canvas c, AddonFrame f, float x, float top, float w, float h, String starCurrency) {
        float ix = x + PAD;
        float iw = w - PAD * 2.0F;
        float y = top + 6.0F;

        V2.bold(c, tr("gui.module_shop_mobdrop.death_sec_values"), V2.FS_S, ShopTheme.text(), ix, y + 4.5F, iw, Text.Align.LEFT);
        y += 14.0F;

        // 第 1 排：按模式展示可手填的百分比 / 固定数值 / 随机区间输入框
        LossMode curMode = LossMode.parse(MobDropClientState.deathDraftMode);
        if (curMode == LossMode.PERCENT) {
            if (this.deathFixedField != null) this.deathFixedField.visible(false);
            float thirdW = (iw - GAP * 2.0F) / 3.0F;
            drawLabeledField(c, f, this.deathPercentField, MobDropClientState.deathDraftPercent,
                    tr("gui.module_shop_mobdrop.death_lbl_percent"), ix, y, thirdW);
            drawLabeledField(c, f, this.deathMinField, MobDropClientState.deathDraftMin,
                    tr("gui.module_shop_mobdrop.death_lbl_min"), ix + thirdW + GAP, y, thirdW);
            drawLabeledField(c, f, this.deathMaxField, MobDropClientState.deathDraftMax,
                    tr("gui.module_shop_mobdrop.death_lbl_max"), ix + (thirdW + GAP) * 2.0F, y, thirdW);
        } else if (curMode == LossMode.FIXED) {
            if (this.deathPercentField != null) this.deathPercentField.visible(false);
            if (this.deathMinField != null) this.deathMinField.visible(false);
            if (this.deathMaxField != null) this.deathMaxField.visible(false);
            drawLabeledField(c, f, this.deathFixedField, MobDropClientState.deathDraftFixed,
                    tr("gui.module_shop_mobdrop.death_lbl_fixed"), ix, y, iw);
        } else {
            if (this.deathPercentField != null) this.deathPercentField.visible(false);
            if (this.deathFixedField != null) this.deathFixedField.visible(false);
            float halfW = (iw - GAP) / 2.0F;
            drawLabeledField(c, f, this.deathMinField, MobDropClientState.deathDraftMin,
                    tr("gui.module_shop_mobdrop.death_lbl_range_min"), ix, y, halfW);
            drawLabeledField(c, f, this.deathMaxField, MobDropClientState.deathDraftMax,
                    tr("gui.module_shop_mobdrop.death_lbl_range_max"), ix + halfW + GAP, y, halfW);
        }
        y += 26.0F;

        // 第 2 排：通用自由化数值（保底余额 / PvP 转移比例 / 连死冷却）
        float thirdW = (iw - GAP * 2.0F) / 3.0F;
        drawLabeledField(c, f, this.deathProtectedField, MobDropClientState.deathDraftProtected,
                tr("gui.module_shop_mobdrop.death_lbl_protected"), ix, y, thirdW);
        drawLabeledField(c, f, this.deathPvpRatioField, MobDropClientState.deathDraftPvpRatioPct,
                tr("gui.module_shop_mobdrop.death_lbl_pvp_ratio"), ix + thirdW + GAP, y, thirdW);
        drawLabeledField(c, f, this.deathCooldownField, MobDropClientState.deathDraftCooldownSec,
                tr("gui.module_shop_mobdrop.death_lbl_cooldown"), ix + (thirdW + GAP) * 2.0F, y, thirdW);
        y += 28.0F;

        // 第 3 块：实时试算预览卡片
        DeathLossConfig preview = MobDropClientState.buildDeathDraftPreview();
        float cardH = Math.min(82.0F, Math.max(54.0F, (top + h) - y - 6.0F));
        Draw.fill(c, ix, y, iw, cardH, V2.R, ShopTheme.card());
        Draw.stroke(c, ix, y, iw, cardH, V2.R, 0.5F,
                preview.enabled ? Draw.alpha(ShopTheme.red(), 0.45F) : ShopTheme.borderDim());

        float py = y + 7.5F;
        V2.bold(c, tr("gui.module_shop_mobdrop.death_preview_title"), V2.FS_XS,
                preview.enabled ? ShopTheme.text() : ShopTheme.text3(),
                ix + 7.0F, py, iw - 14.0F, Text.Align.LEFT);
        py += 12.5F;

        long[] samples = {100L, 1_000L, 10_000L};
        for (long sample : samples) {
            if (py + 10.0F > y + cardH - 12.0F) {
                break;
            }
            long[] rng = DeathLossEngine.previewRange(sample, preview);
            String dropText = rng[0] == rng[1]
                    ? V2.money(rng[0])
                    : V2.money(rng[0]) + "~" + V2.money(rng[1]);
            String line = tr("gui.module_shop_mobdrop.death_preview_row",
                    V2.money(sample), dropText, starCurrency);
            V2.text(c, line, V2.FS_S, preview.enabled ? ShopTheme.gold() : ShopTheme.text3(),
                    ix + 7.0F, py, iw - 14.0F, Text.Align.LEFT);
            py += 11.5F;
        }

        String pvpNote = preview.pvpTransferToKiller
                ? tr("gui.module_shop_mobdrop.death_preview_pvp_on", Math.round(preview.pvpTransferRatio * 100.0D))
                : tr("gui.module_shop_mobdrop.death_preview_pvp_off");
        String noteLine = tr("gui.module_shop_mobdrop.death_preview_note",
                V2.money(preview.protectedBalance), starCurrency, pvpNote);
        V2.text(c, noteLine, V2.FS_XS, ShopTheme.text3(),
                ix + 7.0F, y + cardH - 8.0F, iw - 14.0F, Text.Align.LEFT);
    }

    // ------------------------------------------------------------------ 小组件辅助

    private float drawCheckRow(Canvas c, AddonFrame f, float x, float y, float w, float rowH,
                               String label, boolean checked, Runnable onToggle) {
        boolean hover = f.mouseX() >= x && f.mouseX() < x + w && f.mouseY() >= y && f.mouseY() < y + rowH;
        if (hover) {
            Draw.fill(c, x - 2.0F, y, w + 4.0F, rowH, 2.5F, Draw.alpha(ShopTheme.rowHover(), 0.7F));
        }
        V2.check(c, label, checked, x, y + rowH / 2.0F, w, null);
        this.hitZones.add(new HitZone(x - 2.0F, y, w + 4.0F, rowH, onToggle));
        return y + rowH;
    }

    private void drawLabeledField(Canvas c, AddonFrame f, SkiaTextField field, String stateVal,
                                  String label, float x, float y, float w) {
        V2.text(c, label, V2.FS_XS, ShopTheme.text3(), x, y + 3.5F, w, Text.Align.LEFT);
        if (field != null) {
            syncField(field, stateVal);
            field.visible(true).bounds(x, y + 7.5F, w, 13.5F);
            field.render(c, f.mouseX(), f.mouseY(), f.dtMs());
        }
    }

    private void drawActionButton(Canvas c, AddonFrame f, float x, float y, float w, float h,
                                  String label, V2.Btn kind, Runnable onClick) {
        boolean hover = f.mouseX() >= x && f.mouseX() < x + w && f.mouseY() >= y && f.mouseY() < y + h;
        V2.button(c, label, kind, x, y, w, h, hover ? 1.0F : 0.0F);
        this.hitZones.add(new HitZone(x, y, w, h, onClick));
    }

    private void drawToggleChip(Canvas c, AddonFrame f, float x, float y, float w, float h,
                                String label, boolean on, Runnable onClick) {
        boolean hover = f.mouseX() >= x && f.mouseX() < x + w && f.mouseY() >= y && f.mouseY() < y + h;
        int bg = on ? Draw.alpha(ShopTheme.accent(), hover ? 0.30F : 0.22F)
                : (hover ? ShopTheme.rowHover() : ShopTheme.card());
        int bd = on ? ShopTheme.accent() : ShopTheme.borderDim();
        Draw.fill(c, x, y, w, h, V2.R, bg);
        Draw.stroke(c, x, y, w, h, V2.R, 0.6F, bd);
        V2.bold(c, label, V2.FS_XS, on ? ShopTheme.accent() : ShopTheme.text2(), x, y + h / 2.0F, w, Text.Align.CENTER);
        this.hitZones.add(new HitZone(x, y, w, h, onClick));
    }

    private static void drawFooter(Canvas c, float x, float y, float w, String left, String right, int rightColor) {
        Draw.fill(c, x, y, w, V2.FOOT, 0, ShopTheme.sidebar());
        Draw.hairline(c, x, y, w, ShopTheme.borderDim());
        V2.text(c, left, V2.FS_S, ShopTheme.text2(), x + PAD, y + V2.FOOT / 2.0F, w * 0.52F, Text.Align.LEFT);
        V2.text(c, right, V2.FS_XS, rightColor, x + w * 0.52F, y + V2.FOOT / 2.0F, w * 0.48F - PAD, Text.Align.RIGHT);
    }

    // ------------------------------------------------------------------ 表单提交

    private void submitSettings() {
        blurAllFields();
        try {
            int aggSec = parseIntOr(MobDropClientState.draftAggSec, 3);
            int lootingPct = parseIntOr(MobDropClientState.draftLootingPct, 15);
            int chunkWin = parseIntOr(MobDropClientState.draftChunkWindow, 300);
            int chunkFull = parseIntOr(MobDropClientState.draftChunkFull, 20);
            int chunkMax = parseIntOr(MobDropClientState.draftChunkMax, 40);
            MobDropClientState.sendSaveSettings(aggSec, lootingPct / 100.0D, chunkWin, chunkFull, chunkMax);
        } catch (NumberFormatException e) {
            MobDropClientState.setLocalNotice(false, tr("gui.module_shop_mobdrop.err_number"));
        }
    }

    private void submitDeathSettings() {
        blurAllFields();
        try {
            double pct = parseDoubleOr(MobDropClientState.deathDraftPercent, 10.0D);
            long fixed = parseLongOr(MobDropClientState.deathDraftFixed, 50L);
            long min = parseLongOr(MobDropClientState.deathDraftMin, 0L);
            long max = parseLongOr(MobDropClientState.deathDraftMax, 0L);
            long protect = parseLongOr(MobDropClientState.deathDraftProtected, 0L);
            int pvpPct = parseIntOr(MobDropClientState.deathDraftPvpRatioPct, 100);
            int cooldown = parseIntOr(MobDropClientState.deathDraftCooldownSec, 0);
            MobDropClientState.sendSaveDeathSettings(pct, fixed, min, max, protect, pvpPct / 100.0D, cooldown);
        } catch (NumberFormatException e) {
            MobDropClientState.setLocalNotice(false, tr("gui.module_shop_mobdrop.err_number"));
        }
    }

    private void submitRuleForm() {
        blurAllFields();
        String target = MobDropClientState.ruleTarget == null ? "" : MobDropClientState.ruleTarget.trim();
        if (target.isEmpty()) {
            MobDropClientState.setLocalNotice(false, tr("gui.module_shop_mobdrop.err_target_empty"));
            return;
        }
        try {
            long min = parseLongOr(MobDropClientState.ruleMin, 1L);
            long max = parseLongOr(MobDropClientState.ruleMax, min);
            int chancePct = parseIntOr(MobDropClientState.ruleChancePct, 100);
            double chance = Math.max(0.0D, Math.min(100.0D, chancePct)) / 100.0D;
            MobDropRule rule = new MobDropRule(
                    MobDropClientState.editingRuleId,
                    target,
                    "",
                    min,
                    max,
                    chance,
                    -1.0D,
                    true,
                    MobDropClientState.ruleBypassAntiFarm,
                    20
            );
            rule.sanitize();
            MobDropClientState.sendUpsertRule(MobDropClientState.editingRuleId, rule);
            MobDropClientState.clearRuleForm();
        } catch (NumberFormatException e) {
            MobDropClientState.setLocalNotice(false, tr("gui.module_shop_mobdrop.err_number"));
        }
    }

    private static int parseIntOr(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return Integer.parseInt(raw.trim());
    }

    private static long parseLongOr(String raw, long fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return Long.parseLong(raw.trim());
    }

    private static double parseDoubleOr(String raw, double fallback) {
        if (raw == null || raw.isBlank() || ".".equals(raw.trim())) {
            return fallback;
        }
        return Double.parseDouble(raw.trim());
    }

    // ------------------------------------------------------------------ 交互事件

    @Override
    public boolean mouseClicked(AddonFrame f, double mx, double my, int button) {
        if (button == 0) {
            // 1. 顶部 3 页签分段切换
            for (int i = 0; i < this.segRects.length; i++) {
                float[] r = this.segRects[i];
                if (mx >= r[0] && mx < r[0] + r[1] && my >= this.segY && my < this.segY + V2.CTRL) {
                    if (MobDropClientState.activeTab != i) {
                        blurAllFields();
                        MobDropClientState.activeTab = i;
                        if (i == 1 && !MobDropClientState.draftDirty) {
                            MobDropClientState.loadDraftFromConfig();
                        } else if (i == 2 && !MobDropClientState.deathDraftDirty) {
                            MobDropClientState.loadDeathDraftFromConfig();
                        }
                    }
                    return true;
                }
            }
            // 2. 表格滚动条 / 行内按钮 / 排序表头
            int tab = MobDropClientState.isAdmin ? Math.max(0, Math.min(2, MobDropClientState.activeTab)) : 0;
            if (tab == 0) {
                if (OVERVIEW_TABLE.pressBar(mx, my)) {
                    return true;
                }
                ListTable.Hit hit = OVERVIEW_TABLE.click(mx, my);
                if (hit != null) {
                    blurAllFields();
                    return true;
                }
            } else if (tab == 1) {
                if (ADMIN_TABLE.pressBar(mx, my)) {
                    return true;
                }
                ListTable.Hit hit = ADMIN_TABLE.click(mx, my);
                if (hit != null && hit.row() >= 0 && hit.row() < this.adminRulesSnapshot.size()) {
                    blurAllFields();
                    MobDropRule r = this.adminRulesSnapshot.get(hit.row());
                    if ("toggle".equals(hit.button())) {
                        MobDropClientState.sendToggleRule(r.id);
                    } else if ("edit".equals(hit.button()) || hit.button() == null) {
                        MobDropClientState.startEditRule(r);
                        syncField(this.ruleTargetField, MobDropClientState.ruleTarget);
                        syncField(this.ruleMinField, MobDropClientState.ruleMin);
                        syncField(this.ruleMaxField, MobDropClientState.ruleMax);
                        syncField(this.ruleChanceField, MobDropClientState.ruleChancePct);
                    } else if ("delete".equals(hit.button())) {
                        MobDropClientState.sendDeleteRule(r.id);
                    }
                    return true;
                }
            }
            // 3. 页面内按钮与开关命中区
            for (int i = this.hitZones.size() - 1; i >= 0; i--) {
                HitZone hz = this.hitZones.get(i);
                if (hz.contains(mx, my)) {
                    blurAllFields();
                    hz.action().run();
                    return true;
                }
            }
        }

        // 4. 输入框点击与失焦
        boolean hitField = false;
        for (SkiaTextField field : allFields()) {
            if (field.isVisible() && field.mouseClicked(mx, my, button)) {
                hitField = true;
            } else {
                field.blur();
            }
        }
        return hitField;
    }

    @Override
    public boolean mouseReleased(AddonFrame f, double mx, double my, int button) {
        boolean handled = OVERVIEW_TABLE.releaseBar() | ADMIN_TABLE.releaseBar();
        for (SkiaTextField field : allFields()) {
            if (field.isVisible()) {
                handled |= field.mouseReleased(mx, my, button);
            }
        }
        return handled;
    }

    @Override
    public boolean mouseDragged(AddonFrame f, double mx, double my, int button, double dx, double dy) {
        int tab = MobDropClientState.isAdmin ? Math.max(0, Math.min(2, MobDropClientState.activeTab)) : 0;
        if (tab == 0 && OVERVIEW_TABLE.dragBar(my)) {
            return true;
        }
        if (tab == 1 && ADMIN_TABLE.dragBar(my)) {
            return true;
        }
        for (SkiaTextField field : allFields()) {
            if (field.isVisible() && field.mouseDragged(mx, my, button, dx, dy)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(AddonFrame f, double mx, double my, double scrollY) {
        int tab = MobDropClientState.isAdmin ? Math.max(0, Math.min(2, MobDropClientState.activeTab)) : 0;
        if (tab == 0) {
            return OVERVIEW_TABLE.wheel(mx, my, scrollY, false);
        }
        if (tab == 1) {
            return ADMIN_TABLE.wheel(mx, my, scrollY, false);
        }
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == InputConstants.KEY_RETURN || keyCode == InputConstants.KEY_NUMPADENTER) {
            if (isFocused(this.ruleTargetField) || isFocused(this.ruleMinField)
                    || isFocused(this.ruleMaxField) || isFocused(this.ruleChanceField)) {
                submitRuleForm();
                return true;
            }
            if (isFocused(this.aggSecField) || isFocused(this.lootingPctField)
                    || isFocused(this.chunkWinField) || isFocused(this.chunkFullField)
                    || isFocused(this.chunkMaxField)) {
                submitSettings();
                return true;
            }
            for (SkiaTextField df : deathAdminFields()) {
                if (isFocused(df)) {
                    submitDeathSettings();
                    return true;
                }
            }
        }
        if (keyCode == InputConstants.KEY_ESCAPE) {
            for (SkiaTextField field : allFields()) {
                if (field.isVisible() && field.handleEscapeKey()) {
                    return true;
                }
            }
            if (isInputFocused()) {
                blurAllFields();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isInputFocused() {
        for (SkiaTextField field : allFields()) {
            if (field.isVisible() && field.isFocused()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void clickedOutside() {
        blurAllFields();
    }

    @Override
    public void cancelInput() {
        OVERVIEW_TABLE.releaseBar();
        ADMIN_TABLE.releaseBar();
        for (SkiaTextField field : allFields()) {
            field.blur();
            field.visible(false);
        }
    }

    private void blurAllFields() {
        for (SkiaTextField field : allFields()) {
            field.blur();
        }
    }

    private static boolean isFocused(SkiaTextField field) {
        return field != null && field.isVisible() && field.isFocused();
    }

    // ------------------------------------------------------------------ 文本与排序辅助

    private static String shortDeathRule(DeathLossConfig dl, String starCurrency) {
        return switch (LossMode.parse(dl.mode)) {
            case FIXED -> V2.money(dl.fixedAmount) + " " + starCurrency;
            case RANGE -> V2.money(dl.minLoss) + "~" + V2.money(dl.maxLoss) + " " + starCurrency;
            case PERCENT -> MobDropClientState.formatPercent(dl.percent) + "%";
        };
    }

    private List<MobDropRule> buildFilteredOverviewRules() {
        String q = MobDropClientState.searchQuery == null ? "" : MobDropClientState.searchQuery.trim().toLowerCase(Locale.ROOT);
        List<MobDropRule> out = new ArrayList<>();
        for (MobDropRule r : MobDropClientState.rules()) {
            if (q.isEmpty()) {
                out.add(r);
                continue;
            }
            String friendly = friendlyTargetName(r).toLowerCase(Locale.ROOT);
            if (friendly.contains(q)
                    || (r.target != null && r.target.toLowerCase(Locale.ROOT).contains(q))
                    || (r.id != null && r.id.toLowerCase(Locale.ROOT).contains(q))) {
                out.add(r);
            }
        }
        int sortCol = OVERVIEW_TABLE.sortCol;
        if (sortCol == 0) {
            out.sort(Comparator.comparing(MobDropPage::friendlyTargetName, String.CASE_INSENSITIVE_ORDER));
        } else if (sortCol == 2) {
            out.sort(Comparator.comparingLong((MobDropRule r) -> r.maxAmount).thenComparingLong(r -> r.minAmount));
        } else if (sortCol == 3) {
            out.sort(Comparator.comparingDouble(r -> r.chance));
        }
        if (sortCol >= 0 && OVERVIEW_TABLE.sortDesc) {
            java.util.Collections.reverse(out);
        }
        return out;
    }

    static String friendlyTargetName(MobDropRule rule) {
        if (rule == null) {
            return "";
        }
        if (rule.displayName != null && !rule.displayName.isBlank()) {
            return rule.displayName;
        }
        String t = rule.target == null ? "" : rule.target.trim().toLowerCase(Locale.ROOT);
        return switch (t) {
            case "@boss" -> tr("gui.module_shop_mobdrop.cat_boss");
            case "@monster" -> tr("gui.module_shop_mobdrop.cat_monster");
            case "@animal" -> tr("gui.module_shop_mobdrop.cat_animal");
            case "@all" -> tr("gui.module_shop_mobdrop.cat_all");
            default -> {
                if (!t.startsWith("#") && !t.endsWith(":*")) {
                    Identifier rl = Identifier.tryParse(t);
                    if (rl != null && BuiltInRegistries.ENTITY_TYPE.containsKey(rl)) {
                        yield BuiltInRegistries.ENTITY_TYPE.getValue(rl).getDescription().getString();
                    }
                }
                yield t;
            }
        };
    }

    private static String kindLabel(MatcherKind kind) {
        return switch (kind) {
            case EXACT -> tr("gui.module_shop_mobdrop.kind_exact");
            case TAG -> tr("gui.module_shop_mobdrop.kind_tag");
            case NAMESPACE -> tr("gui.module_shop_mobdrop.kind_namespace");
            case CATEGORY -> tr("gui.module_shop_mobdrop.kind_category");
        };
    }

    private static int kindColor(MatcherKind kind) {
        return switch (kind) {
            case EXACT -> ShopTheme.accent();
            case TAG -> ShopTheme.gold();
            case NAMESPACE -> ShopTheme.green();
            case CATEGORY -> ShopTheme.text2();
        };
    }

    private static String liveCurrency(AddonPageHost host) {
        String name = host == null ? "" : host.activeCurrencyName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        return MobDropClientState.currencyName;
    }

    private static String liveStarCurrency(AddonPageHost host) {
        String name = host == null ? "" : host.currencyName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        return MobDropClientState.starCurrencyName;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}
