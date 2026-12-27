package cn.autoforged.module_shop_stock.client;

import cn.autoforged.module_shop.api.client.AddonFrame;
import cn.autoforged.module_shop.api.client.AddonPage;
import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop_stock.client.view.AdminView;
import cn.autoforged.module_shop_stock.client.view.NewsBoardView;
import cn.autoforged.module_shop_stock.client.view.PortfolioView;
import cn.autoforged.module_shop_stock.client.view.QuoteView;
import cn.autoforged.module_shop_stock.client.view.StockView;
import io.github.humbleui.skija.Canvas;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;

/**
 * 商店内容区的股市页（UI v2）：顶部工具条（标题 + 分段页签 + 当前页的搜索 / 筛选）、中间主体、
 * 底栏（左：计数说明；右：交易结果 / 市场新闻滚动播报 / 操作提示）。
 */
public final class StockMarketPage implements AddonPage {
    private enum Tab {
        QUOTE("gui.stock.v2.tab.quote"),
        PORTFOLIO("gui.stock.v2.tab.portfolio"),
        NEWS("gui.stock.v2.tab.news"),
        ADMIN("gui.stock.tab.admin");

        final String key;

        Tab(String key) {
            this.key = key;
        }
    }

    private final StockView[] views = new StockView[Tab.values().length];
    private Tab tab = Tab.QUOTE;
    private long nextHeartbeat;
    private float[][] segRects = new float[0][2];
    private float segY;
    private final float[] tickerRect = new float[4];
    private boolean tickerShown;

    public StockMarketPage() {
        this.views[Tab.QUOTE.ordinal()] = new QuoteView();
        this.views[Tab.PORTFOLIO.ordinal()] = new PortfolioView(this::openQuote);
        this.views[Tab.NEWS.ordinal()] = new NewsBoardView(this::openQuote);
        this.views[Tab.ADMIN.ordinal()] = new AdminView();
    }

    private void openQuote() {
        this.tab = Tab.QUOTE;
    }

    @Override
    public void init(AddonPageHost host) {
        for (StockView view : this.views) {
            view.init(host);
        }
        StockMarketState.requestSnapshot();
        this.nextHeartbeat = System.currentTimeMillis() + 40_000L;
        if (this.tab == Tab.ADMIN && !StockMarketState.admin) {
            this.tab = Tab.QUOTE;
        }
    }

    private int tabCount() {
        return StockMarketState.admin ? 4 : 3;
    }

    private void switchTo(Tab next) {
        if (next == this.tab) {
            return;
        }
        this.views[this.tab.ordinal()].cancelInput();
        this.tab = next;
    }

    private static final float FOOT_CAPSULE_H = 12.0F;

    private static AddonFrame body(AddonFrame f) {
        float stageX = f.x() + ShopTheme.GAP;
        float stageRight = f.x() + f.w() - ShopTheme.GAP;
        float stageW = Math.max(40.0F, stageRight - stageX);
        float stageY = f.y() + V2.BAR;
        float footY = f.y() + f.h() - V2.FOOT;
        float innerX = stageX + ShopTheme.STAGE_PAD;
        float innerY = stageY + ShopTheme.STAGE_PAD;
        float innerW = Math.max(40.0F, stageW - ShopTheme.STAGE_PAD * 2.0F);
        float innerH = Math.max(24.0F, footY - innerY - 4.0F);
        return new AddonFrame(f.host(), innerX, innerY, innerW, innerH, f.mouseX(), f.mouseY(), f.dtMs());
    }

    @Override
    public void render(Canvas canvas, AddonFrame f) {
        long now = System.currentTimeMillis();
        if (now >= this.nextHeartbeat) {
            this.nextHeartbeat = now + 40_000L;
            StockMarketState.heartbeat();
        }
        if (this.tab == Tab.ADMIN && !StockMarketState.admin) {
            this.tab = Tab.QUOTE;
        }
        StockView view = this.views[this.tab.ordinal()];

        // 8u 同心栅格：顶部全胶囊悬浮工具条（高 V2.CTRL = 16u）+ Tier 4 柔雾内容舞台（R = 12u）
        float stageX = f.x() + ShopTheme.GAP;
        float stageRight = f.x() + f.w() - ShopTheme.GAP;
        float stageW = Math.max(40.0F, stageRight - stageX);
        float barY = f.y() + ShopTheme.GAP;
        float cy = barY + V2.CTRL * 0.5F;

        float titleW = V2.bold(canvas, Component.translatable("gui.stock.v2.title").getString(), V2.FS_T,
                ShopTheme.text(), stageX, cy, 80.0F, Text.Align.LEFT);
        String[] labels = new String[tabCount()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = Component.translatable(Tab.values()[i].key).getString();
        }
        float sx = stageX + titleW + ShopTheme.GAP;
        this.segY = barY;
        this.segRects = V2.segmented(canvas, labels, this.tab.ordinal(), sx, this.segY, null);
        float tx = V2.segmentedRight(this.segRects) + ShopTheme.CTRL_GAP;
        view.toolbar(canvas, f, tx, barY, Math.max(0.0F, stageRight - tx));

        // Tier 4 统一柔雾内容舞台（R = 12u，严禁内嵌 glassCard / clearCard）
        float stageY = f.y() + V2.BAR;
        float stageH = Math.max(40.0F, f.y() + f.h() - ShopTheme.GAP - stageY);
        ShopTheme.contentStage(canvas, stageX, stageY, stageW, stageH);

        view.render(canvas, body(f));
        renderFoot(canvas, f, stageX, stageW, view);
    }

    // ------------------------------------------------------------------ 底栏（舞台内同心胶囊）

    private void renderFoot(Canvas canvas, AddonFrame f, float stageX, float stageW, StockView view) {
        float footY = f.y() + f.h() - V2.FOOT;
        String left = view.footLeft();
        V2.footInStage(canvas, stageX, footY, stageW, left, null);

        float capX = stageX + ShopTheme.STAGE_PAD;
        float capW = Math.max(40.0F, stageW - ShopTheme.STAGE_PAD * 2.0F);
        float lw = left == null ? 0.0F : Math.min(capW * 0.48F, V2.width(left, V2.FS_XS, false)) + 16.0F;
        float rx = capX + lw;
        float rw = capW - lw - 6.0F;
        float cy = footY + FOOT_CAPSULE_H * 0.5F;
        this.tickerShown = false;
        if (rw <= 8.0F) {
            return;
        }
        String message = StockMarketState.message().getString();
        boolean fresh = System.currentTimeMillis() - StockMarketState.messageAt() <= 12_000L;
        if (!message.isEmpty() && fresh) {
            int color = ShopTheme.adaptiveAccent(StockMarketState.messageError() ? ShopTheme.red() : ShopTheme.green());
            V2.medium(canvas, message, V2.FS_XS, color, rx, cy, rw, Text.Align.RIGHT);
        } else if (!StockMarketState.enabled || !StockMarketState.session) {
            V2.medium(canvas, Component.translatable(StockMarketState.enabled ? "gui.stock.hint_session"
                    : "gui.stock.hint_closed").getString(), V2.FS_XS, ShopTheme.adaptiveAccent(ShopTheme.gold()),
                    rx, cy, rw, Text.Align.RIGHT);
        } else if (!StockMarketState.tickerNews().isEmpty()) {
            this.tickerShown = true;
            this.tickerRect[0] = rx;
            this.tickerRect[1] = footY;
            this.tickerRect[2] = rw;
            this.tickerRect[3] = FOOT_CAPSULE_H;
            drawTicker(canvas, StockMarketState.tickerNews(), rx, footY, rw);
        } else {
            String hint = view.footHint();
            V2.text(canvas, hint != null ? hint : defaultHint(), V2.FS_XS, ShopTheme.text3(), rx, cy, rw,
                    Text.Align.RIGHT);
        }
    }

    /** 底栏新闻滚动播报：近期快讯首尾相接从右往左循环，利好红、利空绿。点击跳到该股行情。 */
    private static void drawTicker(Canvas canvas, List<StockMarketState.News> news, float x, float y, float w) {
        final float gap = 18.0F;
        float total = 0.0F;
        float[] widths = new float[news.size()];
        for (int i = 0; i < news.size(); i++) {
            widths[i] = V2.width(news.get(i).banner(), V2.FS_XS, ShopTheme.medium());
            total += widths[i] + gap;
        }
        int save = canvas.save();
        Draw.clip(canvas, x, y, w, FOOT_CAPSULE_H);
        float centerY = y + FOOT_CAPSULE_H * 0.5F;
        float offset = total <= w - 6.0F ? 0.0F : (System.currentTimeMillis() % 1_000_000L) / 1000.0F * 22.0F % total;
        float cursor = x + 3.0F - offset;
        for (int pass = 0; pass < 2 && cursor < x + w; pass++) {
            for (int i = 0; i < news.size() && cursor < x + w; i++) {
                StockMarketState.News n = news.get(i);
                if (cursor + widths[i] > x) {
                    int color = ShopTheme.adaptiveAccent(n.impact() >= 0 ? ShopTheme.red() : ShopTheme.green());
                    V2.medium(canvas, n.banner(), V2.FS_XS, color, cursor, centerY, widths[i] + 1.0F, Text.Align.LEFT);
                }
                cursor += widths[i] + gap;
            }
            if (offset == 0.0F) {
                break;
            }
        }
        canvas.restoreToCount(save);
    }

    private static String defaultHint() {
        return Component.translatable("gui.stock.hint",
                String.format(Locale.ROOT, "%.2f", StockMarketState.feeBps / 100.0D)).getString();
    }

    // ------------------------------------------------------------------ 输入

    @Override
    public boolean mouseClicked(AddonFrame f, double mouseX, double mouseY, int button) {
        if (button == 0) {
            int hit = segHit(mouseX, mouseY);
            if (hit >= 0) {
                switchTo(Tab.values()[hit]);
                return true;
            }
            if (this.tickerShown && mouseX >= this.tickerRect[0] && mouseX < this.tickerRect[0] + this.tickerRect[2]
                    && mouseY >= this.tickerRect[1] && mouseY < this.tickerRect[1] + this.tickerRect[3]) {
                StockMarketState.select(StockMarketState.newsSymbol);
                switchTo(Tab.QUOTE);
                return true;
            }
        }
        return this.views[this.tab.ordinal()].mouseClicked(body(f), mouseX, mouseY, button);
    }

    private int segHit(double mx, double my) {
        if (my < this.segY || my >= this.segY + V2.CTRL) {
            return -1;
        }
        for (int i = 0; i < this.segRects.length && i < tabCount(); i++) {
            if (mx >= this.segRects[i][0] && mx < this.segRects[i][0] + this.segRects[i][1]) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public boolean mouseReleased(AddonFrame f, double mouseX, double mouseY, int button) {
        return this.views[this.tab.ordinal()].mouseReleased(body(f), mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(AddonFrame f, double mouseX, double mouseY, int button, double dragX, double dragY) {
        return this.views[this.tab.ordinal()].mouseDragged(body(f), mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(AddonFrame f, double mouseX, double mouseY, double amount) {
        return this.views[this.tab.ordinal()].mouseScrolled(body(f), mouseX, mouseY, amount);
    }

    @Override
    public void clickedOutside() {
        this.views[this.tab.ordinal()].clickedOutside();
    }

    @Override
    public void cancelInput() {
        for (StockView view : this.views) {
            view.cancelInput();
        }
    }

    @Override
    public boolean isInputFocused() {
        return this.views[this.tab.ordinal()].isInputFocused();
    }
}
