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
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/**
 * 管理台（UI v3）：极简「输入代码一键添加」实盘标的 + 实时识别预览 + 快捷补加未上架热门标的 + 旧虚拟股清理。
 */
public final class AdminView implements StockView {
    private enum Mode { LIST, FORM, NEWS, AUDIT }

    private static final float PAD = 8.0F;
    private static final float ACTION_H = 22.0F;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private static final ListTable STOCKS = new ListTable();
    private static final ListTable AUDIT = new ListTable();

    private final Ui.Hits hits = new Ui.Hits();
    private SkiaTextField externalSymbol;
    private SkiaTextField name;
    private SkiaTextField symbol;
    private SkiaTextField sector;
    private SkiaTextField impact;
    private SkiaTextField news;

    private Mode mode = Mode.LIST;
    private String selected = "";
    private boolean editing;
    private PriceSource editSource = PriceSource.REAL_STOCK;
    private String editProvider = "auto";
    private long handledFeedTestVersion;
    private long confirmRemoveAt;
    private long lastRequest;
    private float[][] modeRects = new float[0][2];
    private float modeY;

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
        this.externalSymbol = field(host, 24, tr("gui.stock.v3.admin.ext_placeholder"));
        this.name = field(host, 24, tr("gui.stock.v3.admin.name_optional"));
        this.symbol = field(host, 10, tr("gui.stock.v3.admin.symbol_optional"));
        this.sector = field(host, 8, tr("gui.stock.admin_sector"));
        this.impact = field(host, 3, tr("gui.stock.admin_impact"));
        this.news = field(host, 60, tr("gui.stock.admin_news"));
    }

    private SkiaTextField field(AddonPageHost host, int maxLength, String placeholder) {
        SkiaTextField field = new SkiaTextField(host.screen(), host.font(), maxLength)
                .placeholder(placeholder).fontSize(V2.FS_S);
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
        syncFeedTestAutoFill();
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

    /** 收到新的识别测试回包后，若名称/代码栏为空则自动填入识别结果。 */
    private void syncFeedTestAutoFill() {
        if (StockMarketState.feedTestVersion == this.handledFeedTestVersion) {
            return;
        }
        this.handledFeedTestVersion = StockMarketState.feedTestVersion;
        StockMarketState.FeedTestResult ft = StockMarketState.lastFeedTest;
        if (ft == null || !ft.ok || this.editing) {
            return;
        }
        if (this.name != null && this.name.value().isBlank() && !ft.name.isEmpty()) {
            this.name.setValue(ft.name);
        }
        if (this.symbol != null && this.symbol.value().isBlank() && !ft.suggestedSymbol.isEmpty()) {
            this.symbol.setValue(ft.suggestedSymbol);
        }
    }

    @Override
    public String footLeft() {
        return switch (this.mode) {
            case LIST -> tr("gui.stock.v2.admin.foot_list", StockMarketState.adminStocks().size(),
                    this.selected.isEmpty() ? "—" : this.selected);
            case FORM -> tr(this.editing ? "gui.stock.v2.admin.foot_edit" : "gui.stock.v3.admin.foot_new");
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
        float[][] cols = V2.columns(x, b.w(), PAD, 4.0F, 44, 0, 48, 36, 48, 38, 28, 56);
        String[] heads = {tr("gui.stock.v2.col.code"), tr("gui.stock.v2.col.name"), tr("gui.stock.v2.col.source"),
                tr("gui.stock.v2.col.sector"), tr("gui.stock.v2.col.price"), tr("gui.stock.v2.col.vol"),
                tr("gui.stock.v2.col.holders"), tr("gui.stock.v2.col.status")};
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
                StockMarketState.Def def = StockMarketState.def(s.symbol);
                String displayName = def != null ? def.label() : s.name;
                float nw = V2.text(cv, displayName, V2.FS, s.enabled ? ShopTheme.text() : ShopTheme.text3(), cols[1][0], cy,
                        cols[1][1], Text.Align.LEFT);
                if (s.priceSource.isRealFeed() && !s.externalSymbol.isEmpty() && cols[1][1] - nw > 30.0F) {
                    V2.text(cv, s.externalSymbol, V2.FS_XS, ShopTheme.text3(), cols[1][0] + nw + 4.0F, cy,
                            cols[1][1] - nw - 4.0F, Text.Align.LEFT);
                }
                boolean compactSrc = cols[2][1] < Ui.sourceTagWidth(s.priceSource, false);
                Ui.sourceTag(cv, s.priceSource, compactSrc, cols[2][0], cy);
                V2.text(cv, s.sector, V2.FS_S, ShopTheme.text3(), cols[3][0], cy, cols[3][1], Text.Align.LEFT);
                V2.medium(cv, Ui.price(s.price), V2.FS_S, ShopTheme.text(), cols[4][0], cy, cols[4][1],
                        Text.Align.RIGHT);
                V2.medium(cv, Ui.marketVolume(s.marketVolume), V2.FS_S, ShopTheme.text2(), cols[5][0], cy, cols[5][1],
                        Text.Align.RIGHT);
                V2.medium(cv, String.valueOf(s.holders), V2.FS_S, ShopTheme.text2(), cols[6][0], cy, cols[6][1],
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

        // 底部操作条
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
            float bw = Math.max(30.0F, V2.buttonWidth(labels[i]));
            V2.Btn kind = !has ? V2.Btn.DISABLED : i == 3 ? V2.Btn.DANGER : V2.Btn.NORMAL;
            Ui.button(c, this.hits, ids[i], labels[i], kind, bx, cyBtn, bw, bh, b.mouseX(), b.mouseY());
            bx += bw + ShopTheme.CTRL_GAP;
        }
        String refreshLabel = tr("gui.stock.v3.admin.refresh_all");
        float rw = Math.max(36.0F, V2.buttonWidth(refreshLabel));
        Ui.button(c, this.hits, "refreshFeed", refreshLabel,
                StockMarketState.isPending() ? V2.Btn.DISABLED : V2.Btn.NORMAL,
                bx, cyBtn, rw, bh, b.mouseX(), b.mouseY());
        bx += rw + ShopTheme.CTRL_GAP;

        if (StockMarketState.legacySimulatedCount > 0) {
            String pruneLabel = StockMarketState.prunableSimulatedCount > 0
                    ? tr("gui.stock.v3.admin.prune_legacy_count", StockMarketState.prunableSimulatedCount)
                    : tr("gui.stock.v3.admin.prune_legacy");
            float pw = Math.max(44.0F, V2.buttonWidth(pruneLabel));
            boolean canPrune = StockMarketState.prunableSimulatedCount > 0 && !StockMarketState.isPending();
            Ui.button(c, this.hits, "pruneLegacy", pruneLabel, canPrune ? V2.Btn.NORMAL : V2.Btn.DISABLED,
                    bx, cyBtn, pw, bh, b.mouseX(), b.mouseY());
            if (!canPrune && Ui.in(b.mouseX(), b.mouseY(), bx, cyBtn, pw, bh)) {
                b.host().textTooltip(Component.translatable("msg.stock.pruned_simulated_blocked",
                        StockMarketState.legacySimulatedCount));
            }
            bx += pw + ShopTheme.CTRL_GAP;
        }

        String dividend = tr("gui.stock.admin_dividend");
        float dw = Math.max(30.0F, V2.buttonWidth(dividend));
        Ui.button(c, this.hits, "dividend", dividend, StockMarketState.fund > 0L ? V2.Btn.PRIMARY : V2.Btn.DISABLED,
                bx, cyBtn, dw, bh, b.mouseX(), b.mouseY());
        float fundX = bx + dw + ShopTheme.GAP;
        float fundW = x + b.w() - PAD - fundX;
        if (fundW > 28.0F) {
            V2.medium(c, tr("gui.stock.v2.admin.fund", V2.money(StockMarketState.fund)), V2.FS_S, ShopTheme.text2(),
                    fundX, by + ACTION_H * 0.5F, fundW, Text.Align.LEFT);
        }
    }

    private void placeField(Canvas c, AddonFrame b, SkiaTextField field, String caption, float x, float y, float w) {
        V2.section(c, caption, x, y + 3.0F, w);
        field.bounds(x, y + 7.5F, w, V2.CTRL).visible(true);
        field.render(c, b.mouseX(), b.mouseY(), b.dtMs());
    }

    private void renderForm(Canvas c, AddonFrame b) {
        Ui.card(c, b.x(), b.y(), b.w(), b.h());
        int save = c.save();
        Draw.clip(c, b.x(), b.y(), b.w(), b.h());

        float pad = b.h() < 210.0F ? 6.0F : 9.0F;
        float x = b.x() + pad;
        float w = Math.max(80.0F, b.w() - pad * 2.0F);
        float y = b.y() + pad;
        float gap = ShopTheme.GAP;
        float colW = (w - gap) / 2.0F;

        if (this.editing) {
            renderEditForm(c, b, x, y, w, colW, gap, pad);
            c.restoreToCount(save);
            return;
        }

        // ---- 极简新建表单：输入外部代码即可一键识别 & 添加（无价格缩放/基准价/波动/深度干扰）----
        V2.section(c, tr("gui.stock.v3.admin.ext_caption"), x, y + 3.0F, w);
        float row1Y = y + 8.0F;
        boolean testing = StockMarketState.isActionPending("testFeed");
        boolean adding = StockMarketState.isActionPending("autoAdd");
        String testLbl = tr(testing ? "gui.stock.admin_testing_feed" : "gui.stock.v3.admin.detect");
        String addLbl = tr(adding ? "gui.stock.pending" : "gui.stock.v3.admin.add_now");
        float testW = Math.max(44.0F, V2.buttonWidth(testLbl));
        float addW = Math.max(44.0F, V2.buttonWidth(addLbl));
        float extW = Math.max(64.0F, w - testW - addW - ShopTheme.CTRL_GAP * 2.0F);
        this.externalSymbol.enabled(true);
        this.externalSymbol.bounds(x, row1Y, extW, V2.CTRL).visible(true);
        this.externalSymbol.render(c, b.mouseX(), b.mouseY(), b.dtMs());
        boolean busy = StockMarketState.isPending();
        boolean hasInput = !this.externalSymbol.value().trim().isEmpty();
        Ui.button(c, this.hits, "testFeed", testLbl,
                (!hasInput || busy) ? V2.Btn.DISABLED : V2.Btn.NORMAL,
                x + extW + ShopTheme.CTRL_GAP, row1Y, testW, V2.CTRL, b.mouseX(), b.mouseY());
        Ui.button(c, this.hits, "autoAdd", addLbl,
                (!hasInput || busy) ? V2.Btn.DISABLED : V2.Btn.PRIMARY,
                x + extW + testW + ShopTheme.CTRL_GAP * 2.0F, row1Y, addW, V2.CTRL, b.mouseX(), b.mouseY());
        y = row1Y + V2.CTRL + 6.0F;

        // 实时识别预览卡片（点击「识别/测试」后自动展示市场、中文名、现价、真实成交量与源）
        StockMarketState.FeedTestResult ft = StockMarketState.lastFeedTest;
        if (ft != null && System.currentTimeMillis() - ft.receivedAt < 300_000L) {
            float cardH = 18.0F;
            drawFeedPreview(c, ft, x, y, w, cardH);
            y += cardH + 6.0F;
        }

        // 可选自定义行：名称（可留空自动获取） + 代码（可留空自动生成）
        this.symbol.enabled(true);
        placeField(c, b, this.name, tr("gui.stock.v3.admin.name_optional"), x, y, colW);
        placeField(c, b, this.symbol, tr("gui.stock.v3.admin.symbol_optional"), x + colW + gap, y, colW);
        y += 7.5F + V2.CTRL + 8.0F;

        // 快速补加未上架的热门内置标的（自动过滤已存在项）
        List<RealFeedPresets.Preset> unlisted = unlistedPresets();
        float bottomLimit = b.y() + b.h() - pad - 12.0F;
        if (y + 18.0F <= bottomLimit) {
            V2.section(c, tr("gui.stock.v3.admin.quick_unlisted"), x, y + 3.0F, w);
            float py = y + 8.5F;
            if (unlisted.isEmpty()) {
                Ui.healthDot(c, Ui.LIVE_GREEN, false, x + 3.0F, py + 4.5F);
                V2.medium(c, tr("gui.stock.v3.admin.all_presets_added", RealFeedPresets.ALL.size()),
                        V2.FS_S, Ui.accent(Ui.LIVE_GREEN), x + 9.0F, py + 4.5F, w - 10.0F, Text.Align.LEFT);
            } else {
                float px = x;
                float chipH = 11.5F;
                boolean compactChips = unlisted.size() > 10 || b.h() < 230.0F;
                for (RealFeedPresets.Preset preset : unlisted) {
                    String pName = tr(preset.nameKey());
                    String chipLabel = compactChips ? preset.symbol()
                            : (preset.symbol().equalsIgnoreCase(pName) ? preset.symbol() : preset.symbol() + " · " + pName);
                    float cw = Ui.presetChipWidth(chipLabel);
                    if (px > x && px + cw > x + w) {
                        px = x;
                        py += chipH + 3.0F;
                    }
                    if (py + chipH > bottomLimit) {
                        break;
                    }
                    int chipColor = preset.priceSource() == PriceSource.REAL_CRYPTO ? Ui.CRYPTO_COLOR : ShopTheme.accent();
                    float chipX = px;
                    px += Ui.presetChip(c, this.hits, "preset:" + preset.id(), chipLabel, chipColor, chipX, py, chipH,
                            b.mouseX(), b.mouseY());
                    if (Ui.in(b.mouseX(), b.mouseY(), chipX, py, cw, chipH)) {
                        b.host().textTooltip(Component.literal(pName + " · " + preset.externalSymbol()));
                    }
                }
            }
        }

        // 底部极简说明
        float hintY = b.y() + b.h() - pad - 4.0F;
        V2.text(c, tr("gui.stock.v3.admin.hint"), V2.FS_XS, ShopTheme.text3(), x, hintY, w, Text.Align.LEFT);
        c.restoreToCount(save);
    }

    private void drawFeedPreview(Canvas c, StockMarketState.FeedTestResult ft, float x, float y, float w, float h) {
        int accent = ft.ok ? Ui.sourceColor(ft.priceSource) : Ui.STALE_AMBER;
        int bg = ShopTheme.dark()
                ? Draw.alpha(accent, 0.14F)
                : Draw.alpha(Draw.lerp(0xFFFFFFFF, accent, 0.12F), 0.80F);
        Draw.fill(c, x, y, w, h, ShopTheme.STAGE_CARD_R, bg);
        Draw.stroke(c, x, y, w, h, ShopTheme.STAGE_CARD_R, 0.55F, Draw.alpha(Ui.accent(accent), 0.38F));
        float cy = y + h * 0.5F;
        if (!ft.ok) {
            Ui.healthDot(c, Ui.STALE_AMBER, false, x + 7.0F, cy);
            V2.medium(c, tr("msg.stock.feed_test_failed", ft.externalSymbol, ft.error),
                    V2.FS_S, Ui.accent(Ui.STALE_AMBER), x + 13.0F, cy, w - 18.0F, Text.Align.LEFT);
            return;
        }
        float cur = x + 5.0F;
        cur += Ui.sourceTag(c, ft.priceSource, true, cur, cy);
        if (!ft.sector.isEmpty() && cur + V2.tagWidth(ft.sector) < x + w * 0.6F) {
            cur += V2.tag(c, ft.sector, ShopTheme.text2(), cur, cy);
        }
        String rightPrice = Ui.price(ft.priceMicro)
                + (ft.marketVolume > 0L ? "  ·  " + tr("gui.stock.v3.real.vol_inline", Ui.marketVolume(ft.marketVolume)) : "")
                + (ft.provider.isEmpty() ? "" : "  ·  " + ft.provider);
        float rightW = Math.min(w * 0.48F, V2.width(rightPrice, V2.FS_S, ShopTheme.semibold()) + 8.0F);
        float statusW = Ui.feedStatusPillWidth(ft.feedStatus, true);
        float titleW = Math.max(24.0F, x + w - cur - rightW - statusW - 8.0F);
        String title = (ft.name.isEmpty() ? ft.suggestedSymbol : ft.name) + " (" + ft.externalSymbol + ")";
        V2.semibold(c, title, V2.FS_S, ShopTheme.text(), cur, cy, titleW, Text.Align.LEFT);
        Ui.feedStatusPill(c, ft.feedStatus, true, x + w - rightW - statusW - 4.0F, cy);
        V2.semibold(c, rightPrice, V2.FS_S, ShopTheme.text(), x + w - rightW - 4.0F, cy, rightW, Text.Align.RIGHT);
    }

    private void renderEditForm(Canvas c, AddonFrame b, float x, float y, float w, float colW, float gap, float pad) {
        float row = 7.5F + V2.CTRL + 6.0F;
        this.symbol.enabled(false);
        placeField(c, b, this.symbol, tr("gui.stock.admin_symbol"), x, y, colW);
        placeField(c, b, this.name, tr("gui.stock.admin_name"), x + colW + gap, y, colW);
        placeField(c, b, this.sector, tr("gui.stock.admin_sector"), x, y + row, colW);
        boolean realFeed = this.editSource != null && this.editSource.isRealFeed();
        if (realFeed) {
            this.externalSymbol.enabled(true);
            placeField(c, b, this.externalSymbol, tr("gui.stock.admin_external_symbol"), x + colW + gap, y + row, colW);
        } else {
            this.externalSymbol.visible(false);
        }
        float by = Math.min(y + row * 2.0F + 4.0F, b.y() + b.h() - pad - V2.CTRL);
        boolean busy = StockMarketState.isPending();
        if (realFeed) {
            float btnW = (w - gap * 2.0F) / 3.0F;
            boolean testing = StockMarketState.isActionPending("testFeed");
            Ui.button(c, this.hits, "save", tr("gui.stock.admin_save"), busy ? V2.Btn.DISABLED : V2.Btn.PRIMARY,
                    x, by, btnW, V2.CTRL, b.mouseX(), b.mouseY());
            Ui.button(c, this.hits, "testFeed",
                    tr(testing ? "gui.stock.admin_testing_feed" : "gui.stock.v3.admin.detect"),
                    busy ? V2.Btn.DISABLED : V2.Btn.NORMAL,
                    x + btnW + gap, by, btnW, V2.CTRL, b.mouseX(), b.mouseY());
            Ui.button(c, this.hits, "cancel", tr("gui.stock.admin_cancel"), V2.Btn.NORMAL,
                    x + (btnW + gap) * 2.0F, by, btnW, V2.CTRL, b.mouseX(), b.mouseY());
        } else {
            Ui.button(c, this.hits, "save", tr("gui.stock.admin_save"), busy ? V2.Btn.DISABLED : V2.Btn.PRIMARY,
                    x, by, colW, V2.CTRL, b.mouseX(), b.mouseY());
            Ui.button(c, this.hits, "cancel", tr("gui.stock.admin_cancel"), V2.Btn.NORMAL,
                    x + colW + gap, by, colW, V2.CTRL, b.mouseX(), b.mouseY());
        }
    }

    private static List<RealFeedPresets.Preset> unlistedPresets() {
        Set<String> listedSymbols = new HashSet<>();
        Set<String> listedExternal = new HashSet<>();
        for (StockMarketState.AdminStock s : StockMarketState.adminStocks()) {
            listedSymbols.add(s.symbol.toUpperCase(Locale.ROOT));
            if (s.externalSymbol != null && !s.externalSymbol.isEmpty()) {
                listedExternal.add(s.externalSymbol.toUpperCase(Locale.ROOT));
            }
        }
        List<RealFeedPresets.Preset> out = new ArrayList<>();
        for (RealFeedPresets.Preset preset : RealFeedPresets.ALL) {
            if (!listedSymbols.contains(preset.symbol().toUpperCase(Locale.ROOT))
                    && !listedExternal.contains(preset.externalSymbol().toUpperCase(Locale.ROOT))) {
                out.add(preset);
            }
        }
        return out;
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
                y + 7.5F, pubW, V2.CTRL, b.mouseX(), b.mouseY());
        float ny = y + 7.5F + V2.CTRL + 8.0F;
        placeField(c, b, this.news, tr("gui.stock.admin_news"), x, ny, w);
        V2.text(c, tr("gui.stock.admin_news_hint"), V2.FS_S, ShopTheme.text3(), x, ny + 7.5F + V2.CTRL + 10.0F, w,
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

    private void submitAutoAdd() {
        String ext = this.externalSymbol.value().trim();
        if (ext.isEmpty()) {
            return;
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("externalSymbol", ext);
        String customName = this.name.value().trim();
        if (!customName.isEmpty()) {
            tag.putString("name", customName);
        }
        String customSymbol = this.symbol.value().trim().toUpperCase(Locale.ROOT);
        if (!customSymbol.isEmpty()) {
            tag.putString("symbol", customSymbol);
        }
        tag.putString("providerOverride", "auto");
        StockMarketState.adminAction("autoAdd", tag);
    }

    private void submitEdit() {
        CompoundTag tag = new CompoundTag();
        tag.putString("symbol", this.symbol.value().trim().toUpperCase(Locale.ROOT));
        tag.putString("name", this.name.value().trim());
        tag.putString("sector", this.sector.value().trim());
        tag.putString("priceSource", this.editSource.name());
        if (this.editSource.isRealFeed()) {
            tag.putString("externalSymbol", this.externalSymbol.value().trim());
            tag.putString("providerOverride", this.editProvider == null || this.editProvider.isEmpty()
                    ? "auto" : this.editProvider);
        }
        StockMarketState.adminAction("edit", tag);
    }

    private void testFeed() {
        String ext = this.externalSymbol.value().trim();
        if (ext.isEmpty()) {
            return;
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("externalSymbol", ext);
        tag.putString("priceSource", this.editing && this.editSource.isRealFeed() ? this.editSource.name() : "AUTO");
        tag.putString("providerOverride", "auto");
        StockMarketState.adminAction("testFeed", tag);
    }

    private void refreshFeed() {
        StockMarketState.adminAction("refreshFeed", new CompoundTag());
    }

    private void pruneLegacySimulated() {
        StockMarketState.adminAction("pruneLegacySimulated", new CompoundTag());
    }

    private void applyPreset(String presetId) {
        RealFeedPresets.Preset preset = RealFeedPresets.byId(presetId);
        if (preset == null) {
            return;
        }
        this.externalSymbol.setValue(preset.externalSymbol());
        String localized = tr(preset.nameKey());
        this.name.setValue(localized.equals(preset.nameKey()) ? preset.defaultName() : localized);
        this.symbol.setValue(preset.symbol());
    }

    private void resetForm() {
        clearForm();
        open(Mode.LIST);
        StockMarketState.requestAdmin();
    }

    private void clearForm() {
        this.editing = false;
        this.editSource = PriceSource.REAL_STOCK;
        this.editProvider = "auto";
        if (this.externalSymbol != null) {
            this.externalSymbol.setValue("");
            this.name.setValue("");
            this.symbol.setValue("");
            this.sector.setValue("");
        }
    }

    private void editSelected() {
        StockMarketState.AdminStock stock = currentStock();
        if (stock == null) {
            return;
        }
        this.editing = true;
        StockMarketState.Def def = StockMarketState.def(stock.symbol);
        this.editSource = stock.priceSource != null ? stock.priceSource : PriceSource.SIMULATED;
        this.editProvider = stock.providerOverride == null || stock.providerOverride.isEmpty()
                ? "auto" : stock.providerOverride;
        this.symbol.setValue(stock.symbol);
        this.name.setValue(def == null ? stock.name : def.label());
        this.sector.setValue(stock.sector);
        this.externalSymbol.setValue(stock.externalSymbol == null ? "" : stock.externalSymbol);
        this.mode = Mode.FORM;
        this.confirmRemoveAt = 0L;
    }

    private void submitNews() {
        CompoundTag tag = new CompoundTag();
        tag.putString("symbol", this.symbol.value().trim().toUpperCase(Locale.ROOT));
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
                    case "pruneLegacy" -> pruneLegacySimulated();
                    case "dividend" -> payDividend();
                    case "autoAdd" -> submitAutoAdd();
                    case "save" -> submitEdit();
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
            case FORM -> this.editing
                    ? (this.editSource != null && this.editSource.isRealFeed()
                            ? new SkiaTextField[]{this.symbol, this.name, this.sector, this.externalSymbol}
                            : new SkiaTextField[]{this.symbol, this.name, this.sector})
                    : new SkiaTextField[]{this.externalSymbol, this.name, this.symbol};
            case NEWS -> new SkiaTextField[]{this.symbol, this.impact, this.news};
            default -> new SkiaTextField[0];
        };
    }

    private SkiaTextField[] allFields() {
        return new SkiaTextField[]{this.externalSymbol, this.name, this.symbol, this.sector, this.impact, this.news};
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
        boolean page = net.minecraft.client.Minecraft.getInstance().hasShiftDown();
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

    @Override
    public boolean isInputFocused() {
        for (SkiaTextField field : visibleFields()) {
            if (field != null && field.isFocused()) {
                return true;
            }
        }
        return false;
    }
}
