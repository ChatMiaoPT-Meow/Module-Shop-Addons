package cn.autoforged.module_shop_stock.client.view;

import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop_stock.client.StockMarketState;
import cn.autoforged.module_shop_stock.market.FeedStatus;
import cn.autoforged.module_shop_stock.market.PriceMath;
import cn.autoforged.module_shop_stock.market.PriceSource;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;

/** 股市各视图共用的小工具：语言、涨跌色、来源与实盘状态徽章、可点击区登记与按钮。 */
final class Ui {
    /** 区块链加密主题强调色（紫罗兰，与股市蓝/涨红/跌绿/告警琥珀清晰区分）。 */
    static final int CRYPTO_COLOR = 0xFF8B5CF6;
    /** 实盘实时健康状态灯绿（鲜明翡翠绿，配合胶囊与呼吸光晕）。 */
    static final int LIVE_GREEN = 0xFF10B981;
    /** 实盘重连暂停警告琥珀色。 */
    static final int STALE_AMBER = 0xFFF59E0B;

    private Ui() {
    }

    /** 本帧登记的可点击区（按 id 命中）。每帧开头 clear，绘制时 add。 */
    static final class Hits {
        private final List<float[]> rects = new ArrayList<>();
        private final List<String> ids = new ArrayList<>();

        void clear() {
            this.rects.clear();
            this.ids.clear();
        }

        void add(float x, float y, float w, float h, String id) {
            this.rects.add(new float[]{x, y, w, h});
            this.ids.add(id);
        }

        /** 后登记的优先（叠在上层）。 */
        String at(double mx, double my) {
            for (int i = this.rects.size() - 1; i >= 0; i--) {
                float[] r = this.rects.get(i);
                if (mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]) {
                    return this.ids.get(i);
                }
            }
            return null;
        }
    }

    static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    static boolean in(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    static int accent(int color) {
        return ShopTheme.adaptiveAccent(color);
    }

    /** 亮色高饱和背景用深墨字，暗/饱和色背景用纯白字（WCAG 对比度自适应）。 */
    static int contrastOn(int bg) {
        int r = (bg >>> 16) & 0xFF;
        int g = (bg >>> 8) & 0xFF;
        int b = bg & 0xFF;
        return (r * 299 + g * 587 + b * 114) > 165_000 ? 0xFF111827 : 0xFFFFFFFF;
    }

    /** 中国习惯：涨红跌绿，平灰（经 WCAG AA 双端自适应）。 */
    static int trend(long v) {
        return v > 0L ? ShopTheme.adaptiveAccent(ShopTheme.red())
                : v < 0L ? ShopTheme.adaptiveAccent(ShopTheme.green())
                : ShopTheme.text3();
    }

    static String signed(long v) {
        return v > 0L ? "+" + V2.money(v) : v < 0L ? "−" + V2.money(-v) : "0";
    }

    /** 定点价格格式化（priceMicro / 10_000）：>=1000 -> 46,902.50，>=1 -> 57.47，<1 -> 0.3245。 */
    static String price(long priceMicro) {
        return priceMicro <= 0L ? "—" : PriceMath.formatPrice(priceMicro);
    }

    /** 带正负号的定点价差格式化（priceMicro）。 */
    static String signedPrice(long deltaMicro) {
        if (deltaMicro > 0L) {
            return "+" + PriceMath.formatPrice(deltaMicro);
        }
        if (deltaMicro < 0L) {
            return "−" + PriceMath.formatPrice(-deltaMicro);
        }
        return "0";
    }

    /** 碎股数量格式化（qtyMicro / 10_000，去尾随零：0.0025 / 0.5 / 2 / 100）。 */
    static String qty(long qtyMicro) {
        return PriceMath.formatQty(qtyMicro);
    }

    /** 真实市场成交量紧凑本地化格式（中文 12.5万 / 3.8亿，英文 125K / 3.8M，0 -> —）。 */
    static String marketVolume(long vol) {
        return StockMarketState.formatVolume(vol);
    }

    /** 五档盘口挂单深度（qtyMicro 紧凑格式）。 */
    static String bookQty(long qtyMicro) {
        if (qtyMicro <= 0L) {
            return "0";
        }
        double shares = PriceMath.qtyToDouble(qtyMicro);
        if (shares >= 1_000_000.0D) {
            return String.format(Locale.ROOT, "%.1fM", shares / 1_000_000.0D);
        }
        if (shares >= 100_000.0D) {
            return String.format(Locale.ROOT, "%.0fk", shares / 1_000.0D);
        }
        if (shares >= 1_000.0D) {
            return String.format(Locale.ROOT, "%.1fk", shares / 1_000.0D);
        }
        return PriceMath.formatQty(qtyMicro);
    }

    static String pct(long bps) {
        String body = String.format(java.util.Locale.ROOT, "%.2f%%", Math.abs(bps) / 100.0D);
        return bps > 0L ? "+" + body : bps < 0L ? "−" + body : body;
    }

    /** V2 按钮 + 登记命中区。 */
    static void button(Canvas c, Hits hits, String id, String label, V2.Btn kind, float x, float y, float w, float h,
            float mx, float my) {
        boolean over = kind != V2.Btn.DISABLED && in(mx, my, x, y, w, h);
        V2.button(c, label, kind, x, y, w, h, over ? 1.0F : 0.0F);
        if (kind != V2.Btn.DISABLED) {
            hits.add(x, y, w, h, id);
        }
    }

    /** 买卖方向全胶囊按钮：实心 / 描边，红（多头方向）或绿（空头方向），灰为不可用；不可用时悬停显示明确原因提示。 */
    static void tradeButton(Canvas c, Hits hits, String id, String label, int color, boolean filled, boolean enabled,
            float x, float y, float w, float h, float mx, float my) {
        tradeButton(c, null, hits, id, label, color, filled, enabled, null, x, y, w, h, mx, my);
    }

    static void tradeButton(Canvas c, AddonPageHost host, Hits hits, String id, String label, int color,
            boolean filled, boolean enabled, String disabledTip, float x, float y, float w, float h,
            float mx, float my) {
        if (!enabled) {
            V2.button(c, label, V2.Btn.DISABLED, x, y, w, h, 0.0F);
            if (host != null && disabledTip != null && !disabledTip.isEmpty() && in(mx, my, x, y, w, h)) {
                host.textTooltip(Component.literal(disabledTip));
            }
            return;
        }
        float hv = in(mx, my, x, y, w, h) ? 1.0F : 0.0F;
        float r = h * 0.5F;
        if (filled) {
            int bg = Draw.alpha(color, 0.86F + 0.14F * hv);
            Draw.fill(c, x, y, w, h, r, bg);
            V2.semibold(c, label, V2.FS, contrastOn(color), x, y + h * 0.5F, w, Text.Align.CENTER);
        } else {
            int fg = ShopTheme.adaptiveAccent(color);
            Draw.fill(c, x, y, w, h, r, Draw.alpha(color, (ShopTheme.dark() ? 0.12F : 0.07F) + 0.14F * hv));
            Draw.stroke(c, x, y, w, h, r, 0.75F, Draw.alpha(fg, 0.58F + 0.36F * hv));
            V2.semibold(c, label, V2.FS, fg, x, y + h * 0.5F, w, Text.Align.CENTER);
        }
        hits.add(x, y, w, h, id);
    }

    // ------------------------------------------------------------------ 液态玻璃来源与实时健康徽章

    static String sourceLabel(PriceSource source, boolean compact) {
        if (source == null) {
            source = PriceSource.SIMULATED;
        }
        return switch (source) {
            case REAL_STOCK -> tr(compact ? "gui.stock.v2.badge.real_stock_short" : "gui.stock.v2.badge.real_stock");
            case REAL_CRYPTO -> tr(compact ? "gui.stock.v2.badge.real_crypto_short" : "gui.stock.v2.badge.real_crypto");
            case SIMULATED -> tr("gui.stock.v2.badge.sim");
        };
    }

    static int sourceColor(PriceSource source) {
        if (source == null) {
            return ShopTheme.text3();
        }
        return switch (source) {
            case REAL_STOCK -> ShopTheme.accent();
            case REAL_CRYPTO -> CRYPTO_COLOR;
            case SIMULATED -> ShopTheme.text3();
        };
    }

    static float sourceTag(Canvas c, PriceSource source, boolean compact, float x, float cy) {
        return V2.tag(c, sourceLabel(source, compact), sourceColor(source), x, cy);
    }

    static float sourceTagWidth(PriceSource source, boolean compact) {
        return V2.tagWidth(sourceLabel(source, compact));
    }

    static int feedColor(FeedStatus status) {
        if (status == null) {
            return ShopTheme.text3();
        }
        return switch (status) {
            case LIVE -> LIVE_GREEN;
            case STALE_PAUSED -> STALE_AMBER;
            case MARKET_CLOSED, SIMULATED -> ShopTheme.text3();
        };
    }

    static String feedLabel(FeedStatus status, boolean compact) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case LIVE -> tr("gui.stock.v2.feed.live");
            case MARKET_CLOSED -> tr("gui.stock.v2.feed.closed");
            case STALE_PAUSED -> tr(compact ? "gui.stock.v2.feed.stale_short" : "gui.stock.v2.feed.stale_paused");
            case SIMULATED -> tr("gui.stock.v2.badge.sim");
        };
    }

    /** 绘制单个小状态圆点（LIVE / STALE_PAUSED 带克制呼吸光晕）。 */
    static void healthDot(Canvas c, int color, boolean pulse, float cx, float cy) {
        if (pulse) {
            float wave = 0.5F + 0.5F * (float) Math.sin((System.currentTimeMillis() % 2400L) / 2400.0D * Math.PI * 2.0D);
            float haloR = 2.1F + 1.1F * wave;
            Draw.fill(c, cx - haloR, cy - haloR, haloR * 2.0F, haloR * 2.0F, haloR,
                    Draw.alpha(color, 0.14F + 0.16F * (1.0F - wave)));
        }
        float r = 1.65F;
        Draw.fill(c, cx - r, cy - r, r * 2.0F, r * 2.0F, r, color);
    }

    /** 带状态指示点的液态玻璃胶囊徽章，返回占用宽度（含 3u 右间距）。 */
    static float statusPill(Canvas c, String label, int color, boolean pulse, float x, float cy) {
        float textW = V2.width(label, V2.FS_XS, ShopTheme.medium());
        float w = textW + 14.5F;
        int bg = ShopTheme.dark()
                ? Draw.alpha(color, 0.20F)
                : Draw.alpha(Draw.lerp(0xFFFFFFFF, color, 0.14F), 0.80F);
        Draw.fill(c, x, cy - 4.75F, w, 9.5F, 4.75F, bg);
        healthDot(c, color, pulse, x + 5.0F, cy);
        V2.medium(c, label, V2.FS_XS, ShopTheme.adaptiveAccent(color), x + 9.0F, cy, textW + 2.0F, Text.Align.LEFT);
        return w + 3.0F;
    }

    static float statusPillWidth(String label) {
        return V2.width(label, V2.FS_XS, ShopTheme.medium()) + 17.5F;
    }

    static float feedStatusPill(Canvas c, FeedStatus status, boolean compact, float x, float cy) {
        boolean pulse = status == FeedStatus.LIVE || status == FeedStatus.STALE_PAUSED;
        return statusPill(c, feedLabel(status, compact), feedColor(status), pulse, x, cy);
    }

    static float feedStatusPillWidth(FeedStatus status, boolean compact) {
        return statusPillWidth(feedLabel(status, compact));
    }

    /** 舞台内嵌套分段器（纯半透明胶囊轨道，避免玻璃叠玻璃）。 */
    static float[][] segmentedNested(Canvas c, String[] labels, int selected, float x, float y, float mx, float my) {
        float[][] out = new float[labels.length][2];
        float inset = 1.5F;
        float total = inset * 2.0F;
        float[] ws = new float[labels.length];
        for (int i = 0; i < labels.length; i++) {
            ws[i] = V2.width(labels[i], V2.FS_S, i == selected ? ShopTheme.semibold() : ShopTheme.regular()) + 14.0F;
            total += ws[i];
        }
        float trackR = V2.CTRL * 0.5F;
        float thumbH = V2.CTRL - inset * 2.0F;
        float thumbR = thumbH * 0.5F;
        Draw.fill(c, x, y, total, V2.CTRL, trackR, ShopTheme.dark() ? 0x16FFFFFF : 0x120E1E38);
        float ox = x + inset;
        for (int i = 0; i < labels.length; i++) {
            boolean over = in(mx, my, ox, y, ws[i], V2.CTRL);
            if (i == selected) {
                Draw.fill(c, ox, y + inset, ws[i], thumbH, thumbR, ShopTheme.dark() ? 0x2CFFFFFF : 0xECFFFFFF);
                V2.semibold(c, labels[i], V2.FS_S, ShopTheme.text(), ox, y + V2.CTRL * 0.5F, ws[i], Text.Align.CENTER);
            } else {
                if (over) {
                    Draw.fill(c, ox, y + inset, ws[i], thumbH, thumbR,
                            Draw.alpha(ShopTheme.dark() ? 0xFFFFFFFF : 0xFF0E1E38, ShopTheme.dark() ? 0.12F : 0.08F));
                }
                V2.text(c, labels[i], V2.FS_S, over ? ShopTheme.text() : ShopTheme.text2(),
                        ox, y + V2.CTRL * 0.5F, ws[i], Text.Align.CENTER);
            }
            out[i][0] = ox;
            out[i][1] = ws[i];
            ox += ws[i];
        }
        return out;
    }

    /** 紧凑可点击胶囊芯片（用于预设一键填充等）。返回占用宽度（含 4u 右间距）。 */
    static float presetChip(Canvas c, Hits hits, String id, String label, int color, float x, float y, float h,
            float mx, float my) {
        float w = V2.width(label, V2.FS_XS, ShopTheme.medium()) + 10.0F;
        boolean over = in(mx, my, x, y, w, h);
        float r = h * 0.5F;
        int bg = ShopTheme.dark()
                ? Draw.alpha(color, over ? 0.30F : 0.18F)
                : Draw.alpha(Draw.lerp(0xFFFFFFFF, color, over ? 0.22F : 0.12F), over ? 0.92F : 0.78F);
        Draw.fill(c, x, y, w, h, r, bg);
        Draw.stroke(c, x, y, w, h, r, 0.55F, Draw.alpha(ShopTheme.adaptiveAccent(color), over ? 0.65F : 0.28F));
        V2.medium(c, label, V2.FS_XS, ShopTheme.adaptiveAccent(color), x, y + h * 0.5F, w, Text.Align.CENTER);
        hits.add(x, y, w, h, id);
        return w + 4.0F;
    }

    static float presetChipWidth(String label) {
        return V2.width(label, V2.FS_XS, ShopTheme.medium()) + 10.0F;
    }

    /** 工具条分段器命中：返回命中的段序号，没命中 -1。 */
    static int segHit(float[][] segs, float y, double mx, double my) {
        if (my < y || my >= y + V2.CTRL) {
            return -1;
        }
        for (int i = 0; i < segs.length; i++) {
            if (mx >= segs[i][0] && mx < segs[i][0] + segs[i][1]) {
                return i;
            }
        }
        return -1;
    }

    /** 小标题行：左 FS_XS 灰字。 */
    static void caption(Canvas c, String s, float x, float cy, float w) {
        V2.section(c, s, x, cy, w);
    }

    /** Tier 4 舞台内轻卡片（zero glass-on-glass，R=STAGE_CARD_R=6u）。 */
    static void card(Canvas c, float x, float y, float w, float h) {
        ShopTheme.stageCard(c, x, y, w, h, ShopTheme.STAGE_CARD_R, 0.0F);
    }

    /** Tier 4 舞台内轻卡片（带悬停反馈，R=STAGE_CARD_R=6u）。 */
    static void card(Canvas c, float x, float y, float w, float h, float hover) {
        ShopTheme.stageCard(c, x, y, w, h, ShopTheme.STAGE_CARD_R, hover);
    }
}
