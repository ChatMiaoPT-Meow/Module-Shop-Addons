package cn.autoforged.module_shop_stock.client.view;

import cn.autoforged.module_shop.api.client.AddonFrame;
import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.ListTable;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop.client.ui.widget.SkiaTextField;
import cn.autoforged.module_shop_stock.client.StockMarketState;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.RealFeedPresets;
import io.github.humbleui.skija.Canvas;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/** 管理台（UI v2）：股票列表（ListTable）/ 新建与编辑（含实盘数据源与一键预设）/ 消息事件 / 审计列表。 */
public final class AdminView implements StockView {
    private enum Mode { LIST, FORM, NEWS, AUDIT }

    private static final float PAD = 8.0F;
    private static final float ACTION_H = 22.0F;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private static final ListTable STOCKS = new ListTable();
    private static final ListTable AUDIT = new ListTable();

    private final Ui.Hits hits = new Ui.Hits();
    private SkiaTextField symbol;
    private SkiaTextField name;
    private SkiaTextField sector;
    private SkiaTextField base;
    private SkiaTextField vol;
    private SkiaTextField depth;
    private SkiaTextField externalSymbol;
    private SkiaTextField priceScale;
    private SkiaTextField providerOverride;
    private SkiaTextField impact;
    private SkiaTextField news;

    private Mode mode = Mode.LIST;
    private PriceSource formSource = PriceSource.SIMULATED;
    private String selected = "";
    private boolean editing;
    private long confirmRemoveAt;
    private long lastRequest;
    private float[][] modeRects = new float[0][2];
    private float modeY;
    private float[][] sourceRects = new float[0][2];
    private float sourceY;

    private static String tr(String key, Object... args) {
        return Ui.tr(key, args);
    }

    private void open(Mode target) {
        this.mode = target;
        this.confirmRemoveAt = 0L;
        if (target == Mode.FORM) {
            clearForm();
        }
    }

    @Override
    public void init(AddonPageHost host) {
        this.symbol = field(host, 8, tr("gui.stock.admin_symbol"), false);
        this.name = field(host, 24, tr("gui.stock.admin_name"), false);
        this.sector = field(host, 8, tr("gui.stock.admin_sector"), false);
        this.base = field(host, 9, tr("gui.stock.admin_base"), true);
        this.vol = field(host, 5, tr("gui.stock.admin_vol"), false);
        this.depth = field(host, 7, tr("gui.stock.v2.admin.depth"), true);
        this.externalSymbol = field(host, 24, tr("gui.stock.admin_external_placeholder"), false);
        this.priceScale = field(host, 12, "1.0", false);
        this.priceScale.editBox().setFilter(text -> text.chars().allMatch(ch -> Character.isDigit(ch) || ch == '.')
                && text.indexOf('.') == text.lastIndexOf('.'));
        this.providerOverride = field(host, 16, "auto", false);
        this.impact = field(host, 3, tr("gui.stock.admin_impact"), false);
        this.news = field(host, 60, tr("gui.stock.admin_news"), false);
    }

    private SkiaTextField field(AddonPageHost host, int maxLength, String placeholder, boolean digits) {
        SkiaTextField field = new SkiaTextField(host.screen(), host.font(), maxLength)
                .placeholder(placeholder).fontSize(V2.FS_S);
        if (digits) {
            field.editBox().setFilter(text -> text.chars().allMatch(Character::isDigit));
        }
        host.registerInput(field.editBox());
        return field;
    }

    // ------------------------------------------------------------------ 绘制

    @Override
    public void toolbar(Canvas c, AddonFrame f, float x, float y, float w) {
        if (!StockMarketState.admin) {
            return;
        }
        float cy = y + V2.CTRL * 0.5F;
        String[] labels = {tr("gui.stock.admin_tab_stocks"), tr("gui.stock.admin_tab_new"),
                tr("gui.stock.admin_tab_news"), tr("gui.stock.admin_tab_audit")};
        this.modeY = y;
        this.modeRects = V2.segmented(c, labels, this.mode.ordinal(), x, this.modeY, null);
        float rx = V2.segmentedRight(this.modeRects) + ShopTheme.GAP;
        if (x + w - rx > 30.0F) {
            V2.medium(c, tr("gui.stock.admin_stock_count", StockMarketState.adminStocks().size()), V2.FS_S,
                    ShopTheme.text3(), rx, cy, x + w - rx, Text.Align.RIGHT);
        }
    }

    @Override
    public void render(Canvas c, AddonFrame b) {
        this.hits.clear();
        if (!StockMarketState.admin) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - this.lastRequest > 6000L) {
            this.lastRequest = now;
            StockMarketState.requestAdmin();
        }
        hideInactiveFields();
        switch (this.mode) {
            case LIST -> renderList(c, b);
            case FORM -> renderForm(c, b);
            case NEWS -> renderNews(c, b);
            case AUDIT -> renderAudit(c, b);
            default -> {
            }
        }
    }

    @Override
    public String footLeft() {
        return switch (this.mode) {
            case LIST -> tr("gui.stock.v2.admin.foot_list", StockMarketState.adminStocks().size(),
                    this.selected.isEmpty() ? "—" : this.selected);
            case FORM -> tr(this.editing ? "gui.stock.v2.admin.foot_edit" : "gui.stock.v2.admin.foot_new");
            case NEWS -> tr("gui.stock.v2.admin.foot_news");
            case AUDIT -> tr("gui.stock.v2.admin.foot_audit", StockMarketState.audit().size());
        };
    }

    private StockMarketState.AdminStock currentStock() {
        for (StockMarketState.AdminStock stock : StockMarketState.adminStocks()) {
            if (stock.symbol.equals(this.selected)) {
                return stock;
            }
        }
        return null;
    }

    private void renderList(Canvas c, AddonFrame b) {
        float x = b.x();
        float tableH = Math.max(40.0F, b.h() - ACTION_H - ShopTheme.STAGE_PAD);
        Ui.card(c, x, b.y(), b.w(), tableH);
        List<StockMarketState.AdminStock> stocks = StockMarketState.adminStocks();
        float[][] cols = V2.columns(x, b.w(), PAD, 4.0F, 44, 0, 48, 38, 46, 32, 28, 56);
        String[] heads = {tr("gui.stock.v2.col.code"), tr("gui.stock.v2.col.name"), tr("gui.stock.v2.col.source"),
                tr("gui.stock.v2.col.sector"), tr("gui.stock.v2.col.price"), tr("gui.stock.v2.col.holders"),
                tr("gui.stock.v2.col.orders"), tr("gui.stock.v2.col.status")};
        Text.Align[] aligns = {Text.Align.LEFT, Text.Align.LEFT, Text.Align.LEFT, Text.Align.LEFT, Text.Align.RIGHT,
                Text.Align.RIGHT, Text.Align.RIGHT, Text.Align.LEFT};
        STOCKS.layout(x, b.y(), b.w(), tableH, cols, heads, aligns, null);
        STOCKS.sortCol = -1;
        if (stocks.isEmpty()) {
            V2.tableHead(c, x, b.y(), b.w(), cols, heads, aligns, -1, false);
            V2.empty(c, tr("gui.stock.loading"), x, b.y() + V2.HEAD, b.w(), tableH - V2.HEAD);
        } else {
            STOCKS.render(c, b.host().items(), b.mouseX(), b.mouseY(), b.dtMs(), stocks.size(), (cv, row, ry, hover) -> {
                StockMarketState.AdminStock s = stocks.get(row);
                if (s.symbol.equals(this.selected)) {
                    STOCKS.selected(cv, ry);
                }
                float cy = ry + V2.ROW / 2.0F;
                V2.semibold(cv, s.symbol, V2.FS_S, ShopTheme.text(), cols[0][0], cy, cols[0][1], Text.Align.LEFT);
                float nw = V2.text(cv, s.name, V2.FS, s.enabled ? ShopTheme.text() : ShopTheme.text3(), cols[1][0], cy,
                        cols[1][1], Text.Align.LEFT);
                if (s.priceSource.isRealFeed() && !s.externalSymbol.isEmpty() && cols[1][1] - nw > 30.0F) {
                    V2.text(cv, s.externalSymbol, V2.FS_XS, ShopTheme.text3(), cols[1][0] + nw + 4.0F, cy,
                            cols[1][1] - nw - 4.0F, Text.Align.LEFT);
                }
                boolean compactSrc = cols[2][1] < Ui.sourceTagWidth(s.priceSource, false);
                Ui.sourceTag(cv, s.priceSource, compactSrc, cols[2][0], cy);
                V2.text(cv, s.sector, V2.FS_S, ShopTheme.text3(), cols[3][0], cy, cols[3][1], Text.Align.LEFT);
                V2.medium(cv, V2.money(s.price), V2.FS_S, ShopTheme.text(), cols[4][0], cy, cols[4][1],
                        Text.Align.RIGHT);
                V2.medium(cv, String.valueOf(s.holders), V2.FS_S, ShopTheme.text2(), cols[5][0], cy, cols[5][1],
                        Text.Align.RIGHT);
                V2.medium(cv, String.valueOf(s.orders), V2.FS_S, ShopTheme.text2(), cols[6][0], cy, cols[6][1],
                        Text.Align.RIGHT);
                float cursor = cols[7][0];
                if (s.halted) {
                    cursor += V2.tag(cv, tr("gui.stock.v2.tag.halt"), ShopTheme.gold(), cursor, cy);
                }
                if (!s.enabled) {
                    V2.tag(cv, tr("gui.stock.v2.tag.delisted"), ShopTheme.text3(), cursor, cy);
                } else if (!s.halted) {
                    if (s.priceSource.isRealFeed()) {
                        if (!StockMarketState.realFeedEnabled) {
                            Ui.statusPill(cv, tr("gui.stock.v2.feed.disabled"), ShopTheme.gold(), false, cursor, cy);
                        } else {
                            Ui.feedStatusPill(cv, s.feedStatus, true, cursor, cy);
                        }
                    } else {
                        V2.tag(cv, tr("gui.stock.v2.admin.status_ok"), ShopTheme.accent(), cursor, cy);
                    }
                }
            });
        }

        // 操作条（舞台内轻卡，统一 CTRL_GAP）
        float by = b.y() + tableH + ShopTheme.STAGE_PAD;
        Ui.card(c, x, by, b.w(), ACTION_H);
        float bx = x + PAD;
        float bh = V2.CTRL;
        float cyBtn = by + (ACTION_H - bh) * 0.5F;
        StockMarketState.AdminStock current = currentStock();
        boolean has = current != null;
        boolean confirm = this.confirmRemoveAt > 0L && System.currentTimeMillis() - this.confirmRemoveAt < 4000L;
        String haltLabel = tr(has && current.halted ? "gui.stock.admin_resume" : "gui.stock.admin_halt");
        String listLabel = tr(has && !current.enabled ? "gui.stock.admin_list" : "gui.stock.admin_delist");
        String removeLabel = tr(confirm ? "gui.stock.admin_confirm_remove" : "gui.stock.admin_remove");
        String[] ids = {"edit", "halt", "listing", "remove"};
        String[] labels = {tr("gui.stock.admin_edit"), haltLabel, listLabel, removeLabel};
        for (int i = 0; i < ids.length; i++) {
            float bw = Math.max(32.0F, V2.buttonWidth(labels[i]));
            V2.Btn kind = !has ? V2.Btn.DISABLED : i == 3 ? V2.Btn.DANGER : V2.Btn.NORMAL;
            Ui.button(c, this.hits, ids[i], labels[i], kind, bx, cyBtn, bw, bh, b.mouseX(), b.mouseY());
            bx += bw + ShopTheme.CTRL_GAP;
        }
        String refreshLabel = tr("gui.stock.admin_refresh_feed");
        float rw = Math.max(36.0F, V2.buttonWidth(refreshLabel));
        Ui.button(c, this.hits, "refreshFeed", refreshLabel,
                StockMarketState.isPending() ? V2.Btn.DISABLED : V2.Btn.NORMAL,
                bx, cyBtn, rw, bh, b.mouseX(), b.mouseY());
        bx += rw + ShopTheme.CTRL_GAP;
        String dividend = tr("gui.stock.admin_dividend");
        float dw = Math.max(32.0F, V2.buttonWidth(dividend));
        Ui.button(c, this.hits, "dividend", dividend, StockMarketState.fund > 0L ? V2.Btn.PRIMARY : V2.Btn.DISABLED,
                bx, cyBtn, dw, bh, b.mouseX(), b.mouseY());
        float fundX = bx + dw + ShopTheme.GAP;
        float fundW = x + b.w() - PAD - fundX;
        if (fundW > 24.0F) {
            V2.medium(c, tr("gui.stock.v2.admin.fund", V2.money(StockMarketState.fund)), V2.FS_S, ShopTheme.text2(),
                    fundX, by + ACTION_H * 0.5F, fundW, Text.Align.LEFT);
        }
    }

    private void placeField(Canvas c, AddonFrame b, SkiaTextField field, String caption, float x, float y, float w) {
        placeField(c, b, field, caption, x, y, w, 7.5F);
    }

    private void placeField(Canvas c, AddonFrame b, SkiaTextField field, String caption, float x, float y, float w,
            float captionH) {
        V2.section(c, caption, x, y + captionH * 0.42F, w);
        field.bounds(x, y + captionH, w, V2.CTRL).visible(true);
        field.render(c, b.mouseX(), b.mouseY(), b.dtMs());
    }

    private static String presetChipLabel(RealFeedPresets.Preset preset, boolean compactChips) {
        if (compactChips) {
            return preset.symbol();
        }
        String pName = tr(preset.nameKey());
        return preset.symbol().equalsIgnoreCase(pName) ? preset.symbol() : preset.symbol() + " · " + pName;
    }

    private static int countPresetRows(float maxW, boolean compactChips) {
        int rows = 1;
        float px = 0.0F;
        for (RealFeedPresets.Preset preset : RealFeedPresets.ALL) {
            float cw = Ui.presetChipWidth(presetChipLabel(preset, compactChips));
            if (px > 0.0F && px + cw > maxW) {
                rows++;
                px = 0.0F;
            }
            px += cw + 4.0F;
        }
        return rows;
    }

    private void renderForm(Canvas c, AddonFrame b) {
        Ui.card(c, b.x(), b.y(), b.w(), b.h());
        int save = c.save();
        Draw.clip(c, b.x(), b.y(), b.w(), b.h());

        boolean realFeed = this.formSource.isRealFeed();
        float pad = b.h() < 225.0F ? 5.0F : 8.0F;
        float x = b.x() + pad;
        float w = Math.max(80.0F, b.w() - pad * 2.0F);
        float gap = b.h() < 225.0F ? 6.0F : ShopTheme.GAP;
        float colW = (w - gap) / 2.0F;
        float col3W = (w - gap * 2.0F) / 3.0F;

        // 预先测算预设换行与总高度：窄窗 / 高 GUI 缩放（b.h() ~ 180–225u）自动切入紧凑 3 行布局，确保按钮与提示永不越界
        boolean compactChips = b.h() < 235.0F || countPresetRows(w, false) > 2;
        int presetRows = countPresetRows(w, compactChips);
        float spaciousNeed = pad * 2.0F
                + (7.5F + presetRows * 11.5F + Math.max(0, presetRows - 1) * 3.0F + 7.0F)
                + (7.5F + V2.CTRL + 6.5F)
                + (realFeed ? 4.0F : 3.0F) * (7.5F + V2.CTRL + 5.5F)
                + (2.0F + V2.CTRL + 11.0F);
        boolean compactLayout = b.h() < spaciousNeed;
        float captionH = compactLayout ? 6.5F : 7.5F;
        float rowGap = compactLayout ? 3.0F : 5.5F;
        float row = captionH + V2.CTRL + rowGap;
        float y = b.y() + pad;

        // 1. 一键实盘预设芯片栏（紧缺高度时使用紧凑代码芯片并附悬停详情提示）
        V2.section(c, tr("gui.stock.admin_presets"), x, y + captionH * 0.42F, w);
        float py = y + captionH;
        float px = x;
        float chipH = 11.5F;
        for (RealFeedPresets.Preset preset : RealFeedPresets.ALL) {
            String chipLabel = presetChipLabel(preset, compactChips);
            float cw = Ui.presetChipWidth(chipLabel);
            if (px > x && px + cw > x + w) {
                px = x;
                py += chipH + 2.5F;
            }
            int chipColor = preset.priceSource() == PriceSource.REAL_CRYPTO ? Ui.CRYPTO_COLOR : ShopTheme.accent();
            float chipX = px;
            px += Ui.presetChip(c, this.hits, "preset:" + preset.id(), chipLabel, chipColor, chipX, py, chipH,
                    b.mouseX(), b.mouseY());
            if (compactChips && Ui.in(b.mouseX(), b.mouseY(), chipX, py, cw, chipH)) {
                b.host().textTooltip(Component.literal(tr(preset.nameKey()) + " · " + preset.externalSymbol()));
            }
        }
        y = py + chipH + rowGap + (compactLayout ? 0.5F : 1.5F);

        // 2. 数据源分段开关（模拟盘 / 真实股市 / 区块链加密；紧凑高度下标题与分段器同行以节省纵向空间）
        String[] sourceLabels = {
                tr("gui.stock.admin_source_sim"),
                tr("gui.stock.admin_source_real_stock"),
                tr("gui.stock.admin_source_real_crypto")};
        String srcCaption = tr("gui.stock.admin_source");
        float srcLabelW = V2.width(srcCaption, V2.FS_XS, false) + 6.0F;
        boolean inlineSource = compactLayout && w > srcLabelW + 205.0F;
        if (inlineSource) {
            V2.section(c, srcCaption, x, y + V2.CTRL * 0.5F, srcLabelW);
            this.sourceY = y;
            this.sourceRects = Ui.segmentedNested(c, sourceLabels, this.formSource.ordinal(), x + srcLabelW,
                    this.sourceY, b.mouseX(), b.mouseY());
        } else {
            V2.section(c, srcCaption, x, y + captionH * 0.42F, w);
            this.sourceY = y + captionH;
            this.sourceRects = Ui.segmentedNested(c, sourceLabels, this.formSource.ordinal(), x, this.sourceY,
                    b.mouseX(), b.mouseY());
        }
        y = this.sourceY + V2.CTRL + rowGap + (compactLayout ? 0.5F : 1.0F);

        // 3. 字段表单区（实盘在紧凑高度下自动 3 行×3 列排布，确保按钮恒在舞台内）
        this.symbol.enabled(!this.editing);
        float afterFieldsY;
        if (realFeed && compactLayout) {
            placeField(c, b, this.symbol, tr("gui.stock.admin_symbol"), x, y, col3W, captionH);
            placeField(c, b, this.name, tr("gui.stock.admin_name"), x + col3W + gap, y, col3W, captionH);
            placeField(c, b, this.sector, tr("gui.stock.admin_sector"), x + (col3W + gap) * 2.0F, y, col3W, captionH);

            float r1y = y + row;
            placeField(c, b, this.externalSymbol, tr("gui.stock.admin_external_symbol"), x, r1y, col3W, captionH);
            placeField(c, b, this.priceScale, tr("gui.stock.admin_price_scale"), x + col3W + gap, r1y, col3W, captionH);
            placeField(c, b, this.providerOverride, tr("gui.stock.admin_provider"),
                    x + (col3W + gap) * 2.0F, r1y, col3W, captionH);

            float r2y = y + row * 2.0F;
            placeField(c, b, this.base, tr("gui.stock.admin_base"), x, r2y, col3W, captionH);
            placeField(c, b, this.vol, tr("gui.stock.admin_vol"), x + col3W + gap, r2y, col3W, captionH);
            placeField(c, b, this.depth, tr("gui.stock.v2.admin.depth"), x + (col3W + gap) * 2.0F, r2y, col3W, captionH);
            afterFieldsY = y + row * 3.0F;
        } else {
            placeField(c, b, this.symbol, tr("gui.stock.admin_symbol"), x, y, colW, captionH);
            placeField(c, b, this.name, tr("gui.stock.admin_name"), x + colW + gap, y, colW, captionH);
            placeField(c, b, this.sector, tr("gui.stock.admin_sector"), x, y + row, colW, captionH);
            placeField(c, b, this.base, tr("gui.stock.admin_base"), x + colW + gap, y + row, colW, captionH);
            if (realFeed) {
                placeField(c, b, this.externalSymbol, tr("gui.stock.admin_external_symbol"),
                        x, y + row * 2.0F, colW, captionH);
                placeField(c, b, this.priceScale, tr("gui.stock.admin_price_scale"),
                        x + colW + gap, y + row * 2.0F, colW, captionH);
                float r3y = y + row * 3.0F;
                placeField(c, b, this.vol, tr("gui.stock.admin_vol"), x, r3y, col3W, captionH);
                placeField(c, b, this.depth, tr("gui.stock.v2.admin.depth"), x + col3W + gap, r3y, col3W, captionH);
                placeField(c, b, this.providerOverride, tr("gui.stock.admin_provider"),
                        x + (col3W + gap) * 2.0F, r3y, col3W, captionH);
                afterFieldsY = y + row * 4.0F;
            } else {
                placeField(c, b, this.vol, tr("gui.stock.admin_vol"), x, y + row * 2.0F, colW, captionH);
                placeField(c, b, this.depth, tr("gui.stock.v2.admin.depth"), x + colW + gap, y + row * 2.0F, colW,
                        captionH);
                afterFieldsY = y + row * 3.0F;
            }
        }

        // 4. 操作按钮行（严格限位在 b.y() + b.h() 之内，绝不溢到底栏）
        float maxBtnY = b.y() + b.h() - pad - V2.CTRL;
        float by = Math.min(afterFieldsY + (compactLayout ? 1.0F : 2.0F), maxBtnY);
        if (realFeed) {
            float btnW = col3W;
            boolean testing = StockMarketState.isActionPending("testFeed");
            Ui.button(c, this.hits, "save", tr("gui.stock.admin_save"),
                    StockMarketState.isPending() ? V2.Btn.DISABLED : V2.Btn.PRIMARY,
                    x, by, btnW, V2.CTRL, b.mouseX(), b.mouseY());
            Ui.button(c, this.hits, "testFeed",
                    tr(testing ? "gui.stock.admin_testing_feed" : "gui.stock.admin_test_feed"),
                    StockMarketState.isPending() ? V2.Btn.DISABLED : V2.Btn.NORMAL,
                    x + btnW + gap, by, btnW, V2.CTRL, b.mouseX(), b.mouseY());
            Ui.button(c, this.hits, "cancel", tr("gui.stock.admin_cancel"), V2.Btn.NORMAL,
                    x + (btnW + gap) * 2.0F, by, btnW, V2.CTRL, b.mouseX(), b.mouseY());
        } else {
            Ui.button(c, this.hits, "save", tr("gui.stock.admin_save"),
                    StockMarketState.isPending() ? V2.Btn.DISABLED : V2.Btn.PRIMARY,
                    x, by, colW, V2.CTRL, b.mouseX(), b.mouseY());
            Ui.button(c, this.hits, "cancel", tr("gui.stock.admin_cancel"), V2.Btn.NORMAL, x + colW + gap, by, colW,
                    V2.CTRL, b.mouseX(), b.mouseY());
        }
        String hintKey = realFeed ? "gui.stock.admin_real_form_hint" : "gui.stock.admin_form_hint";
        float hintY = by + V2.CTRL + 6.5F;
        if (hintY + 3.5F <= b.y() + b.h() - 1.5F) {
            V2.text(c, tr(hintKey), V2.FS_XS, ShopTheme.text3(), x, hintY, w, Text.Align.LEFT);
        }
        c.restoreToCount(save);
    }

    private void renderNews(Canvas c, AddonFrame b) {
        Ui.card(c, b.x(), b.y(), b.w(), b.h());
        float pad = 10.0F;
        float x = b.x() + pad;
        float w = b.w() - pad * 2.0F;
        float y = b.y() + pad;
        float gap = ShopTheme.CTRL_GAP;
        float sw = 80.0F;
        float iw = 56.0F;
        float pubW = Math.max(40.0F, V2.buttonWidth(tr("gui.stock.admin_publish")) + 12.0F);
        placeField(c, b, this.symbol, tr("gui.stock.admin_symbol"), x, y, sw);
        placeField(c, b, this.impact, tr("gui.stock.admin_impact"), x + sw + gap, y, iw);
        Ui.button(c, this.hits, "publish", tr("gui.stock.admin_publish"), V2.Btn.PRIMARY, x + sw + iw + gap * 2.0F,
                y + 8.0F, pubW, V2.CTRL, b.mouseX(), b.mouseY());
        float ny = y + 8.0F + V2.CTRL + 8.0F;
        placeField(c, b, this.news, tr("gui.stock.admin_news"), x, ny, w);
        V2.text(c, tr("gui.stock.admin_news_hint"), V2.FS_S, ShopTheme.text3(), x, ny + 8.0F + V2.CTRL + 10.0F, w,
                Text.Align.LEFT);
    }

    private void renderAudit(Canvas c, AddonFrame b) {
        Ui.card(c, b.x(), b.y(), b.w(), b.h());
        List<StockMarketState.AuditRow> rows = StockMarketState.audit();
        float[][] cols = V2.columns(b.x(), b.w(), PAD, 6.0F, 66, 70, 60, 0);
        String[] heads = {tr("gui.stock.v2.col.time"), tr("gui.stock.v2.col.actor"), tr("gui.stock.v2.col.action"),
                tr("gui.stock.v2.col.detail")};
        Text.Align[] aligns = {Text.Align.LEFT, Text.Align.LEFT, Text.Align.LEFT, Text.Align.LEFT};
        AUDIT.layout(b.x(), b.y(), b.w(), b.h(), cols, heads, aligns, null);
        AUDIT.sortCol = -1;
        if (rows.isEmpty()) {
            V2.tableHead(c, b.x(), b.y(), b.w(), cols, heads, aligns, -1, false);
            V2.empty(c, tr("gui.stock.no_audit"), b.x(), b.y() + V2.HEAD, b.w(), b.h() - V2.HEAD);
            return;
        }
        AUDIT.render(c, b.host().items(), b.mouseX(), b.mouseY(), b.dtMs(), rows.size(), (cv, row, ry, hover) -> {
            StockMarketState.AuditRow r = rows.get(row);
            float cy = ry + V2.ROW / 2.0F;
            V2.text(cv, CLOCK.format(Instant.ofEpochMilli(r.time)), V2.FS_S, ShopTheme.text2(), cols[0][0], cy,
                    cols[0][1], Text.Align.LEFT);
            V2.medium(cv, r.actor, V2.FS_S, ShopTheme.text(), cols[1][0], cy, cols[1][1], Text.Align.LEFT);
            V2.semibold(cv, r.action, V2.FS_S, ShopTheme.text(), cols[2][0], cy, cols[2][1], Text.Align.LEFT);
            V2.text(cv, r.detail, V2.FS_S, ShopTheme.text2(), cols[3][0], cy, cols[3][1], Text.Align.LEFT);
        });
    }

    // ------------------------------------------------------------------ 动作

    private void submitForm() {
        String symbolText = this.symbol.value().trim().toUpperCase(Locale.ROOT);
        CompoundTag tag = new CompoundTag();
        tag.putString("symbol", symbolText);
        tag.putString("name", this.name.value());
        tag.putString("sector", this.sector.value());
        tag.putString("base", this.base.value());
        tag.putString("vol", this.vol.value());
        tag.putString("depth", this.depth.value());
        tag.putString("priceSource", this.formSource.name());
        if (this.formSource.isRealFeed()) {
            tag.putString("externalSymbol", this.externalSymbol.value().trim());
            String scaleText = this.priceScale.value().trim();
            tag.putString("priceScale", scaleText.isEmpty() ? "1.0" : scaleText);
            String provText = this.providerOverride.value().trim();
            tag.putString("providerOverride", provText.isEmpty() ? "auto" : provText);
        }
        StockMarketState.adminAction(this.editing ? "edit" : "add", tag);
    }

    private void testFeed() {
        if (!this.formSource.isRealFeed()) {
            return;
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("priceSource", this.formSource.name());
        tag.putString("externalSymbol", this.externalSymbol.value().trim());
        String scaleText = this.priceScale.value().trim();
        tag.putString("priceScale", scaleText.isEmpty() ? "1.0" : scaleText);
        String provText = this.providerOverride.value().trim();
        tag.putString("providerOverride", provText.isEmpty() ? "auto" : provText);
        StockMarketState.adminAction("testFeed", tag);
    }

    private void refreshFeed() {
        CompoundTag tag = new CompoundTag();
        StockMarketState.AdminStock cur = currentStock();
        if (cur != null && cur.priceSource.isRealFeed()) {
            tag.putString("symbol", cur.symbol);
        }
        StockMarketState.adminAction("refreshFeed", tag);
    }

    private void applyPreset(String presetId) {
        RealFeedPresets.Preset preset = RealFeedPresets.byId(presetId);
        if (preset == null) {
            return;
        }
        this.formSource = preset.priceSource();
        if (!this.editing && this.symbol != null) {
            this.symbol.setValue(preset.symbol());
        }
        if (this.name != null) {
            String localized = tr(preset.nameKey());
            this.name.setValue(localized.equals(preset.nameKey()) ? preset.defaultName() : localized);
            this.sector.setValue(preset.sector());
            this.base.setValue(String.valueOf(preset.defaultBase()));
            this.vol.setValue(String.format(Locale.ROOT, "%.3f", preset.defaultVol()));
            this.depth.setValue(String.valueOf(preset.defaultDepth()));
            this.externalSymbol.setValue(preset.externalSymbol());
            this.priceScale.setValue(StockMarketState.formatScale(preset.priceScale()));
            this.providerOverride.setValue("auto");
        }
    }

    private void resetForm() {
        clearForm();
        open(Mode.LIST);
        StockMarketState.requestAdmin();
    }

    private void clearForm() {
        this.editing = false;
        this.formSource = PriceSource.SIMULATED;
        if (this.symbol != null) {
            this.symbol.setValue("");
            this.name.setValue("");
            this.sector.setValue("");
            this.base.setValue("");
            this.vol.setValue("0.045");
            this.depth.setValue("3500");
            this.externalSymbol.setValue("");
            this.priceScale.setValue("1.0");
            this.providerOverride.setValue("auto");
        }
    }

    private void editSelected() {
        StockMarketState.AdminStock stock = currentStock();
        if (stock == null) {
            return;
        }
        this.editing = true;
        StockMarketState.Def def = StockMarketState.def(stock.symbol);
        this.formSource = stock.priceSource != null ? stock.priceSource : PriceSource.SIMULATED;
        this.symbol.setValue(stock.symbol);
        this.name.setValue(def == null ? stock.name : def.label());
        this.sector.setValue(stock.sector);
        this.base.setValue(String.valueOf(stock.base));
        this.vol.setValue(String.format(Locale.ROOT, "%.3f", stock.volatility));
        this.depth.setValue(String.valueOf(stock.depth));
        this.externalSymbol.setValue(stock.externalSymbol == null ? "" : stock.externalSymbol);
        this.priceScale.setValue(StockMarketState.formatScale(stock.priceScale));
        this.providerOverride.setValue(stock.providerOverride == null || stock.providerOverride.isEmpty()
                ? "auto" : stock.providerOverride);
        this.mode = Mode.FORM;
        this.confirmRemoveAt = 0L;
    }

    private void submitNews() {
        CompoundTag tag = new CompoundTag();
        tag.putString("symbol", this.symbol.value().trim().toUpperCase(java.util.Locale.ROOT));
        tag.putString("impact", this.impact.value());
        tag.putString("text", this.news.value());
        StockMarketState.adminAction("news", tag);
    }

    private void toggleHalt() {
        StockMarketState.AdminStock stock = currentStock();
        if (stock != null) {
            StockMarketState.adminAction("toggleHalt", symbolTag(stock.symbol));
        }
    }

    private void toggleListing() {
        StockMarketState.AdminStock stock = currentStock();
        if (stock != null) {
            StockMarketState.adminAction("toggleEnabled", symbolTag(stock.symbol));
        }
    }

    private void removeSelected() {
        StockMarketState.AdminStock stock = currentStock();
        if (stock == null) {
            return;
        }
        boolean risky = stock.holders > 0 || stock.orders > 0;
        long now = System.currentTimeMillis();
        if (risky && (this.confirmRemoveAt == 0L || now - this.confirmRemoveAt > 4000L)) {
            this.confirmRemoveAt = now;
            return;
        }
        CompoundTag tag = symbolTag(stock.symbol);
        tag.putBoolean("force", risky);
        this.confirmRemoveAt = 0L;
        this.selected = "";
        StockMarketState.adminAction("remove", tag);
    }

    private void payDividend() {
        StockMarketState.adminAction("dividend", new CompoundTag());
    }

    private static CompoundTag symbolTag(String symbol) {
        CompoundTag tag = new CompoundTag();
        tag.putString("symbol", symbol);
        return tag;
    }

    // ------------------------------------------------------------------ 输入

    @Override
    public boolean mouseClicked(AddonFrame f, double mx, double my, int button) {
        if (!StockMarketState.admin) {
            return false;
        }
        for (SkiaTextField field : visibleFields()) {
            if (field.mouseClicked(mx, my, button)) {
                return true;
            }
        }
        if (button == 0) {
            int seg = Ui.segHit(this.modeRects, this.modeY, mx, my);
            if (seg >= 0) {
                open(Mode.values()[seg]);
                return true;
            }
            if (this.mode == Mode.FORM) {
                int srcSeg = Ui.segHit(this.sourceRects, this.sourceY, mx, my);
                if (srcSeg >= 0 && srcSeg < PriceSource.values().length) {
                    clickedOutside();
                    this.formSource = PriceSource.values()[srcSeg];
                    if (this.formSource.isRealFeed()) {
                        if (this.priceScale != null && this.priceScale.value().trim().isEmpty()) {
                            this.priceScale.setValue("1.0");
                        }
                        if (this.providerOverride != null && this.providerOverride.value().trim().isEmpty()) {
                            this.providerOverride.setValue("auto");
                        }
                    }
                    return true;
                }
            }
            String id = this.hits.at(mx, my);
            if (id != null) {
                if (id.startsWith("preset:")) {
                    clickedOutside();
                    applyPreset(id.substring(7));
                    return true;
                }
                switch (id) {
                    case "edit" -> editSelected();
                    case "halt" -> toggleHalt();
                    case "listing" -> toggleListing();
                    case "remove" -> removeSelected();
                    case "refreshFeed" -> refreshFeed();
                    case "dividend" -> payDividend();
                    case "save" -> submitForm();
                    case "testFeed" -> testFeed();
                    case "cancel" -> resetForm();
                    case "publish" -> submitNews();
                    default -> {
                    }
                }
                return true;
            }
            if (this.mode == Mode.LIST && STOCKS.pressBar(mx, my)) {
                return true;
            }
            if (this.mode == Mode.AUDIT && AUDIT.pressBar(mx, my)) {
                return true;
            }
        }
        if (this.mode == Mode.LIST) {
            ListTable.Hit hit = STOCKS.click(mx, my);
            if (hit != null) {
                List<StockMarketState.AdminStock> stocks = StockMarketState.adminStocks();
                if (hit.row() >= 0 && hit.row() < stocks.size()) {
                    this.selected = stocks.get(hit.row()).symbol;
                    this.confirmRemoveAt = 0L;
                }
                return true;
            }
        } else if (this.mode == Mode.AUDIT) {
            return AUDIT.click(mx, my) != null;
        }
        return false;
    }

    private SkiaTextField[] visibleFields() {
        return switch (this.mode) {
            case FORM -> this.formSource.isRealFeed()
                    ? new SkiaTextField[]{this.symbol, this.name, this.sector, this.base, this.externalSymbol,
                            this.priceScale, this.vol, this.depth, this.providerOverride}
                    : new SkiaTextField[]{this.symbol, this.name, this.sector, this.base, this.vol, this.depth};
            case NEWS -> new SkiaTextField[]{this.symbol, this.impact, this.news};
            default -> new SkiaTextField[0];
        };
    }

    private SkiaTextField[] allFields() {
        return new SkiaTextField[]{this.symbol, this.name, this.sector, this.base, this.vol, this.depth,
                this.externalSymbol, this.priceScale, this.providerOverride, this.impact, this.news};
    }

    private void hideInactiveFields() {
        SkiaTextField[] active = visibleFields();
        for (SkiaTextField field : allFields()) {
            if (field == null) {
                continue;
            }
            boolean keep = false;
            for (SkiaTextField shown : active) {
                if (shown == field) {
                    keep = true;
                    break;
                }
            }
            if (!keep) {
                field.visible(false);
            }
        }
        if (this.mode == Mode.NEWS && this.symbol != null) {
            this.symbol.enabled(true);
        }
    }

    @Override
    public boolean mouseReleased(AddonFrame f, double mx, double my, int button) {
        boolean handled = STOCKS.releaseBar() | AUDIT.releaseBar();
        for (SkiaTextField field : visibleFields()) {
            handled |= field.mouseReleased(mx, my, button);
        }
        return handled;
    }

    @Override
    public boolean mouseDragged(AddonFrame f, double mx, double my, int button, double dx, double dy) {
        if (STOCKS.dragBar(my) || AUDIT.dragBar(my)) {
            return true;
        }
        for (SkiaTextField field : visibleFields()) {
            if (field.mouseDragged(mx, my, button, dx, dy)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(AddonFrame f, double mx, double my, double amount) {
        boolean page = net.minecraft.client.gui.screens.Screen.hasShiftDown();
        if (this.mode == Mode.LIST) {
            return STOCKS.wheel(mx, my, amount, page);
        }
        if (this.mode == Mode.AUDIT) {
            return AUDIT.wheel(mx, my, amount, page);
        }
        return false;
    }

    @Override
    public void clickedOutside() {
        for (SkiaTextField field : visibleFields()) {
            field.blur();
        }
    }

    @Override
    public void cancelInput() {
        STOCKS.releaseBar();
        AUDIT.releaseBar();
        for (SkiaTextField field : allFields()) {
            if (field != null) {
                field.blur();
                field.visible(false);
            }
        }
    }
}
