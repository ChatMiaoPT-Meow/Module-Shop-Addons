package cn.autoforged.module_shop_redpacket.client;

import cn.autoforged.module_shop.api.client.AddonFrame;
import cn.autoforged.module_shop.api.client.AddonPage;
import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import cn.autoforged.module_shop.client.ui.widget.ScrollController;
import cn.autoforged.module_shop.client.ui.widget.SkiaTextField;
import cn.autoforged.module_shop_redpacket.RedPacketManager;
import io.github.humbleui.skija.Canvas;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

/**
 * 「红包」内容区页面（Apple WWDC25 五层级液态玻璃 / 范式 A 工作台型）。
 *
 * <pre>
 * [发红包] [N 个可领] ··············· 发送有冷却  ( 余额 1,234 星币 )
 * ┌── contentStage (R=12u, 外边距 8u, 内边距 6u) ───────────────────┐
 * │ ┌─ stageCard (R=6u) ──────┐ ┌─ stageCard (R=6u) ──────────────┐ │
 * │ │ 发红包表单              │ │ 规则说明（可滚动表格）          │ │
 * │ │ 类型/个数/总额/口令/祝福│ └─────────────────────────────────┘ │
 * │ │ 预览 / 提示 / [塞钱]    │ 最近查看的红包                      │
 * │ │                         │ ┌─ stageCard (R=6u, 可点开详情) ──┐ │
 * │ └─────────────────────────┘ └─────────────────────────────────┘ │
 * │ ( 底栏胶囊 R=6u：个数与总额范围 ········ 口令红包发送口令领取 ) │
 * └─────────────────────────────────────────────────────────────────┘
 * </pre>
 */
public final class RedPacketPage implements AddonPage {
    private static final float FORM_PAD = 9.0F;
    private static final float LABEL_H = 9.5F;
    private static final float RECENT_SEC_H = 10.5F;
    private static final float RECENT_CARD_H = 32.0F;
    private static final int RED_A = 0xFFE0434D;
    private static final int RED_B = 0xFFF08A3C;

    private record Rule(String label, String text) {
    }

    private final ScrollController rulesScroll = new ScrollController();

    private AddonPageHost host;
    private SkiaTextField countField;
    private SkiaTextField totalField;
    private SkiaTextField passwordField;
    private SkiaTextField greetingField;

    // 本帧登记的命中区（render 写、mouseClicked 读，保证画在哪点在哪）
    private float[][] segRects = new float[0][];
    private float segY;
    private float[] allRect;
    private float[] sendRect;
    private float[] cardRect;
    private float[] rulesRect;

    @Override
    public void init(AddonPageHost host) {
        this.host = host;
        // 每次商店界面 init 都要重建输入框（它们绑定在当前 Screen 上）；内容从共享状态恢复。
        this.countField = field(host, 4, "gui.module_shop_redpacket.count_hint", RedPacketState.count,
                v -> RedPacketState.count = v, true);
        this.totalField = field(host, 15, "gui.module_shop_redpacket.total_hint", RedPacketState.total,
                v -> RedPacketState.total = v, true);
        this.passwordField = field(host, RedPacketManager.MAX_PASSWORD, "gui.module_shop_redpacket.password_hint",
                RedPacketState.password, v -> RedPacketState.password = v, false);
        this.greetingField = field(host, RedPacketManager.MAX_GREETING, "gui.module_shop_redpacket.greeting_hint",
                RedPacketState.greeting, v -> RedPacketState.greeting = v, false);
        // 每次进入页面都刷新货币名、限制与当前可领取红包统计。
        RedPacketState.requestStatus();
    }

    private static SkiaTextField field(AddonPageHost host, int max, String hintKey, String value,
            Consumer<String> sink, boolean digits) {
        SkiaTextField field = new SkiaTextField(host.screen(), host.font(), max)
                .placeholder(Component.translatable(hintKey).getString())
                .capsule(true)
                .fontSize(V2.FS_S);
        if (digits) {
            field.filteredBox().setFilter(s -> s.chars().allMatch(Character::isDigit));
        }
        field.setValue(value == null ? "" : value);
        field.onChange(sink);
        host.registerInput(field.editBox());
        return field;
    }

    private List<SkiaTextField> fields() {
        return List.of(this.countField, this.totalField, this.passwordField, this.greetingField);
    }

    /** 共享状态被外部改动（发送成功后清空、点「全部」）时，把输入框内容同步过去。 */
    private static void sync(SkiaTextField field, String state) {
        if (!field.value().equals(state)) {
            field.setValue(state);
        }
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private static String liveCurrency(AddonPageHost host) {
        String hostName = host == null ? "" : host.activeCurrencyName();
        if (hostName != null && !hostName.isEmpty()) {
            return hostName;
        }
        return RedPacketState.currencyName("");
    }

    private void submit() {
        fields().forEach(SkiaTextField::blur);
        if (this.host == null) {
            RedPacketState.submit("");
        } else {
            RedPacketState.submit(liveCurrency(this.host), this.host.activeBalance());
        }
    }

    private static boolean over(AddonFrame f, float[] r) {
        return r != null && f.mouseX() >= r[0] && f.mouseX() < r[0] + r[2] && f.mouseY() >= r[1] && f.mouseY() < r[1] + r[3];
    }

    /** 自动换行的文字（顶对齐），返回占用高度。 */
    private static float wrap(Canvas c, String s, float size, int color, float x, float top, float w, int maxLines,
            boolean semibold) {
        var layout = Text.wrapped(s, semibold ? ShopTheme.semibold() : ShopTheme.regular(), size, color, w, maxLines);
        Text.draw(c, layout, x, top);
        return layout.size().height();
    }

    private static float wrapHeight(String s, float size, float w, int maxLines) {
        return Text.wrapped(s, ShopTheme.regular(), size, 0xFFFFFFFF, w, maxLines).size().height();
    }

    // ------------------------------------------------------------------ 绘制

    @Override
    public void render(Canvas c, AddonFrame f) {
        String currency = liveCurrency(f.host());
        long balance = f.host().activeBalance();

        float stageX = f.x() + ShopTheme.GAP;
        float stageRight = f.x() + f.w() - ShopTheme.GAP;
        float stageW = Math.max(40.0F, stageRight - stageX);
        float barY = f.y() + ShopTheme.GAP;
        float stageY = f.y() + V2.BAR;
        float stageH = Math.max(40.0F, f.y() + f.h() - ShopTheme.GAP - stageY);
        float footY = f.y() + f.h() - V2.FOOT;

        // 1. 顶部工具条（左对齐 stageX，控件统一间隔 ShopTheme.CTRL_GAP）
        drawToolbar(c, stageX, stageRight, barY, currency, balance);

        // 2. Tier 4 统一柔雾内容舞台（R = 12u，四边外边距均为 8u）
        ShopTheme.contentStage(c, stageX, stageY, stageW, stageH);

        // 3. 舞台内部双栏（内边距 STAGE_PAD = 6u，内层使用 stageCard R = 6u，严禁玻璃叠玻璃）
        float innerX = stageX + ShopTheme.STAGE_PAD;
        float innerW = Math.max(40.0F, stageW - ShopTheme.STAGE_PAD * 2.0F);
        float bodyY = stageY + ShopTheme.STAGE_PAD;
        float bodyH = Math.max(24.0F, footY - bodyY - 4.0F);
        float lw = Math.max(212.0F, Math.min(286.0F, (innerW - ShopTheme.STAGE_PAD) * 0.46F));
        float rightX = innerX + lw + ShopTheme.STAGE_PAD;
        float rw = Math.max(40.0F, innerW - lw - ShopTheme.STAGE_PAD);

        drawForm(c, f, innerX, bodyY, lw, bodyH, currency, balance);
        drawRight(c, f, rightX, bodyY, rw, bodyH);

        // 4. 舞台内同心底栏胶囊（左右与底部均精确内收 6u，胶囊 R = 6u）
        V2.footInStage(c, stageX, footY, stageW,
                tr("gui.module_shop_redpacket.foot_limits", RedPacketState.maxCount, V2.money(RedPacketState.minTotal),
                        V2.money(RedPacketState.maxTotal), currency),
                tr("gui.module_shop_redpacket.foot_hint"));
    }

    private void drawToolbar(Canvas c, float stageX, float stageRight, float barY, String currency, long balance) {
        float cy = barY + V2.CTRL * 0.5F;
        float tx = stageX;
        tx += V2.bold(c, tr("gui.module_shop_redpacket.send_title"), V2.FS_T, ShopTheme.text(), tx, cy, 120.0F,
                Text.Align.LEFT) + ShopTheme.CTRL_GAP + 1.0F;
        if (RedPacketState.statusLoaded && RedPacketState.claimableCount > 0) {
            tx += V2.tag(c, tr("gui.module_shop_redpacket.lobby_badge_active", RedPacketState.claimableCount),
                    RED_A, tx, cy);
        }

        // 右侧余额悬浮胶囊（Tier 1 glassPill，高 V2.CTRL）
        String lab = tr("gui.module_shop_redpacket.balance_label");
        String money = V2.money(balance) + " " + currency;
        float labW = V2.width(lab, V2.FS_XS, ShopTheme.regular());
        float monW = V2.width(money, V2.FS_S, ShopTheme.semibold());
        float pillW = Math.min(200.0F, labW + 4.0F + monW + 14.0F);
        float pillX = stageRight - pillW;
        ShopTheme.glassPill(c, pillX, barY, pillW, V2.CTRL, 0.0F);
        V2.text(c, lab, V2.FS_XS, ShopTheme.text3(), pillX + 7.0F, cy, labW + 2.0F, Text.Align.LEFT);
        V2.semibold(c, money, V2.FS_S, ShopTheme.adaptiveAccent(ShopTheme.gold()),
                pillX + 7.0F + labW + 4.0F, cy, Math.max(20.0F, pillW - 14.0F - labW - 4.0F), Text.Align.LEFT);

        float noteLeft = tx + ShopTheme.GAP;
        float noteRight = pillX - ShopTheme.GAP;
        if (noteRight - noteLeft >= 48.0F) {
            V2.text(c, tr("gui.module_shop_redpacket.cooldown_note"), V2.FS_XS, ShopTheme.text3(),
                    noteLeft, cy, noteRight - noteLeft, Text.Align.RIGHT);
        }
    }

    private void drawForm(Canvas c, AddonFrame f, float x, float top, float lw, float h, String currency, long balance) {
        ShopTheme.stageCard(c, x, top, lw, h, ShopTheme.STAGE_CARD_R, 0.0F);

        float fx = x + FORM_PAD;
        float cw = Math.max(40.0F, lw - FORM_PAD * 2.0F);
        float bottom = top + h;
        float gap = h >= 285.0F ? 6.0F : 3.5F;

        sync(this.countField, RedPacketState.count);
        sync(this.totalField, RedPacketState.total);
        sync(this.passwordField, RedPacketState.password);
        sync(this.greetingField, RedPacketState.greeting);
        float mx = f.mouseX();
        float my = f.mouseY();

        float cy = top + 7.0F;
        // 类型分段器
        V2.medium(c, tr("gui.module_shop_redpacket.type"), V2.FS_XS, ShopTheme.text3(), fx, cy + LABEL_H * 0.5F, cw,
                Text.Align.LEFT);
        cy += LABEL_H;
        this.segY = cy;
        this.segRects = V2.segmented(c, new String[]{tr("gui.module_shop_redpacket.mode_lucky_short"),
                tr("gui.module_shop_redpacket.mode_even_short")}, RedPacketState.lucky ? 0 : 1, fx, cy, null);
        String modeHint = tr(RedPacketState.lucky
                ? "gui.module_shop_redpacket.hint_lucky"
                : "gui.module_shop_redpacket.hint_even");
        float sx = V2.segmentedRight(this.segRects) + ShopTheme.GAP;
        if (fx + cw - sx >= 24.0F) {
            V2.text(c, modeHint, V2.FS_XS, ShopTheme.text3(), sx, cy + V2.CTRL * 0.5F, fx + cw - sx, Text.Align.LEFT);
        }
        cy += V2.CTRL + gap;

        // 个数
        label(c, tr("gui.module_shop_redpacket.count"), tr("gui.module_shop_redpacket.range",
                "1–" + RedPacketState.maxCount), null, fx, cy, cw);
        cy += LABEL_H;
        this.countField.bounds(fx, cy, cw, V2.CTRL).visible(true);
        cy += V2.CTRL + gap;

        // 总额 + 「全部」胶囊按钮
        label(c, tr("gui.module_shop_redpacket.total_lucky"), tr("gui.module_shop_redpacket.range",
                V2.money(RedPacketState.minTotal) + "–" + V2.money(RedPacketState.maxTotal)),
                tr("gui.module_shop_redpacket.balance_short", V2.money(balance)), fx, cy, cw);
        cy += LABEL_H;
        String allLabel = tr("gui.module_shop_redpacket.all");
        float aw = V2.buttonWidth(allLabel) + 4.0F;
        this.totalField.bounds(fx, cy, Math.max(40.0F, cw - aw - ShopTheme.CTRL_GAP), V2.CTRL).visible(true);
        this.allRect = new float[]{fx + cw - aw, cy, aw, V2.CTRL};
        V2.button(c, allLabel, balance > 0 ? V2.Btn.NORMAL : V2.Btn.DISABLED, this.allRect[0], cy, aw, V2.CTRL,
                balance > 0 && over(f, this.allRect) ? 1.0F : 0.0F);
        cy += V2.CTRL + gap;

        // 口令
        label(c, tr("gui.module_shop_redpacket.password"), RedPacketState.password.length() + " / "
                + RedPacketManager.MAX_PASSWORD, null, fx, cy, cw);
        cy += LABEL_H;
        this.passwordField.bounds(fx, cy, cw, V2.CTRL).visible(true);
        cy += V2.CTRL + gap;

        // 祝福语
        label(c, tr("gui.module_shop_redpacket.greeting"), RedPacketState.greeting.length() + " / "
                + RedPacketManager.MAX_GREETING, null, fx, cy, cw);
        cy += LABEL_H;
        this.greetingField.bounds(fx, cy, cw, V2.CTRL).visible(true);
        cy += V2.CTRL + gap;

        for (SkiaTextField field : fields()) {
            field.render(c, mx, my, f.dtMs());
        }

        // 底部：主操作胶囊按钮（贴底）、实时校验提示行、预览胶囊区
        float sendH = V2.CTRL + 2.0F;
        float sendY = bottom - 8.0F - sendH;
        float msgCy = sendY - 8.0F;
        float prevH = Math.max(26.0F, Math.min(48.0F, msgCy - 7.0F - cy));
        if (prevH >= 24.0F && cy + prevH <= msgCy - 4.0F) {
            drawPreview(c, fx, cy, cw, prevH, currency);
        }

        Component live = RedPacketState.validate(currency, balance, false);
        String msg;
        int msgColor;
        if (live != null) {
            msg = live.getString();
            msgColor = ShopTheme.adaptiveAccent(ShopTheme.red());
        } else if (!RedPacketState.message.getString().isEmpty()) {
            msg = RedPacketState.message.getString();
            msgColor = RedPacketState.messageError ? ShopTheme.adaptiveAccent(ShopTheme.red())
                    : (System.currentTimeMillis() - RedPacketState.sentAt < 4000L
                            ? ShopTheme.adaptiveAccent(ShopTheme.green()) : ShopTheme.text2());
        } else {
            msg = "";
            msgColor = ShopTheme.text2();
        }
        V2.text(c, msg, V2.FS_S, msgColor, fx, msgCy, cw, Text.Align.LEFT);

        this.sendRect = new float[]{fx, sendY, cw, sendH};
        boolean waiting = RedPacketState.waiting;
        float hover = !waiting && over(f, this.sendRect) ? 1.0F : 0.0F;
        float pillR = sendH * 0.5F;
        Draw.gradientH(c, fx, sendY, cw, sendH, pillR,
                Draw.lerp(RED_A, 0xFFFFFFFF, 0.14F * hover),
                Draw.lerp(RED_B, 0xFFFFFFFF, 0.14F * hover));
        if (waiting) {
            Draw.fill(c, fx, sendY, cw, sendH, pillR, Draw.alpha(ShopTheme.dark() ? 0xFF000000 : 0xFFFFFFFF, 0.30F));
        }
        V2.semibold(c, tr(waiting ? "gui.module_shop_redpacket.sending" : "gui.module_shop_redpacket.send"),
                V2.FS, 0xFFFFFFFF, fx, sendY + sendH * 0.5F, cw, Text.Align.CENTER);
    }

    private static void label(Canvas c, String left, String rightText, String rightGold, float x, float top, float w) {
        float cy = top + LABEL_H * 0.5F;
        V2.medium(c, left, V2.FS_XS, ShopTheme.text3(), x, cy, w, Text.Align.LEFT);
        float right = x + w;
        if (rightGold != null) {
            float gw = V2.width(rightGold, V2.FS_XS, ShopTheme.medium());
            V2.medium(c, rightGold, V2.FS_XS, ShopTheme.adaptiveAccent(ShopTheme.gold()), right - gw, cy, gw + 2.0F,
                    Text.Align.LEFT);
            right -= gw + 6.0F;
        }
        if (rightText != null) {
            float rw = V2.width(rightText, V2.FS_XS, ShopTheme.regular());
            V2.text(c, rightText, V2.FS_XS, ShopTheme.text3(), right - rw, cy, rw + 2.0F, Text.Align.LEFT);
        }
    }

    private void drawPreview(Canvas c, float x, float y, float w, float h, String currency) {
        float r = ShopTheme.STAGE_CARD_R;
        boolean dark = ShopTheme.dark();
        Draw.fill(c, x, y, w, h, r, Draw.alpha(RED_A, dark ? 0.14F : 0.08F));
        Draw.stroke(c, x, y, w, h, r, 0.6F, Draw.alpha(RED_A, dark ? 0.38F : 0.26F));
        long cnt = RedPacketState.parse(RedPacketState.count);
        long total = RedPacketState.parse(RedPacketState.total);
        boolean ok = cnt >= 1L && total >= cnt;
        float tx = x + 8.0F;
        float tw = Math.max(20.0F, w - 16.0F);
        if (!ok) {
            wrap(c, tr("gui.module_shop_redpacket.preview_idle", RedPacketState.expireMinutes > 0
                    ? RedPacketView.minutesText(RedPacketState.expireMinutes) : ""), V2.FS_S, ShopTheme.text2(),
                    tx, y + 7.0F, tw, h >= 38.0F ? 3 : 2, false);
            return;
        }
        V2.semibold(c, tr("gui.module_shop_redpacket.preview_head", cnt, V2.money(total), currency), V2.FS,
                ShopTheme.text(), tx, y + 10.0F, tw, Text.Align.LEFT);
        String detail;
        if (RedPacketState.lucky) {
            detail = tr("gui.module_shop_redpacket.preview_lucky_note");
        } else if (total % cnt == 0L) {
            detail = tr("gui.module_shop_redpacket.preview_even_each", V2.money(total / cnt), currency);
        } else {
            detail = tr("gui.module_shop_redpacket.preview_even_rem_each", V2.money(total / cnt),
                    V2.money(total / cnt + 1), total % cnt, currency);
        }
        wrap(c, detail, V2.FS_S, ShopTheme.text2(), tx, y + 17.5F, tw, h >= 38.0F ? 2 : 1, false);
    }

    // ------------------------------------------------------------------ 右栏

    private List<Rule> rules() {
        return List.of(
                new Rule(tr("gui.module_shop_redpacket.rule_once"), tr("gui.module_shop_redpacket.rule_once_t")),
                new Rule(tr("gui.module_shop_redpacket.rule_expire"), tr("gui.module_shop_redpacket.rule_expire_t",
                        RedPacketView.minutesText(RedPacketState.expireMinutes))),
                new Rule(tr("gui.module_shop_redpacket.rule_refund"), tr("gui.module_shop_redpacket.rule_refund_t")),
                new Rule(tr("gui.module_shop_redpacket.rule_mail"), tr("gui.module_shop_redpacket.rule_mail_t")),
                new Rule(tr("gui.module_shop_redpacket.mode_lucky_short"), tr("gui.module_shop_redpacket.rule_lucky_t")),
                new Rule(tr("gui.module_shop_redpacket.mode_even_short"), tr("gui.module_shop_redpacket.rule_even_t")),
                new Rule(tr("gui.module_shop_redpacket.rule_password"), tr("gui.module_shop_redpacket.rule_password_t",
                        RedPacketManager.MAX_PASSWORD)),
                new Rule(tr("gui.module_shop_redpacket.rule_claim"), tr("gui.module_shop_redpacket.rule_claim_t")),
                new Rule(tr("gui.module_shop_redpacket.rule_announce"), tr("gui.module_shop_redpacket.rule_announce_t")));
    }

    private void drawRight(Canvas c, AddonFrame f, float x, float top, float w, float h) {
        CompoundTag last = RedPacketState.lastDetail;
        float cardBlock = last == null ? 0.0F : ShopTheme.STAGE_PAD + RECENT_SEC_H + 2.0F + RECENT_CARD_H;
        float rulesH = Math.max(40.0F, h - cardBlock);

        // 规则说明轻卡片（圆角裁切保证表头与斑马纹严格同心）
        ShopTheme.stageCard(c, x, top, w, rulesH, ShopTheme.STAGE_CARD_R, 0.0F);
        int savedCard = c.save();
        Draw.clipRounded(c, x, top, w, rulesH, ShopTheme.STAGE_CARD_R);

        float[][] cols = V2.columns(x, w, 8.0F, 6.0F, 52.0F, 0.0F);
        V2.tableHead(c, x, top, w, cols, new String[]{tr("gui.module_shop_redpacket.rules_item"),
                tr("gui.module_shop_redpacket.rules_desc")}, new Text.Align[]{Text.Align.LEFT, Text.Align.LEFT}, -1, false);
        float listTop = top + V2.HEAD;
        float viewH = Math.max(0.0F, rulesH - V2.HEAD);
        this.rulesRect = new float[]{x, listTop, w, viewH};
        List<Rule> rules = rules();
        float[] hs = new float[rules.size()];
        float total = 0.0F;
        float descW = Math.max(20.0F, cols[1][1] - 4.0F);
        for (int i = 0; i < hs.length; i++) {
            hs[i] = Math.max(V2.ROW, wrapHeight(rules.get(i).text(), V2.FS_S, descW, 3) + 7.0F);
            total += hs[i];
        }
        this.rulesScroll.setContent(total, viewH);
        this.rulesScroll.update();
        int savedList = c.save();
        Draw.clip(c, x, listTop, w, viewH);
        float ry = listTop - this.rulesScroll.offset();
        for (int i = 0; i < hs.length; i++) {
            if (ry + hs[i] >= listTop && ry <= listTop + viewH) {
                V2.rowBg(c, x, ry, w, hs[i], i, 0.0F, false);
                V2.semibold(c, rules.get(i).label(), V2.FS_S,
                        i == 4 ? ShopTheme.adaptiveAccent(RED_A) : ShopTheme.text(),
                        cols[0][0], ry + 8.0F, cols[0][1], Text.Align.LEFT);
                wrap(c, rules.get(i).text(), V2.FS_S, ShopTheme.text2(), cols[1][0], ry + 3.5F, descW, 3, false);
            }
            ry += hs[i];
        }
        c.restoreToCount(savedList);
        this.rulesScroll.drawBar(c, x, listTop, w, viewH, f.mouseX(), f.mouseY(), f.dtMs());
        c.restoreToCount(savedCard);

        // 最近查看的红包（独立同级 stageCard，绝不嵌套）
        this.cardRect = null;
        if (last != null) {
            float secY = top + rulesH + ShopTheme.STAGE_PAD;
            V2.section(c, tr("gui.module_shop_redpacket.recent"), x + 2.0F, secY + RECENT_SEC_H * 0.5F,
                    Math.max(20.0F, w - 4.0F));
            float cardY = secY + RECENT_SEC_H + 2.0F;
            this.cardRect = new float[]{x, cardY, w, RECENT_CARD_H};
            drawRecent(c, f, last, this.cardRect);
        }
    }

    private void drawRecent(Canvas c, AddonFrame f, CompoundTag t, float[] r) {
        boolean hover = over(f, r);
        ShopTheme.stageCard(c, r[0], r[1], r[2], r[3], ShopTheme.STAGE_CARD_R, hover ? 1.0F : 0.0F);
        float x = r[0] + 8.0F;
        float right = r[0] + r[2] - 8.0F;
        RedPacketView.Status st = RedPacketView.status(t);
        int stColor = st == RedPacketView.Status.ACTIVE ? ShopTheme.gold()
                : st == RedPacketView.Status.DONE ? ShopTheme.green() : ShopTheme.text3();
        float cy1 = r[1] + 10.5F;
        float tx = x;
        tx += V2.tag(c, RedPacketView.modeName(t), t.getBooleanOr("lucky", false) ? RED_A : ShopTheme.accent(), tx, cy1);
        tx += V2.tag(c, RedPacketView.statusName(st), stColor, tx, cy1);
        String open = tr("gui.module_shop_redpacket.recent_open");
        float ow = V2.width(open, V2.FS_XS, ShopTheme.medium());
        V2.medium(c, open, V2.FS_XS, hover ? ShopTheme.adaptiveAccent(ShopTheme.accent()) : ShopTheme.text3(),
                right - ow, cy1, ow + 2.0F, Text.Align.LEFT);
        V2.semibold(c, RedPacketView.greeting(t), V2.FS_S, ShopTheme.text(), tx + 2.0F, cy1,
                Math.max(16.0F, right - ow - 6.0F - tx - 2.0F), Text.Align.LEFT);
        String cur = t.getStringOr("currency", "");
        V2.text(c, tr("gui.module_shop_redpacket.recent_line", t.getStringOr("sender", ""), RedPacketView.claimCount(t),
                t.getIntOr("count", 0), V2.money(RedPacketView.claimed(t)), V2.money(t.getLongOr("total", 0L)), cur),
                V2.FS_XS, ShopTheme.text2(), x, r[1] + 22.5F, Math.max(20.0F, r[2] - 16.0F), Text.Align.LEFT);
    }

    // ------------------------------------------------------------------ 输入

    private void setLucky(boolean lucky) {
        RedPacketState.lucky = lucky;
    }

    private void reopen(CompoundTag last) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        // 先用缓存的回包立刻打开，再向服务端要一份新的（回包到了会原地刷新）。
        mc.gui.setScreen(new RedPacketDetailAtomScreen(last, mc.gui.screen()));
        mc.player.connection.sendCommand("redpacket info " + last.getStringOr("id", ""));
    }

    @Override
    public boolean mouseClicked(AddonFrame f, double mx, double my, int button) {
        if (button == 0) {
            if (this.rulesRect != null && this.rulesScroll.pressBar(mx, my, this.rulesRect[0], this.rulesRect[1],
                    this.rulesRect[2], this.rulesRect[3])) {
                return true;
            }
            for (int i = 0; i < this.segRects.length; i++) {
                float[] s = this.segRects[i];
                if (mx >= s[0] && mx < s[0] + s[1] && my >= this.segY && my < this.segY + V2.CTRL) {
                    setLucky(i == 0);
                    return true;
                }
            }
            if (inRect(this.allRect, mx, my)) {
                long balance = f.host().activeBalance();
                if (balance > 0L) {
                    RedPacketState.total = Long.toString(Math.min(balance, RedPacketState.maxTotal));
                }
                return true;
            }
            if (inRect(this.sendRect, mx, my)) {
                submit();
                return true;
            }
            if (this.cardRect != null && inRect(this.cardRect, mx, my) && RedPacketState.lastDetail != null) {
                reopen(RedPacketState.lastDetail);
                return true;
            }
        }
        boolean hit = false;
        for (SkiaTextField field : fields()) {
            if (field.mouseClicked(mx, my, button)) {
                hit = true;
            } else {
                field.blur();
            }
        }
        return hit;
    }

    private static boolean inRect(float[] r, double mx, double my) {
        return r != null && mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3];
    }

    @Override
    public boolean mouseReleased(AddonFrame f, double mx, double my, int button) {
        boolean handled = this.rulesScroll.releaseBar();
        for (SkiaTextField field : fields()) {
            handled |= field.mouseReleased(mx, my, button);
        }
        return handled;
    }

    @Override
    public boolean mouseDragged(AddonFrame f, double mx, double my, int button, double dx, double dy) {
        if (this.rulesRect != null && this.rulesScroll.dragBar(my, this.rulesRect[3])) {
            return true;
        }
        for (SkiaTextField field : fields()) {
            if (field.mouseDragged(mx, my, button, dx, dy)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(AddonFrame f, double mx, double my, double scrollY) {
        if (inRect(this.rulesRect, mx, my)) {
            this.rulesScroll.wheel(scrollY * 1.25);
            return true;
        }
        return false;
    }

    @Override
    public void clickedOutside() {
        if (this.countField != null) {
            fields().forEach(SkiaTextField::blur);
        }
    }

    @Override
    public void cancelInput() {
        this.rulesScroll.releaseBar();
        if (this.countField != null) {
            for (SkiaTextField field : fields()) {
                field.blur();
                field.visible(false);   // 切走后隐藏背后的输入框，下次渲染时重新显示
            }
        }
    }

    @Override
    public boolean isInputFocused() {
        if (this.countField == null) {
            return false;
        }
        for (SkiaTextField field : fields()) {
            if (field.editBox().isFocused()) {
                return true;
            }
        }
        return false;
    }
}
