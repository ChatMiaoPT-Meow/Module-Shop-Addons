package cn.autoforged.module_shop_redpacket.client;

import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.SkiaFrame;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.ListTable;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop.client.ui.widget.Motion;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.humbleui.skija.Canvas;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;

/**
 * 红包详情弹窗（Apple WWDC25 Tier 5 {@link ShopTheme#dialogPanel}，点聊天栏「详情」或页面右栏小卡打开）。
 *
 * <p>严格遵守液态玻璃五层级与 8u 同心圆角规范：背景仅铺克制暗幕 {@code 0x7A080C16}，弹窗容器 R=12u，
 * 内部区块统一使用 {@link ShopTheme#stageCard}（R=6u，零玻璃叠玻璃、零装饰性边缘横条），底栏使用
 * {@link V2#footInStage}。AtomLib 不可用时回退至 {@link RedPacketDetailScreen}。
 */
public class RedPacketDetailAtomScreen extends Screen {
    private static final float PW = 568.0F;
    private static final float PH = 346.0F;
    private static final float HEAD_H = 32.0F;
    private static final float DIALOG_PAD = 10.0F;
    private static final int SCRIM = 0x7A080C16;
    private static final int RED_A = 0xFFE0434D;
    private static final int RED_B = 0xFFF08A3C;
    private static final int SEAL = 0xFFFFC94A;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    /** 表格实例放 static：弹窗关了再开（或回包刷新）时滚动位置不丢。 */
    private static final ListTable TABLE = new ListTable();

    private record Row(String name, long amount, long time, boolean me, boolean best) {
    }

    private final Screen parent;
    private CompoundTag data;
    private final List<Row> rows = new ArrayList<>();
    private final Motion.Clock clock = new Motion.Clock();
    private float openT;
    private long copiedAt;

    // 本帧几何（画布单位）：render 算、输入共用
    private float s = 1.0F;
    private float vw;
    private float vh;
    private float px;
    private float py;
    private float pw;
    private float ph;
    private float[] closeRect;
    private float[] copyRect;

    public RedPacketDetailAtomScreen(CompoundTag data, Screen parent) {
        super(Component.translatable("gui.module_shop_redpacket.detail_title"));
        this.parent = parent;
        replace(data);
    }

    void replace(CompoundTag data) {
        this.data = data;
        this.rows.clear();
        ListTag list = data.getListOrEmpty("claims");
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompoundOrEmpty(i);
            this.rows.add(new Row(c.getStringOr("name", ""), c.getLongOr("amount", 0L), c.getLongOr("time", 0L),
                    c.getBooleanOr("me", false), c.getBooleanOr("best", false)));
        }
        TABLE.scrollToTop();
    }

    // ------------------------------------------------------------------ 几何

    /** 缩放：窗口宽 / 800（至少 1），面板不超出窗口；面板尺寸与位置取整。 */
    private void metrics() {
        var win = Minecraft.getInstance().getWindow();
        float fw = win.getWidth();
        float fh = win.getHeight();
        this.s = Math.max(1.0F, (float) Math.floor(Math.min(fw / 800.0F, fh * 0.94F / PH) * 4.0F) / 4.0F);
        this.vw = fw / this.s;
        this.vh = fh / this.s;
        this.pw = Math.min(PW, this.vw * 0.96F);
        this.ph = Math.min(PH, this.vh * 0.94F);
        this.px = (float) Math.floor((this.vw - this.pw) / 2.0F);
        this.py = (float) Math.floor((this.vh - this.ph) / 2.0F);
    }

    /** GUI 坐标 → 画布单位。 */
    private float toUnits(double gui) {
        return (float) (gui * Minecraft.getInstance().getWindow().getGuiScale() / this.s);
    }

    private float leftW() {
        float innerW = this.pw - ShopTheme.STAGE_PAD * 2.0F;
        return Math.max(194.0F, Math.min(252.0F, (innerW - ShopTheme.STAGE_PAD) * 0.43F));
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private static boolean in(float[] r, float x, float y) {
        return r != null && x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3];
    }

    // ------------------------------------------------------------------ 绘制

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // 由 Skija 通道统一绘制克制暗幕，避免原版双重压暗与模糊掩盖液态玻璃折射。
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        float dt = this.clock.tick();
        this.openT = Motion.approach(this.openT, 1.0F, dt, 90.0F);
        metrics();
        float mx = toUnits(mouseX);
        float my = toUnits(mouseY);
        SkiaFrame.drawScaled(g, this.s, canvas -> paint(canvas, mx, my, dt));
    }

    private void paint(Canvas c, float mx, float my, float dt) {
        float x = this.px;
        float y = this.py;
        String currency = this.data.getStringOr("currency", "");
        long total = this.data.getLongOr("total", 0L);
        int count = this.data.getIntOr("count", 0);
        RedPacketView.Status status = RedPacketView.status(this.data);
        long claimed = RedPacketView.claimed(this.data);

        // 克制暗幕 + Tier 5 强隔离液态玻璃弹窗（R = 12u）
        Draw.fill(c, 0.0F, 0.0F, this.vw, this.vh, 0.0F, SCRIM);
        ShopTheme.dialogPanel(c, x, y, this.pw, this.ph);

        drawHeader(c, mx, my, status);

        // 底栏胶囊（高 12u，底距与左右距均为 STAGE_PAD = 6u，与 R = 12u 弹窗严格同心）
        float footY = y + this.ph - 18.0F;
        float bodyTop = y + HEAD_H + ShopTheme.STAGE_PAD;
        float bodyH = Math.max(40.0F, footY - ShopTheme.STAGE_PAD - bodyTop);
        float innerX = x + ShopTheme.STAGE_PAD;
        float innerW = Math.max(40.0F, this.pw - ShopTheme.STAGE_PAD * 2.0F);
        float lw = leftW();
        float rightX = innerX + lw + ShopTheme.STAGE_PAD;
        float rw = Math.max(40.0F, innerW - lw - ShopTheme.STAGE_PAD);

        drawLeft(c, innerX, bodyTop, lw, bodyH, currency, total, count, status, claimed);
        drawTable(c, mx, my, dt, rightX, bodyTop, rw, bodyH, total, count, claimed);

        V2.footInStage(c, x, footY, this.pw,
                tr("gui.module_shop_redpacket.detail_foot_share"),
                tr("gui.module_shop_redpacket.detail_foot_best"));
    }

    private void drawHeader(Canvas c, float mx, float my, RedPacketView.Status status) {
        float x = this.px;
        float cy = this.py + HEAD_H * 0.5F;
        Draw.hairline(c, x + DIALOG_PAD, this.py + HEAD_H - 0.5F,
                Math.max(20.0F, this.pw - DIALOG_PAD * 2.0F), Draw.alpha(ShopTheme.borderDim(), 0.55F));

        float tx = x + DIALOG_PAD;
        tx += V2.bold(c, tr("gui.module_shop_redpacket.detail_title"), V2.FS_T, ShopTheme.text(), tx, cy, 90.0F,
                Text.Align.LEFT) + 8.0F;
        int stColor = status == RedPacketView.Status.ACTIVE ? ShopTheme.gold()
                : status == RedPacketView.Status.DONE ? ShopTheme.green() : ShopTheme.text3();
        tx += V2.tag(c, RedPacketView.statusName(status), stColor, tx, cy);
        boolean lucky = this.data.getBooleanOr("lucky", false);
        tx += V2.tag(c, RedPacketView.modeName(this.data), lucky ? RED_A : ShopTheme.accent(), tx, cy);
        if (this.data.getBooleanOr("hasPassword", false)) {
            V2.tag(c, tr("gui.module_shop_redpacket.tag_password"), ShopTheme.gold(), tx, cy);
        }

        float right = x + this.pw - DIALOG_PAD;
        this.closeRect = new float[]{right - V2.CTRL, cy - V2.CTRL * 0.5F, V2.CTRL, V2.CTRL};
        V2.iconButton(c, V2.Icon.CLOSE, this.closeRect[0], this.closeRect[1],
                in(this.closeRect, mx, my) ? 1.0F : 0.0F, false);

        right = this.closeRect[0] - ShopTheme.CTRL_GAP;
        boolean recentlyCopied = System.currentTimeMillis() - this.copiedAt < 1800L;
        String copy = tr(recentlyCopied ? "gui.module_shop_redpacket.copied" : "gui.module_shop_redpacket.copy_id");
        float cw = V2.buttonWidth(copy);
        this.copyRect = new float[]{right - cw, cy - V2.CTRL * 0.5F, cw, V2.CTRL};
        V2.button(c, copy, recentlyCopied ? V2.Btn.PRIMARY : V2.Btn.NORMAL,
                this.copyRect[0], this.copyRect[1], cw, V2.CTRL,
                in(this.copyRect, mx, my) ? 1.0F : 0.0F);

        right = this.copyRect[0] - ShopTheme.GAP;
        String id = "#" + this.data.getStringOr("id", "");
        float iw = V2.width(id, V2.FS_S, ShopTheme.semibold());
        V2.semibold(c, id, V2.FS_S, ShopTheme.text(), right - iw, cy, iw + 2.0F, Text.Align.LEFT);
        String lab = tr("gui.module_shop_redpacket.id_label");
        float lwid = V2.width(lab, V2.FS_XS, ShopTheme.regular());
        V2.text(c, lab, V2.FS_XS, ShopTheme.text3(), right - iw - 4.0F - lwid, cy, lwid + 2.0F, Text.Align.LEFT);
    }

    // ---- 左栏

    private void drawLeft(Canvas c, float x, float y, float w, float h, String currency, long total, int count,
            RedPacketView.Status status, long claimed) {
        float bottom = y + h;
        float r = ShopTheme.STAGE_CARD_R;
        boolean dark = ShopTheme.dark();

        // 信封头（轻柔暖红渐变玻璃内卡，零不透明底板）
        float heroH = 56.0F;
        int savedHero = c.save();
        Draw.clipRounded(c, x, y, w, heroH, r);
        Draw.gradientD(c, x, y, w, heroH, r,
                Draw.alpha(RED_A, dark ? 0.24F : 0.14F),
                Draw.alpha(RED_B, dark ? 0.10F : 0.06F));
        // 信封矢量图标
        float ax = x + 9.0F;
        float ay = y + 8.0F;
        Draw.gradientV(c, ax, ay, 22.0F, 22.0F, 5.0F, RED_A, RED_B);
        Draw.fill(c, ax + 3.0F, ay + 9.6F, 16.0F, 0.9F, 0.45F, Draw.alpha(0xFFFFFFFF, 0.34F));
        Draw.fill(c, ax + 7.5F, ay + 11.8F, 7.0F, 7.0F, 3.5F, SEAL);

        float tx = ax + 22.0F + 8.0F;
        V2.bold(c, RedPacketView.greeting(this.data), V2.FS + 1.5F, ShopTheme.text(), tx, y + 14.5F,
                Math.max(20.0F, x + w - tx - 8.0F), Text.Align.LEFT);
        V2.text(c, tr("gui.module_shop_redpacket.detail_from", this.data.getStringOr("sender", "")), V2.FS_S,
                ShopTheme.text2(), tx, y + 26.5F, Math.max(20.0F, x + w - tx - 8.0F), Text.Align.LEFT);

        // 我领到金额条（半透明轻带）
        float sy = y + 38.0F;
        Draw.fill(c, x, sy, w, heroH - 38.0F, 0.0F,
                Draw.alpha(dark ? 0xFF000000 : 0xFFFFFFFF, dark ? 0.20F : 0.32F));
        Draw.hairline(c, x, sy, w, Draw.alpha(ShopTheme.borderDim(), 0.45F));
        Row mine = null;
        int rank = 0;
        for (int i = 0; i < this.rows.size(); i++) {
            if (this.rows.get(i).me()) {
                mine = this.rows.get(i);
                rank = i + 1;
            }
        }
        float scy = sy + (heroH - 38.0F) * 0.5F;
        if (mine != null) {
            long shown = Math.round(mine.amount() * Motion.easeOutCubic(this.openT));
            float nw = V2.bold(c, "+" + V2.money(shown), V2.FS + 2.5F,
                    ShopTheme.adaptiveAccent(ShopTheme.gold()), x + 9.0F, scy, 80.0F, Text.Align.LEFT);
            String line = tr("gui.module_shop_redpacket.detail_mine_line", currency, rank,
                    pct(mine.amount(), total));
            V2.text(c, line, V2.FS_XS, ShopTheme.text2(), x + 9.0F + nw + 6.0F, scy,
                    Math.max(16.0F, w - 18.0F - nw - 6.0F), Text.Align.LEFT);
        } else {
            V2.text(c, tr("gui.module_shop_redpacket.detail_not_mine"), V2.FS_S, ShopTheme.text3(),
                    x + 9.0F, scy, Math.max(20.0F, w - 18.0F), Text.Align.LEFT);
        }
        c.restoreToCount(savedHero);
        Draw.stroke(c, x, y, w, heroH, r, 0.65F, Draw.alpha(RED_A, dark ? 0.40F : 0.30F));

        // 2×2 KPI 指标卡（stageCard R = 6u）
        float gap = ShopTheme.CTRL_GAP;
        float cy = y + heroH + ShopTheme.STAGE_PAD;
        float cellW = (w - gap) * 0.5F;
        float cellH = 31.0F;
        long refunded = this.data.getLongOr("refunded", 0L);
        long left = status == RedPacketView.Status.ACTIVE ? Math.max(0L, total - claimed) : 0L;
        String avg = V2.money(count > 0 ? total / count : 0L);

        cell(c, x, cy, cellW, cellH, tr("gui.module_shop_redpacket.stat_total"), V2.money(total), ShopTheme.text(),
                tr("gui.module_shop_redpacket.stat_total_sub", count, avg));
        cell(c, x + cellW + gap, cy, cellW, cellH, tr("gui.module_shop_redpacket.stat_claimed"), V2.money(claimed),
                ShopTheme.adaptiveAccent(ShopTheme.gold()),
                tr("gui.module_shop_redpacket.stat_claimed_sub", this.rows.size(), count, pct(claimed, total)));

        String leftSub;
        if (status == RedPacketView.Status.ACTIVE) {
            long min = Math.max(0L, (this.data.getLongOr("expiresAt", 0L) - this.data.getLongOr("now", 0L)) / 60_000L);
            leftSub = tr("gui.module_shop_redpacket.stat_left_active", RedPacketView.minutesText(min));
        } else {
            leftSub = tr(status == RedPacketView.Status.DONE ? "gui.module_shop_redpacket.stat_left_done"
                    : "gui.module_shop_redpacket.stat_left_expired");
        }
        cell(c, x, cy + cellH + gap, cellW, cellH, tr("gui.module_shop_redpacket.stat_left"), V2.money(left),
                left > 0L ? ShopTheme.text() : ShopTheme.text3(), leftSub);
        cell(c, x + cellW + gap, cy + cellH + gap, cellW, cellH, tr("gui.module_shop_redpacket.stat_refund"),
                refunded > 0L ? "+" + V2.money(refunded) : "0",
                refunded > 0L ? ShopTheme.adaptiveAccent(ShopTheme.green()) : ShopTheme.text3(),
                tr(refunded > 0L ? "gui.module_shop_redpacket.stat_refund_sub"
                        : "gui.module_shop_redpacket.stat_refund_none"));

        // 信息 KV 卡（stageCard R = 6u）
        float ky = cy + cellH * 2.0F + gap + ShopTheme.STAGE_PAD;
        float kh = Math.max(0.0F, bottom - ky);
        if (kh < 18.0F) {
            return;
        }
        List<String[]> kv = new ArrayList<>();
        kv.add(new String[]{tr("gui.module_shop_redpacket.info_sender"), this.data.getStringOr("sender", "")});
        kv.add(new String[]{tr("gui.module_shop_redpacket.info_type"), tr(this.data.getBooleanOr("lucky", false)
                ? "gui.module_shop_redpacket.info_type_lucky" : "gui.module_shop_redpacket.info_type_even")});
        if (this.data.getBooleanOr("hasPassword", false)) {
            kv.add(new String[]{tr("gui.module_shop_redpacket.info_password"), this.data.getStringOr("password", "")});
        }
        long created = this.data.getLongOr("createdAt", 0L);
        long expires = this.data.getLongOr("expiresAt", 0L);
        kv.add(new String[]{tr("gui.module_shop_redpacket.info_created"), TIME.format(Instant.ofEpochMilli(created))});
        kv.add(new String[]{tr("gui.module_shop_redpacket.info_expires"), TIME.format(Instant.ofEpochMilli(expires))
                + "  (" + RedPacketView.minutesText(Math.max(0L, (expires - created) / 60_000L)) + ")"});
        long finishedAt = this.data.getLongOr("finishedAt", 0L);
        if (this.data.getBooleanOr("finished", false) && finishedAt > 0L) {
            long secs = Math.max(1L, (finishedAt - created) / 1000L);
            kv.add(new String[]{tr("gui.module_shop_redpacket.info_finished"), TIME.format(
                    Instant.ofEpochMilli(finishedAt)) + "  (" + RedPacketView.duration(secs) + ")"});
        }
        if (!this.rows.isEmpty()) {
            long hi = 0L;
            long lo = Long.MAX_VALUE;
            for (Row row : this.rows) {
                hi = Math.max(hi, row.amount());
                lo = Math.min(lo, row.amount());
            }
            kv.add(new String[]{tr("gui.module_shop_redpacket.info_range"), V2.money(hi) + " / " + V2.money(lo)});
        }

        ShopTheme.stageCard(c, x, ky, w, kh, r, 0.0F);
        int savedKv = c.save();
        Draw.clipRounded(c, x, ky, w, kh, r);
        float rowH = Math.max(12.5F, Math.min(15.5F, kh / Math.max(1, kv.size())));
        for (int i = 0; i < kv.size(); i++) {
            float ry = ky + i * rowH;
            if (ry >= ky + kh - 1.0F) {
                break;
            }
            V2.rowBg(c, x, ry, w, rowH, i, 0.0F, false);
            V2.text(c, kv.get(i)[0], V2.FS_XS, ShopTheme.text3(), x + 7.0F, ry + rowH * 0.5F, 56.0F, Text.Align.LEFT);
            V2.medium(c, kv.get(i)[1], V2.FS_S, ShopTheme.text(), x + 63.0F, ry + rowH * 0.5F,
                    Math.max(20.0F, w - 70.0F), Text.Align.RIGHT);
        }
        c.restoreToCount(savedKv);
    }

    private static void cell(Canvas c, float x, float y, float w, float h, String label, String value, int valueColor,
            String sub) {
        ShopTheme.stageCard(c, x, y, w, h, ShopTheme.STAGE_CARD_R, 0.0F);
        V2.text(c, label, V2.FS_XS, ShopTheme.text3(), x + 7.0F, y + 6.5F, Math.max(16.0F, w - 14.0F), Text.Align.LEFT);
        V2.bold(c, value, V2.FS + 2.5F, valueColor, x + 7.0F, y + 16.0F, Math.max(16.0F, w - 14.0F), Text.Align.LEFT);
        V2.text(c, sub, V2.FS_XS, ShopTheme.text3(), x + 7.0F, y + 25.5F, Math.max(16.0F, w - 14.0F), Text.Align.LEFT);
    }

    private static String pct(long part, long total) {
        return total <= 0L ? "0%" : String.format("%.1f%%", part * 100.0 / total);
    }

    // ---- 右栏：领取记录轻卡片

    private void drawTable(Canvas c, float mx, float my, float dt, float x, float y, float w, float h, long total,
            int count, long claimed) {
        float r = ShopTheme.STAGE_CARD_R;
        ShopTheme.stageCard(c, x, y, w, h, r, 0.0F);
        int savedCard = c.save();
        Draw.clipRounded(c, x, y, w, h, r);

        float sumH = V2.ROW;
        float[][] cols = V2.columns(x, w, 8.0F, 5.0F, 22.0F, 0.0F, 54.0F, 44.0F, 58.0F);
        String[] heads = {tr("gui.module_shop_redpacket.col_rank"), tr("gui.module_shop_redpacket.col_player"),
                tr("gui.module_shop_redpacket.col_time"), tr("gui.module_shop_redpacket.col_amount"),
                tr("gui.module_shop_redpacket.col_share")};
        Text.Align[] al = {Text.Align.LEFT, Text.Align.LEFT, Text.Align.LEFT, Text.Align.RIGHT, Text.Align.RIGHT};
        TABLE.layout(x, y, w, Math.max(20.0F, h - sumH), cols, heads, al, null);
        long max = 1L;
        for (Row row : this.rows) {
            max = Math.max(max, row.amount());
        }
        final long maxAmount = max;
        final int goldText = ShopTheme.adaptiveAccent(ShopTheme.gold());
        final int redText = ShopTheme.adaptiveAccent(RED_A);
        final int goldRaw = ShopTheme.gold();
        final boolean dark = ShopTheme.dark();
        int shown = Math.max(count, this.rows.size());
        TABLE.render(c, null, mx, my, dt, shown, (cv, i, ry, hover) -> {
            float cy = ry + V2.ROW * 0.5F;
            if (i >= this.rows.size()) {
                V2.text(cv, String.valueOf(i + 1), V2.FS_S, ShopTheme.text3(), cols[0][0], cy, cols[0][1], Text.Align.LEFT);
                V2.text(cv, tr("gui.module_shop_redpacket.unclaimed"), V2.FS_S, ShopTheme.text3(), cols[1][0] + 13.0F, cy,
                        Math.max(10.0F, cols[1][1] - 13.0F), Text.Align.LEFT);
                V2.text(cv, "—", V2.FS_S, ShopTheme.text3(), cols[3][0], cy, cols[3][1], Text.Align.RIGHT);
                return;
            }
            Row row = this.rows.get(i);
            if (row.me()) {
                Draw.fill(cv, x, ry, w, V2.ROW, 0.0F, Draw.alpha(goldRaw, dark ? 0.16F : 0.12F));
            }
            if (i < 3) {
                V2.semibold(cv, String.valueOf(i + 1), V2.FS_S, goldText, cols[0][0], cy, cols[0][1], Text.Align.LEFT);
            } else {
                V2.text(cv, String.valueOf(i + 1), V2.FS_S, ShopTheme.text3(), cols[0][0], cy, cols[0][1], Text.Align.LEFT);
            }
            // 圆形首字母徽章 + 名字 + 标记胶囊
            float nx = cols[1][0];
            int avatarTint = row.me() ? goldRaw : RED_A;
            Draw.fill(cv, nx, cy - 4.5F, 9.0F, 9.0F, 4.5F, Draw.alpha(avatarTint, dark ? 0.28F : 0.18F));
            String initial = row.name().isEmpty() ? "?" : row.name().substring(0, 1).toUpperCase();
            V2.bold(cv, initial, V2.FS_XS, row.me() ? goldText : redText, nx, cy, 9.0F, Text.Align.CENTER);
            String best = tr("gui.module_shop_redpacket.tag_best");
            String me = tr("gui.module_shop_redpacket.tag_me");
            float tags = (row.me() ? V2.tagWidth(me) : 0.0F) + (row.best() ? V2.tagWidth(best) : 0.0F);
            float avail = Math.max(10.0F, cols[1][1] - 13.0F - tags);
            float nameW = V2.medium(cv, row.name(), V2.FS_S, row.me() ? goldText : ShopTheme.text(),
                    nx + 13.0F, cy, avail, Text.Align.LEFT);
            float tagX = nx + 13.0F + nameW + 3.0F;
            if (row.me()) {
                tagX += V2.tag(cv, me, goldRaw, tagX, cy);
            }
            if (row.best()) {
                V2.tag(cv, best, goldRaw, tagX, cy);
            }
            V2.text(cv, TIME.format(Instant.ofEpochMilli(row.time())), V2.FS_S, ShopTheme.text2(), cols[2][0], cy,
                    cols[2][1], Text.Align.LEFT);
            V2.semibold(cv, V2.money(row.amount()), V2.FS_S, row.best() ? goldText : ShopTheme.text(),
                    cols[3][0], cy, cols[3][1], Text.Align.RIGHT);
            float barW = 18.0F;
            float px2 = cols[4][0];
            V2.text(cv, pct(row.amount(), total), V2.FS_XS, ShopTheme.text2(), px2, cy,
                    Math.max(12.0F, cols[4][1] - barW - 4.0F), Text.Align.RIGHT);
            V2.bar(cv, px2 + cols[4][1] - barW, cy, barW, row.amount() / (float) maxAmount, row.best() ? goldRaw : RED_A);
        });

        // 合计底行
        float sy = y + h - sumH;
        Draw.fill(c, x, sy, w, sumH, 0.0F, Draw.alpha(dark ? 0xFFFFFFFF : 0xFF000000, dark ? 0.05F : 0.035F));
        Draw.hairline(c, x, sy, w, Draw.alpha(ShopTheme.borderDim(), 0.55F));
        float cy = sy + sumH * 0.5F;
        if (this.rows.isEmpty()) {
            V2.text(c, tr("gui.module_shop_redpacket.detail_empty"), V2.FS_S, ShopTheme.text3(),
                    cols[1][0], cy, cols[1][1] + 60.0F, Text.Align.LEFT);
        } else {
            V2.semibold(c, tr("gui.module_shop_redpacket.sum_label", this.rows.size(), count), V2.FS_S,
                    ShopTheme.text(), cols[0][0], cy, cols[2][0] + cols[2][1] - cols[0][0], Text.Align.LEFT);
        }
        V2.semibold(c, V2.money(claimed), V2.FS_S, goldText, cols[3][0], cy, cols[3][1], Text.Align.RIGHT);
        V2.medium(c, pct(claimed, total), V2.FS_S, ShopTheme.text(), cols[4][0], cy, cols[4][1], Text.Align.RIGHT);

        c.restoreToCount(savedCard);
    }

    // ------------------------------------------------------------------ 输入

    private static int normalizeButton(MouseButtonEvent event) {
        if (event == null) {
            return -1;
        }
        return switch (event.button()) {
            case InputConstants.MOUSE_BUTTON_LEFT -> 0;
            case InputConstants.MOUSE_BUTTON_RIGHT -> 1;
            case InputConstants.MOUSE_BUTTON_MIDDLE -> 2;
            default -> event.button();
        };
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean isDoubleClick) {
        metrics();
        float mx = toUnits(event.x());
        float my = toUnits(event.y());
        int button = normalizeButton(event);
        if (button == 0) {
            if (in(this.closeRect, mx, my)) {
                onClose();
                return true;
            }
            if (in(this.copyRect, mx, my)) {
                Minecraft.getInstance().keyboardHandler.setClipboard(this.data.getStringOr("id", ""));
                this.copiedAt = System.currentTimeMillis();
                return true;
            }
            if (TABLE.pressBar(mx, my)) {
                return true;
            }
            if (mx < this.px || mx >= this.px + this.pw || my < this.py || my >= this.py + this.ph) {
                onClose();
                return true;
            }
        }
        return super.mouseClicked(event, isDoubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return TABLE.releaseBar() || super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        return TABLE.dragBar(toUnits(event.y())) || super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        TABLE.wheel(toUnits(mouseX), toUnits(mouseY), scrollY, Minecraft.getInstance().hasShiftDown());
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(this.parent instanceof RedPacketDetailAtomScreen
                    || this.parent instanceof RedPacketDetailScreen ? null : this.parent);
        }
    }
}
