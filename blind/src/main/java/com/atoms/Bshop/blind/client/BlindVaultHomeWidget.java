package com.atoms.Bshop.blind.client;

import cn.autoforged.module_shop.api.client.HomeWidget;
import cn.autoforged.module_shop.api.client.HomeWidgetKit;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.v2.V2;
import com.atoms.Bshop.blind.auction.BlindCatalog;
import com.atoms.Bshop.blind.auction.VaultZone;
import com.atoms.Bshop.blind.client.BlindAuctionState.Phase;
import com.atoms.Bshop.blind.client.BlindAuctionState.Result;
import com.atoms.Bshop.blind.client.ui.BlindSound;
import io.github.humbleui.skija.Canvas;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 遗迹盲仓首页小组件（严格 Dist.CLIENT 隔离，宿主统一绘制 Tier 2/3 液态玻璃外框与 R=12u 圆角）。
 * 支持 SMALL (1×1) 与 MEDIUM (2×1) 两档响应式布局，实时展示备战/匹配/竞拍/开仓状态。
 */
final class BlindVaultHomeWidget {
    static final String WIDGET_ID = "blind_vault_status";
    private static final String PFX = "module_shop_blind.";
    private static final Map<String, ItemStack> ICON_CACHE = new HashMap<>();

    private BlindVaultHomeWidget() {}

    static void register() {
        HomeWidgetKit.builder(WIDGET_ID)
                .displayName(() -> Component.translatable(PFX + "widget.title"))
                .sizes(HomeWidget.Size.SMALL, HomeWidget.Size.MEDIUM)
                .defaultSize(HomeWidget.Size.SMALL)
                .order(48)
                .tooltip(BlindVaultHomeWidget::tooltip)
                .openModuleOnClick(BlindAuctionClient.MODULE_ID)
                .menuActions(ctx -> List.of(
                        HomeWidget.MenuAction.of(
                                "open_vault",
                                Component.translatable(PFX + "widget.action.open"),
                                () -> {
                                    BlindSound.selectOption();
                                    BlindAuctionState.setHistoryOpen(false);
                                    ctx.openModule(BlindAuctionClient.MODULE_ID);
                                }),
                        HomeWidget.MenuAction.of(
                                "open_history",
                                Component.translatable(PFX + "widget.action.history"),
                                () -> {
                                    BlindSound.pageTurn();
                                    BlindAuctionState.setHistoryOpen(true);
                                    ctx.openModule(BlindAuctionClient.MODULE_ID);
                                })))
                .renderer(BlindVaultHomeWidget::render)
                .register();
    }

    private static Component tooltip(HomeWidget.Context ctx) {
        if (!BlindAuctionState.received()) {
            return Component.translatable(PFX + "widget.tip.idle");
        }
        return switch (BlindAuctionState.phase()) {
            case QUEUE -> Component.translatable(PFX + "widget.tip.queue",
                    BlindAuctionState.queueCount(), Math.max(1, BlindAuctionState.queueSeats()));
            case MATCH -> Component.translatable(PFX + "widget.tip.match",
                    BlindAuctionState.round(), BlindCatalog.ROUNDS, BlindAuctionState.seconds());
            case RESULT -> Component.translatable(PFX + "widget.tip.result");
            case LOADOUT -> Component.translatable(PFX + "widget.tip.loadout",
                    zoneName(BlindAuctionState.zone()));
        };
    }

    private static void render(Canvas c, HomeWidget.Context ctx) {
        float pad = ctx.pad();
        float ix = ctx.x() + pad;
        float iw = Math.max(24.0F, ctx.w() - pad * 2.0F);
        float bottom = ctx.y() + ctx.h() - pad;
        boolean medium = ctx.size() != HomeWidget.Size.SMALL && ctx.w() >= 160.0F;

        Snapshot snap = buildSnapshot(ctx);
        float top = HomeWidgetKit.header(c, ctx, tr("widget.title"), snap.badge, snap.badgeColor);
        float availH = Math.max(16.0F, bottom - top);

        boolean hasBar = snap.progress >= 0.0F;
        float barH = 4.5F;
        float footLineY = bottom - 3.5F;
        float barY = footLineY - 11.0F;

        if (medium) {
            // MEDIUM (2×1)：左物品图标槽 + 右主数值与状态摘要，底部可选进度条
            float mainCy = top + Math.min(20.0F, availH * (hasBar ? 0.34F : 0.44F));
            float off = HomeWidgetKit.iconBox(c, ctx.items(), snap.icon, ix, mainCy, snap.tint);
            float tx = ix + off;
            float tw = Math.max(20.0F, iw - off);
            V2.bold(c, snap.headline, V2.FS_T - 0.5F, ShopTheme.adaptiveAccent(snap.headlineColor), tx, mainCy - 4.0F, tw,
                    Text.Align.LEFT);
            V2.medium(c, snap.detail, V2.FS_S, ShopTheme.text2(), tx, mainCy + 5.5F, tw, Text.Align.LEFT);
            if (hasBar) {
                HomeWidgetKit.progressBar(c, ix, barY, iw, barH, snap.progress, snap.barColor);
                V2.text(c, snap.foot, V2.FS_XS, ShopTheme.text3(), ix, footLineY, iw, Text.Align.LEFT);
            } else {
                V2.text(c, snap.foot, V2.FS_XS, ShopTheme.text3(), ix, footLineY, iw, Text.Align.LEFT);
            }
            return;
        }

        // SMALL (1×1)：紧凑垂直层级，不截断、不重叠
        if (hasBar) {
            float valY = top + Math.min(18.0F, availH * 0.36F);
            V2.bold(c, snap.headline, V2.FS + 1.0F, ShopTheme.adaptiveAccent(snap.headlineColor), ix, valY, iw,
                    Text.Align.LEFT);
            float subY = valY + 11.5F;
            if (subY + 12.0F < barY) {
                V2.medium(c, snap.compactSub, V2.FS_XS, ShopTheme.text2(), ix, subY, iw, Text.Align.LEFT);
            }
            HomeWidgetKit.progressBar(c, ix, barY, iw, barH, snap.progress, snap.barColor);
            V2.text(c, snap.foot, V2.FS_XS, ShopTheme.text3(), ix, footLineY, iw, Text.Align.LEFT);
        } else {
            float midCy = top + Math.max(12.0F, (footLineY - 8.0F - top) * 0.5F);
            float off = HomeWidgetKit.iconBox(c, ctx.items(), snap.icon, ix, midCy, snap.tint);
            float tx = ix + off;
            float tw = Math.max(18.0F, iw - off);
            V2.bold(c, snap.headline, V2.FS, ShopTheme.adaptiveAccent(snap.headlineColor), tx, midCy - 4.0F, tw,
                    Text.Align.LEFT);
            V2.medium(c, snap.compactSub, V2.FS_XS, ShopTheme.text2(), tx, midCy + 5.0F, tw, Text.Align.LEFT);
            V2.text(c, snap.foot, V2.FS_XS, ShopTheme.text3(), ix, footLineY, iw, Text.Align.LEFT);
        }
    }

    private record Snapshot(
            String badge,
            int badgeColor,
            String headline,
            int headlineColor,
            String detail,
            String compactSub,
            String foot,
            ItemStack icon,
            int tint,
            float progress,
            int barColor) {
    }

    private static Snapshot buildSnapshot(HomeWidget.Context ctx) {
        VaultZone zone = VaultZone.byId(BlindAuctionState.zone());
        ItemStack zoneIcon = iconOf(zone.iconItem);
        String cur = currency(ctx);

        if (!BlindAuctionState.received()) {
            return new Snapshot(
                    tr("widget.badge.idle"),
                    ShopTheme.accent(),
                    tr("widget.value.enter"),
                    ShopTheme.text(),
                    tr("widget.sub.idle"),
                    tr("widget.sub.idle_short"),
                    tr("widget.foot.open"),
                    zoneIcon,
                    ShopTheme.accent(),
                    -1.0F,
                    ShopTheme.accent());
        }

        Phase phase = BlindAuctionState.phase();
        return switch (phase) {
            case QUEUE -> {
                int count = BlindAuctionState.queueCount();
                int seats = Math.max(1, BlindAuctionState.queueSeats());
                int wait = BlindAuctionState.queueWait();
                String waitText = wait > 0 ? tr("widget.sub.queue_wait", wait) : tr("widget.sub.queue_waiting");
                yield new Snapshot(
                        tr("widget.badge.queue"),
                        ShopTheme.accent(),
                        count + " / " + seats,
                        ShopTheme.accent(),
                        zoneName(zone.id) + " · " + waitText,
                        waitText,
                        tr("widget.foot.queue"),
                        zoneIcon,
                        ShopTheme.accent(),
                        Math.max(0.0F, Math.min(1.0F, count / (float) seats)),
                        ShopTheme.accent());
            }
            case MATCH -> {
                int round = BlindAuctionState.round();
                int secs = BlindAuctionState.seconds();
                boolean submitted = BlindAuctionState.submitted();
                boolean urgent = !submitted && secs <= 8;
                String unit = BlindAuctionState.matchPractice() ? tr("unit.chips") : cur;
                String badge = submitted ? tr("seat.locked") : urgent ? secs + "s" : tr("widget.badge.bidding");
                int badgeCol = submitted ? ShopTheme.green() : urgent ? ShopTheme.red() : ShopTheme.gold();
                String headline = tr("m.round", round, BlindCatalog.ROUNDS) + " · " + secs + "s";
                String detail = submitted
                        ? (BlindAuctionState.myBid() > 0
                                ? tr("bid.locked", V2.money(BlindAuctionState.myBid()), unit)
                                : tr("bid.passed"))
                        : tr("widget.sub.floor", fmtShort(BlindAuctionState.myFloor()), unit);
                String compact = submitted
                        ? tr("seat.locked")
                        : tr("widget.sub.floor_short", fmtShort(BlindAuctionState.myFloor()));
                yield new Snapshot(
                        badge,
                        badgeCol,
                        headline,
                        urgent ? ShopTheme.red() : ShopTheme.text(),
                        detail,
                        compact,
                        tr("widget.foot.match"),
                        zoneIcon,
                        badgeCol,
                        Math.max(0.0F, Math.min(1.0F, round / (float) BlindCatalog.ROUNDS)),
                        badgeCol);
            }
            case RESULT -> {
                Result res = BlindAuctionState.result();
                if (res == null) {
                    yield new Snapshot(
                            tr("res.title"),
                            ShopTheme.gold(),
                            tr("res.pending"),
                            ShopTheme.text(),
                            zoneName(zone.id),
                            tr("res.pending"),
                            tr("widget.foot.open"),
                            zoneIcon,
                            ShopTheme.gold(),
                            1.0F,
                            ShopTheme.gold());
                }
                String unit = res.practice() ? tr("unit.chips")
                        : (res.currency() != null && !res.currency().isBlank() ? res.currency() : cur);
                if (res.flop() || res.defaulted()) {
                    String label = res.defaulted() ? tr("hist.defaulted") : tr("res.flop.short");
                    yield new Snapshot(
                            label,
                            ShopTheme.text2(),
                            label,
                            ShopTheme.text(),
                            zoneName(zone.id) + " · " + tr("col.truth") + " " + fmtShort(res.truth()) + " " + unit,
                            tr("col.truth") + " " + fmtShort(res.truth()),
                            tr("widget.foot.open"),
                            zoneIcon,
                            ShopTheme.text2(),
                            1.0F,
                            ShopTheme.text3());
                }
                boolean up = res.profit() >= 0L;
                int col = res.practice() ? ShopTheme.accent() : (up ? ShopTheme.red() : ShopTheme.green());
                String badge = res.instant() ? tr("hist.instant") : tr("res.title");
                String profitStr = V2.signed(res.profit());
                yield new Snapshot(
                        badge,
                        col,
                        profitStr + " " + unit,
                        col,
                        res.winner() + " · " + zoneName(zone.id),
                        res.winner(),
                        tr("widget.foot.result"),
                        zoneIcon,
                        col,
                        1.0F,
                        col);
            }
            case LOADOUT -> {
                boolean single = BlindAuctionState.single();
                long scale = Math.max(1L, ctx.activeCurrency() != null
                        ? ctx.activeCurrency().unitValue()
                        : BlindAuctionState.unitScale());
                long fee = BlindCatalog.scaleFee(zone.entryFee, scale);
                long need = Math.max(BlindCatalog.scaleAmount(zone.minStarCoinReq, scale), fee);
                long balance = BlindAuctionState.balance();
                boolean canJoin = single || balance >= need;
                String badge = single ? tr("mode.single") : (canJoin ? tr("widget.badge.ready") : tr("widget.badge.locked"));
                int badgeCol = single ? ShopTheme.accent() : (canJoin ? ShopTheme.green() : ShopTheme.red());
                String detail = single
                        ? tr("act.free") + " · " + tr("act.chips") + " " + fmtShort(BlindCatalog.practiceChipCap(zone))
                        : tr("act.ticket") + " " + fmtShort(fee) + " " + cur + " · " + tr("act.minhold") + " " + fmtShort(need);
                String compact = single ? tr("act.free") : tr("act.ticket") + " " + fmtShort(fee);
                yield new Snapshot(
                        badge,
                        badgeCol,
                        zoneName(zone.id),
                        ShopTheme.text(),
                        detail,
                        compact,
                        tr("widget.foot.open"),
                        zoneIcon,
                        badgeCol,
                        -1.0F,
                        badgeCol);
            }
        };
    }

    private static String currency(HomeWidget.Context ctx) {
        if (BlindAuctionState.received()) {
            String s = BlindAuctionState.currency();
            if (s != null && !s.isBlank()) return s;
        }
        String fromCtx = ctx.activeCurrency() != null ? ctx.activeCurrency().displayName() : ctx.currencyName();
        return (fromCtx == null || fromCtx.isBlank()) ? "星币" : fromCtx;
    }

    private static String zoneName(int id) {
        return tr("zone." + VaultZone.byId(id).id + ".name");
    }

    private static ItemStack iconOf(String id) {
        if (id == null || id.isEmpty()) return new ItemStack(Items.ECHO_SHARD);
        return ICON_CACHE.computeIfAbsent(id, k -> {
            ResourceLocation rl = ResourceLocation.tryParse(k);
            if (rl == null) return new ItemStack(Items.ECHO_SHARD);
            Item it = BuiltInRegistries.ITEM.get(rl);
            return it == Items.AIR ? new ItemStack(Items.ECHO_SHARD) : new ItemStack(it);
        });
    }

    private static String fmtShort(long v) {
        long abs = Math.abs(v);
        String p = v < 0 ? "−" : "";
        if (abs >= 1_000_000L) return p + String.format("%.1fM", abs / 1_000_000.0D);
        if (abs >= 10_000L) return p + Math.round(abs / 1000.0D) + "k";
        if (abs >= 1000L) return p + String.format("%.1fk", abs / 1000.0D);
        return p + abs;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(PFX + key, args).getString();
    }
}
