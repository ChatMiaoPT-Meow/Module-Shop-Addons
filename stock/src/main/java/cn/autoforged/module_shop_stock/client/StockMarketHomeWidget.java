package cn.autoforged.module_shop_stock.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgetKit;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop_stock.StockMarketMod;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.PriceSource;
import io.github.humbleui.skija.Canvas;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * 发现首页 / 个人页「股市脉搏」响应式小组件（严格 Dist.CLIENT 隔离）。
 * 宿主负责绘制 Tier 2/3 液态玻璃外壳，本类仅在透明玻璃上绘制数据内容。
 */
@EventBusSubscriber(modid = StockMarketMod.MODID, value = Dist.CLIENT)
public final class StockMarketHomeWidget {
    public static final String WIDGET_ID = "stock_market_pulse";
    private static final int CRYPTO_COLOR = 0xFF8B5CF6;
    private static final int LIVE_GREEN = 0xFF10B981;
    private static final int STALE_AMBER = 0xFFF59E0B;
    private static long lastRequestAt;
    private static long lastHeartbeatAt;

    private StockMarketHomeWidget() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> HomeWidgetKit.builder(WIDGET_ID)
                .displayName(() -> Component.translatable("widget.module_shop_stock.pulse"))
                .sizes(HomeWidget.Size.SMALL, HomeWidget.Size.MEDIUM)
                .defaultSize(HomeWidget.Size.SMALL)
                .order(55)
                .tooltip(StockMarketHomeWidget::buildTooltip)
                .openModuleOnClick(StockMarketClient.MODULE_ID)
                .menuActions(ctx -> List.of(
                        HomeWidget.MenuAction.of(
                                "open_market",
                                Component.translatable("widget.module_shop_stock.open"),
                                () -> ctx.openModule(StockMarketClient.MODULE_ID)),
                        HomeWidget.MenuAction.of(
                                "refresh_market",
                                Component.translatable("widget.module_shop_stock.refresh"),
                                StockMarketHomeWidget::forceRefresh)))
                .renderer(StockMarketHomeWidget::render)
                .register());
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        lastRequestAt = 0L;
        lastHeartbeatAt = 0L;
    }

    private static void forceRefresh() {
        lastRequestAt = System.currentTimeMillis();
        StockMarketState.requestSnapshot();
    }

    private static void ensureFresh() {
        long now = System.currentTimeMillis();
        if (!StockMarketState.hasSnapshot) {
            if (now - lastRequestAt > 15_000L) {
                lastRequestAt = now;
                StockMarketState.requestSnapshot();
            }
            return;
        }
        if (now - StockMarketState.lastSnapshotAt > 30_000L && now - lastRequestAt > 30_000L) {
            lastRequestAt = now;
            StockMarketState.requestSnapshot();
        } else if (now - lastHeartbeatAt > 45_000L) {
            lastHeartbeatAt = now;
            StockMarketState.heartbeat();
        }
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private static long indexBps() {
        long prev = StockMarketState.indexPrev;
        return prev <= 0L ? 0L : Math.round((StockMarketState.index - prev) * 10_000.0D / prev);
    }

    private static StockMarketState.Quote topMover() {
        StockMarketState.Quote best = null;
        long bestAbs = -1L;
        for (StockMarketState.Def def : StockMarketState.defs()) {
            if (!def.enabled) {
                continue;
            }
            StockMarketState.Quote q = StockMarketState.quote(def.symbol);
            if (q == null || q.price <= 0L) {
                continue;
            }
            long abs = Math.abs(q.changeBps());
            if (abs > bestAbs) {
                bestAbs = abs;
                best = q;
            }
        }
        return best;
    }

    private static int trendColor(long value) {
        return value > 0L ? ShopTheme.adaptiveAccent(ShopTheme.red())
                : value < 0L ? ShopTheme.adaptiveAccent(ShopTheme.green())
                : ShopTheme.text3();
    }

    private static int rawTrendColor(long value) {
        return value > 0L ? ShopTheme.red()
                : value < 0L ? ShopTheme.green()
                : ShopTheme.text3();
    }

    private static String signedPct(long bps) {
        String body = String.format(Locale.ROOT, "%.2f%%", Math.abs(bps) / 100.0D);
        return bps > 0L ? "+" + body : bps < 0L ? "−" + body : body;
    }

    private static String signedMoney(long value) {
        return value > 0L ? "+" + V2.money(value) : value < 0L ? "−" + V2.money(-value) : "0";
    }

    private static int sourceColor(PriceSource source) {
        if (source == null) {
            return ShopTheme.text3();
        }
        return switch (source) {
            case REAL_STOCK -> ShopTheme.accent();
            case REAL_CRYPTO -> CRYPTO_COLOR;
            case SIMULATED -> ShopTheme.text3();
        };
    }

    private static String sourceShortLabel(PriceSource source) {
        if (source == null) {
            return tr("gui.stock.v2.badge.sim");
        }
        return switch (source) {
            case REAL_STOCK -> tr("gui.stock.v2.badge.real_stock_short");
            case REAL_CRYPTO -> tr("gui.stock.v2.badge.real_crypto_short");
            case SIMULATED -> tr("gui.stock.v2.badge.sim");
        };
    }

    private static int feedColor(FeedStatus status) {
        if (status == null) {
            return ShopTheme.text3();
        }
        return switch (status) {
            case LIVE -> LIVE_GREEN;
            case STALE_PAUSED -> STALE_AMBER;
            case MARKET_CLOSED, SIMULATED -> ShopTheme.text3();
        };
    }

    private static void drawHealthDot(Canvas c, int color, boolean pulse, float cx, float cy) {
        if (pulse) {
            float wave = 0.5F + 0.5F * (float) Math.sin((System.currentTimeMillis() % 2400L) / 2400.0D * Math.PI * 2.0D);
            float haloR = 2.0F + 1.0F * wave;
            Draw.fill(c, cx - haloR, cy - haloR, haloR * 2.0F, haloR * 2.0F, haloR,
                    Draw.alpha(color, 0.14F + 0.16F * (1.0F - wave)));
        }
        float r = 1.55F;
        Draw.fill(c, cx - r, cy - r, r * 2.0F, r * 2.0F, r, color);
    }

    private static Component buildTooltip(HomeWidget.Context ctx) {
        if (!StockMarketState.hasSnapshot) {
            return Component.translatable("widget.module_shop_stock.loading");
        }
        long mv = StockMarketState.marketValue();
        StockMarketState.Quote mover = topMover();
        int realCount = StockMarketState.realFeedCount();
        String realSuffix = realCount > 0
                ? " · " + tr("widget.module_shop_stock.real_live", StockMarketState.realFeedLiveCount(), realCount)
                : "";
        if (mv > 0L) {
            String base = tr("widget.module_shop_stock.tip_portfolio",
                    V2.money(StockMarketState.index),
                    signedPct(indexBps()),
                    V2.money(mv),
                    signedMoney(StockMarketState.profit()));
            return Component.literal(base + realSuffix);
        }
        if (mover != null) {
            StockMarketState.Def def = StockMarketState.def(mover.symbol);
            String label = def != null ? def.label() : mover.symbol;
            String base = tr("widget.module_shop_stock.tip_mover",
                    V2.money(StockMarketState.index),
                    signedPct(indexBps()),
                    label,
                    signedPct(mover.changeBps()));
            return Component.literal(base + realSuffix);
        }
        return Component.literal(tr("widget.module_shop_stock.pulse.hint") + realSuffix);
    }

    private static void render(Canvas c, HomeWidget.Context ctx) {
        ensureFresh();

        float ix = ctx.x() + ctx.pad();
        float iw = Math.max(24.0F, ctx.w() - ctx.pad() * 2.0F);
        float bottom = ctx.y() + ctx.h() - ctx.pad();

        if (!StockMarketState.hasSnapshot) {
            float top = HomeWidgetKit.header(c, ctx,
                    tr("widget.module_shop_stock.pulse"),
                    tr("widget.module_shop_stock.syncing"),
                    ShopTheme.text3());
            float mid = (top + bottom) * 0.5F;
            V2.bold(c, "—", 13.0F, ShopTheme.text(), ix, mid - 2.0F, iw, Text.Align.LEFT);
            V2.text(c, tr("widget.module_shop_stock.loading"), V2.FS_XS, ShopTheme.text3(),
                    ix, bottom - 3.0F, iw, Text.Align.LEFT);
            return;
        }

        boolean live = StockMarketState.enabled && StockMarketState.session;
        int realCount = StockMarketState.realFeedCount();
        int realLive = StockMarketState.realFeedLiveCount();
        boolean hasRealLive = StockMarketState.enabled && realLive > 0;
        long idxBps = indexBps();
        long mv = StockMarketState.marketValue();
        long pnl = StockMarketState.profit();
        StockMarketState.Quote mover = topMover();

        if (ctx.size() == HomeWidget.Size.SMALL) {
            String badge = live ? signedPct(idxBps)
                    : hasRealLive ? tr("gui.stock.v2.feed.live_24h") : tr("gui.stock.v2.tag.closed");
            int badgeColor = live ? rawTrendColor(idxBps) : hasRealLive ? LIVE_GREEN : ShopTheme.gold();
            float top = HomeWidgetKit.header(c, ctx, tr("widget.module_shop_stock.pulse"), badge, badgeColor);

            float mid = top + (bottom - top) * 0.46F;
            if (mv > 0L) {
                V2.text(c, tr("widget.module_shop_stock.holdings"), V2.FS_XS, ShopTheme.text3(),
                        ix, top + 6.0F, iw, Text.Align.LEFT);
                V2.bold(c, V2.money(mv), 12.0F, ShopTheme.text(), ix, mid, iw, Text.Align.LEFT);
                V2.medium(c, signedMoney(pnl), V2.FS_S, trendColor(pnl), ix, bottom - 4.0F, iw, Text.Align.LEFT);
            } else {
                V2.text(c, tr("widget.module_shop_stock.index_label"), V2.FS_XS, ShopTheme.text3(),
                        ix, top + 6.0F, iw, Text.Align.LEFT);
                V2.bold(c, V2.money(StockMarketState.index), 12.0F, ShopTheme.text(), ix, mid, iw, Text.Align.LEFT);
                if (mover != null) {
                    StockMarketState.Def mDef = StockMarketState.def(mover.symbol);
                    float lx = ix;
                    float lw = iw;
                    if (mDef != null && mDef.isRealFeed()) {
                        drawHealthDot(c, feedColor(mover.feedStatus),
                                mover.feedStatus == FeedStatus.LIVE || mover.feedStatus == FeedStatus.STALE_PAUSED,
                                lx + 2.0F, bottom - 4.0F);
                        lx += 6.0F;
                        lw = Math.max(12.0F, lw - 6.0F);
                    }
                    String line = mover.symbol + " " + signedPct(mover.changeBps());
                    V2.medium(c, line, V2.FS_S, trendColor(mover.changeBps()), lx, bottom - 4.0F, lw, Text.Align.LEFT);
                } else {
                    V2.text(c, tr("widget.module_shop_stock.pulse.hint"), V2.FS_XS, ShopTheme.text3(),
                            ix, bottom - 4.0F, iw, Text.Align.LEFT);
                }
            }
            return;
        }

        // MEDIUM (2x1): 左栏指数 + 右栏持仓 / 领涨领跌
        String statusText = live ? tr("gui.stock.v2.tag.trading")
                : hasRealLive ? tr("gui.stock.v2.feed.live_24h") : tr("gui.stock.v2.tag.closed");
        int statusColor = live ? ShopTheme.accent() : hasRealLive ? LIVE_GREEN : ShopTheme.gold();
        float top = HomeWidgetKit.header(c, ctx, tr("widget.module_shop_stock.pulse"), statusText, statusColor);

        float bodyH = Math.max(24.0F, bottom - top - 11.0F);
        float midY = top + bodyH * 0.50F;
        float colGap = 10.0F;
        float colW = Math.max(30.0F, (iw - colGap) * 0.5F);
        float rightX = ix + colW + colGap;

        // 左栏：市场指数
        float iconOff = 0.0F;
        if (ctx.items() != null && colW >= 68.0F) {
            iconOff = HomeWidgetKit.iconBox(c, ctx.items(), new ItemStack(Items.GOLD_INGOT), ix, midY,
                    rawTrendColor(idxBps));
        }
        float leftTextX = ix + iconOff;
        float leftTextW = Math.max(20.0F, colW - iconOff);
        V2.text(c, tr("widget.module_shop_stock.index_label"), V2.FS_XS, ShopTheme.text3(),
                leftTextX, midY - 9.0F, leftTextW, Text.Align.LEFT);
        V2.bold(c, V2.money(StockMarketState.index), 11.5F, ShopTheme.text(),
                leftTextX, midY + 1.5F, leftTextW, Text.Align.LEFT);
        V2.medium(c, signedPct(idxBps), V2.FS_S, trendColor(idxBps),
                leftTextX, midY + 11.5F, leftTextW, Text.Align.LEFT);

        // 轻分隔竖线
        Draw.line(c, ix + colW + colGap * 0.5F, top + 3.0F, ix + colW + colGap * 0.5F, top + bodyH - 2.0F,
                0.6F, Draw.alpha(ShopTheme.borderDim(), 0.72F));

        // 右栏：有持仓显示持仓净值与盈亏，无持仓显示领涨/领跌龙头（含实盘来源与状态徽章）
        if (mv > 0L) {
            V2.text(c, tr("widget.module_shop_stock.holdings"), V2.FS_XS, ShopTheme.text3(),
                    rightX, midY - 9.0F, colW, Text.Align.LEFT);
            V2.bold(c, V2.money(mv), 11.5F, ShopTheme.text(),
                    rightX, midY + 1.5F, colW, Text.Align.LEFT);
            V2.medium(c, signedMoney(pnl), V2.FS_S, trendColor(pnl),
                    rightX, midY + 11.5F, colW, Text.Align.LEFT);
        } else if (mover != null) {
            StockMarketState.Def def = StockMarketState.def(mover.symbol);
            long mbps = mover.changeBps();
            String cap = tr(mbps >= 0L ? "widget.module_shop_stock.top_gainer" : "widget.module_shop_stock.top_loser");
            float capW = V2.text(c, cap, V2.FS_XS, ShopTheme.text3(), rightX, midY - 9.0F, colW, Text.Align.LEFT);
            if (def != null) {
                String src = sourceShortLabel(def.priceSource);
                float tagW = V2.tagWidth(src);
                if (capW + 4.0F + tagW <= colW) {
                    float tx = rightX + colW - tagW + 3.0F;
                    V2.tag(c, src, sourceColor(def.priceSource), tx, midY - 9.0F);
                    if (def.isRealFeed() && capW + 10.0F + tagW <= colW) {
                        drawHealthDot(c, feedColor(mover.feedStatus),
                                mover.feedStatus == FeedStatus.LIVE || mover.feedStatus == FeedStatus.STALE_PAUSED,
                                tx - 4.0F, midY - 9.0F);
                    }
                }
            }
            V2.semibold(c, def != null ? def.label() : mover.symbol, V2.FS, ShopTheme.text(),
                    rightX, midY + 1.5F, colW, Text.Align.LEFT);
            V2.medium(c, mover.symbol + "  " + signedPct(mbps), V2.FS_S, trendColor(mbps),
                    rightX, midY + 11.5F, colW, Text.Align.LEFT);
        } else {
            V2.text(c, tr("widget.module_shop_stock.pulse.hint"), V2.FS_XS, ShopTheme.text3(),
                    rightX, midY, colW, Text.Align.LEFT);
        }

        // 底行摘要 + 实盘在线指示
        float footY = bottom - 2.0F;
        float footLeftW = iw;
        if (realCount > 0) {
            String liveStr = tr("widget.module_shop_stock.real_live", realLive, realCount);
            float liveW = V2.width(liveStr, V2.FS_XS, ShopTheme.medium()) + 7.5F;
            if (liveW < iw * 0.48F) {
                int dotColor = !StockMarketState.realFeedEnabled ? ShopTheme.text3()
                        : realLive > 0 ? LIVE_GREEN : STALE_AMBER;
                drawHealthDot(c, dotColor, StockMarketState.realFeedEnabled && realLive > 0,
                        ix + iw - liveW + 2.0F, footY);
                V2.medium(c, liveStr, V2.FS_XS, ShopTheme.adaptiveAccent(dotColor),
                        ix + iw - liveW + 6.0F, footY, liveW - 5.0F, Text.Align.LEFT);
                footLeftW = Math.max(20.0F, iw - liveW - 6.0F);
            }
        }
        if (mv > 0L && mover != null) {
            StockMarketState.Def def = StockMarketState.def(mover.symbol);
            String label = def != null ? def.label() : mover.symbol;
            String foot = tr("widget.module_shop_stock.mover_line", label, signedPct(mover.changeBps()));
            V2.text(c, foot, V2.FS_XS, ShopTheme.text3(), ix, footY, footLeftW, Text.Align.LEFT);
        } else {
            V2.text(c, tr("widget.module_shop_stock.pulse.hint"), V2.FS_XS, ShopTheme.text3(),
                    ix, footY, footLeftW, Text.Align.LEFT);
        }
    }
}
