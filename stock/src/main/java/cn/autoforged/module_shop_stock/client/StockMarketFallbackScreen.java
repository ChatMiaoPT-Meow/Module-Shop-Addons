package cn.autoforged.module_shop_stock.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop.client.ui.widget.FilteredEditBox;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.PriceSource;
import cn.autoforged.module_shop_stock.market.PriceSource;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** AtomLib 不可用时的原版回退界面。 */
public final class StockMarketFallbackScreen extends Screen {
    private static final int PER_PAGE = 8;

    private final List<Button> stockButtons = new ArrayList<>();
    private FilteredEditBox quantity;
    private Button buy;
    private Button sell;
    private int page;

    public StockMarketFallbackScreen() {
        super(Component.translatable("gui.stock.title"));
    }

    @Override
    protected void init() {
        this.stockButtons.clear();
        int left = this.width / 2 - 118;
        int top = this.height / 2 - 86;
        addRenderableWidget(Button.builder(Component.literal("<"), button -> {
            this.page = Math.max(0, this.page - 1);
            rebuildWidgets();
        }).bounds(left + 178, top + 22, 18, 16).build());
        addRenderableWidget(Button.builder(Component.literal(">"), button -> {
            this.page++;
            rebuildWidgets();
        }).bounds(left + 220, top + 22, 18, 16).build());

        List<StockMarketState.Def> defs = StockMarketState.defs();
        int from = Math.min(this.page * PER_PAGE, Math.max(0, defs.size() - 1));
        for (int i = 0; i < PER_PAGE && from + i < defs.size(); i++) {
            StockMarketState.Def def = defs.get(from + i);
            int x = left + (i % 2) * 118;
            int y = top + 42 + (i / 2) * 20;
            stockButtons.add(addRenderableWidget(Button.builder(Component.literal(def.symbol),
                    button -> StockMarketState.select(def.symbol)).bounds(x, y, 112, 18).build()));
        }

        this.quantity = new FilteredEditBox(this.font, left, top + 126, 236, 18,
                Component.translatable("gui.stock.quantity"));
        this.quantity.setFilter(text -> text.chars().allMatch(ch -> Character.isDigit(ch) || ch == '.')
                && text.indexOf('.') == text.lastIndexOf('.'));
        this.quantity.setMaxLength(12);
        this.quantity.setValue(StockMarketState.quantity);
        this.quantity.setResponder(text -> StockMarketState.quantity = text);
        addRenderableWidget(this.quantity);

        this.buy = addRenderableWidget(Button.builder(Component.translatable("gui.stock.buy"),
                button -> {
                    StockMarketState.byAmountMode = false;
                    StockMarketState.submit(true);
                }).bounds(left, top + 148, 116, 20).build());
        this.sell = addRenderableWidget(Button.builder(Component.translatable("gui.stock.sell"),
                button -> {
                    StockMarketState.byAmountMode = false;
                    StockMarketState.submit(false);
                }).bounds(left + 120, top + 148, 116, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stock.refresh"),
                button -> StockMarketState.requestSnapshot()).bounds(left, top + 172, 116, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.stock.back"),
                button -> onClose()).bounds(left + 120, top + 172, 116, 18).build());

        if (!StockMarketState.hasSnapshot) {
            StockMarketState.requestSnapshot();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        int center = this.width / 2;
        int top = this.height / 2 - 86;
        String currency = StockMarketState.currency(
                Component.translatable("gui.stock.currency_default").getString());
        drawCentered(graphics, this.title, center, top, 0xFFFFFFFF);
        long delta = StockMarketState.index - StockMarketState.indexPrev;
        drawCentered(graphics, Component.translatable("gui.stock.index",
                StockMarketState.number(StockMarketState.index),
                StockMarketState.percent(StockMarketState.indexPrev <= 0L ? 0L
                        : delta * 10_000L / StockMarketState.indexPrev)).getString(),
                center, top + 12, delta >= 0L ? 0xFFFF7777 : 0xFF77CC99);
        graphics.text(this.font, Component.translatable("gui.stock.cash",
                StockMarketState.number(Math.max(0L, StockMarketState.balance)), currency).getString(),
                center - 118, top + 30, 0xFFC8C8C8, false);
        graphics.text(this.font, Component.translatable("gui.stock.assets",
                StockMarketState.number(StockMarketState.totalAssets())).getString(),
                center + 10, top + 30, 0xFFC8C8C8, false);

        StockMarketState.Quote quote = StockMarketState.selectedQuote();
        StockMarketState.Def def = StockMarketState.selectedDef();
        StockMarketState.Position pos = def == null ? new StockMarketState.Position() : StockMarketState.position(def.symbol);
        this.buy.active = def != null && quote != null
                && StockMarketState.sideGuard(def, quote, pos, "buy", false).allowed();
        this.sell.active = def != null && quote != null
                && StockMarketState.sideGuard(def, quote, pos, "sell", false).allowed();
        if (def == null || quote == null) {
            drawCentered(graphics, Component.translatable("gui.stock.loading"),
                    center, top + 110, 0xFFC8C8C8);
            return;
        }
        String sourceTag = "";
        if (def.isRealFeed()) {
            String srcKey = def.priceSource == PriceSource.REAL_CRYPTO
                    ? "gui.stock.v2.badge.real_crypto" : "gui.stock.v2.badge.real_stock";
            String feedKey = switch (quote.feedStatus) {
                case LIVE -> "gui.stock.v2.feed.live";
                case MARKET_CLOSED -> "gui.stock.v2.feed.closed";
                case STALE_PAUSED -> "gui.stock.v2.feed.stale_short";
                default -> "gui.stock.v2.badge.sim";
            };
            sourceTag = "[" + Component.translatable(srcKey).getString()
                    + "·" + Component.translatable(feedKey).getString() + "] ";
        }
        String price = sourceTag + def.label() + " · " + PriceMath.formatPrice(quote.price) + " " + currency
                + " " + StockMarketState.percent(quote.changeBps());
        drawCentered(graphics, price, center, top + 110,
                quote.changeBps() >= 0L ? 0xFFFF7777 : 0xFF77CC99);
        StockMarketState.Position position = pos;
        drawCentered(graphics, Component.translatable("gui.stock.position_line",
                PriceMath.formatQty(position.quantity),
                PriceMath.formatPrice(position.averageCost()),
                StockMarketState.number(StockMarketState.positionValue(quote.symbol)))
                .getString(), center, top + 121, 0xFFC8C8C8);
        Component message = StockMarketState.message();
        if (!message.getString().isEmpty()) {
            drawCentered(graphics, message, center, top + 196,
                    StockMarketState.messageError() ? 0xFFFF7777 : 0xFF77CC99);
        }
    }

    private void drawCentered(GuiGraphicsExtractor graphics, Component text, int centerX, int y, int color) {
        graphics.text(this.font, text, centerX - this.font.width(text) / 2, y, color, true);
    }

    private void drawCentered(GuiGraphicsExtractor graphics, String text, int centerX, int y, int color) {
        graphics.text(this.font, text, centerX - this.font.width(text) / 2, y, color, true);
    }

    @Override
    public void onClose() {
        ShopModules.back();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
