package cn.autoforged.module_shop_mobdrop.server;

import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigManager;
import cn.autoforged.module_shop_mobdrop.data.MobDropSavedData;
import cn.autoforged.module_shop_mobdrop.data.MobDropSavedData.PlayerDropStats;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /mobdrop} 指令集：玩家可查统计与规则，OP（等级 2）可一键开关防刷、增删改规则与热重载 JSON。
 */
public final class MobDropCommands {
    private MobDropCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mobdrop")
                .then(Commands.literal("stats")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            PlayerDropStats s = MobDropSavedData.get(player.level().getServer()).statsOf(player.getUUID());
                            String cur = MobDropManager.activeCurrencyName();
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "msg.module_shop_mobdrop.cmd_stats",
                                    String.format("%,d", s.todayEarned), cur, s.todayKills,
                                    String.format("%,d", s.totalEarned), cur, s.totalKills,
                                    String.format("%,d", s.maxSingleDrop), cur
                            ).withStyle(ChatFormatting.GOLD), false);
                            return 1;
                        }))
                .then(Commands.literal("status")
                        .executes(ctx -> {
                            MobDropConfigData cfg = MobDropConfigManager.get();
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "msg.module_shop_mobdrop.cmd_status",
                                    onOff(cfg.enabled),
                                    onOff(cfg.antiFarm.enabled),
                                    onOff(cfg.antiFarm.blockSpawnerMobs),
                                    onOff(cfg.antiFarm.blockFakePlayers),
                                    onOff(cfg.antiFarm.requireDirectPlayerKill),
                                    onOff(cfg.antiFarm.chunkDiminishingEnabled),
                                    cfg.aggregateWindowSeconds,
                                    cfg.rules.size()
                            ).withStyle(ChatFormatting.AQUA), false);
                            return 1;
                        }))
                .then(Commands.literal("rules")
                        .executes(ctx -> {
                            MobDropConfigData cfg = MobDropConfigManager.get();
                            String cur = MobDropManager.activeCurrencyName();
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "=== 讨伐悬赏列表（共 " + cfg.rules.size() + " 条，赏金：" + cur + "）==="
                            ).withStyle(ChatFormatting.GOLD), false);
                            int shown = 0;
                            for (MobDropRule r : cfg.rules) {
                                if (shown++ >= 25) {
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "... 其余条目请在商店「讨伐悬赏」页面查看"
                                    ).withStyle(ChatFormatting.GRAY), false);
                                    break;
                                }
                                String line = String.format("[%s] %s (%s): %d~%d %s · %d%%",
                                        r.enabled ? "开" : "关",
                                        r.id,
                                        r.target,
                                        r.minAmount,
                                        r.maxAmount,
                                        cur,
                                        Math.round(r.chance * 100.0D));
                                ctx.getSource().sendSuccess(() -> Component.literal(line)
                                        .withStyle(r.enabled ? ChatFormatting.WHITE : ChatFormatting.DARK_GRAY), false);
                            }
                            return 1;
                        }))
                .then(Commands.literal("toggle")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> toggleEnabled(ctx.getSource(), !MobDropConfigManager.get().enabled))
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> toggleEnabled(ctx.getSource(), BoolArgumentType.getBool(ctx, "enabled")))))
                .then(Commands.literal("antifarm")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> toggleAntiFarm(ctx.getSource(), !MobDropConfigManager.get().antiFarm.enabled))
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> toggleAntiFarm(ctx.getSource(), BoolArgumentType.getBool(ctx, "enabled")))))
                .then(Commands.literal("reload")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> {
                            MobDropConfigData loaded = MobDropConfigManager.loadOrCreate();
                            MobDropManager.broadcastSync(ctx.getSource().getServer());
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "msg.module_shop_mobdrop.reloaded", loaded.rules.size()
                            ).withStyle(ChatFormatting.GREEN), true);
                            return 1;
                        }))
                .then(Commands.literal("reset")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(ctx -> {
                            MobDropConfigManager.resetToDefault();
                            MobDropManager.antiFarmTracker().clear();
                            MobDropManager.broadcastSync(ctx.getSource().getServer());
                            ctx.getSource().sendSuccess(() -> Component.translatable(
                                    "msg.module_shop_mobdrop.reset_done"
                            ).withStyle(ChatFormatting.YELLOW), true);
                            return 1;
                        }))
                .then(Commands.literal("set")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.argument("target", StringArgumentType.string())
                                .then(Commands.argument("min", LongArgumentType.longArg(0L))
                                        .then(Commands.argument("max", LongArgumentType.longArg(0L))
                                                .executes(ctx -> setRule(
                                                        ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "target"),
                                                        LongArgumentType.getLong(ctx, "min"),
                                                        LongArgumentType.getLong(ctx, "max"),
                                                        1.0D))
                                                .then(Commands.argument("chance", DoubleArgumentType.doubleArg(0.0D, 1.0D))
                                                        .executes(ctx -> setRule(
                                                                ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "target"),
                                                                LongArgumentType.getLong(ctx, "min"),
                                                                LongArgumentType.getLong(ctx, "max"),
                                                                DoubleArgumentType.getDouble(ctx, "chance"))))))))
                .then(Commands.literal("remove")
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.argument("ruleId", StringArgumentType.word())
                                .executes(ctx -> {
                                    String id = StringArgumentType.getString(ctx, "ruleId");
                                    MobDropConfigData next = MobDropConfigManager.get().copy();
                                    boolean removed = next.rules.removeIf(r -> r.id.equals(id) || r.target.equalsIgnoreCase(id));
                                    if (!removed) {
                                        ctx.getSource().sendFailure(Component.translatable("msg.module_shop_mobdrop.rule_not_found", id));
                                        return 0;
                                    }
                                    MobDropConfigManager.save(next);
                                    MobDropManager.broadcastSync(ctx.getSource().getServer());
                                    ctx.getSource().sendSuccess(() -> Component.translatable(
                                            "msg.module_shop_mobdrop.rule_deleted", id
                                    ).withStyle(ChatFormatting.GREEN), true);
                                    return 1;
                                })))
                .then(Commands.literal("death")
                        .then(Commands.literal("status")
                                .executes(ctx -> {
                                    DeathLossConfig dl = MobDropConfigManager.get().deathLoss;
                                    String star = MobDropManager.starCurrencyName();
                                    ctx.getSource().sendSuccess(() -> Component.translatable(
                                            "msg.module_shop_mobdrop.cmd_death_status",
                                            onOff(dl.enabled),
                                            describeDeathRule(dl, star),
                                            dl.protectedBalance,
                                            star,
                                            onOff(dl.respectKeepInventory),
                                            onOff(dl.onlyPvp),
                                            dl.pvpTransferToKiller ? (Math.round(dl.pvpTransferRatio * 100.0D) + "%") : "关",
                                            dl.cooldownSeconds
                                    ).withStyle(ChatFormatting.AQUA), false);
                                    return 1;
                                }))
                        .then(Commands.literal("toggle")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .executes(ctx -> toggleDeathLoss(ctx.getSource(), !MobDropConfigManager.get().deathLoss.enabled))
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(ctx -> toggleDeathLoss(ctx.getSource(), BoolArgumentType.getBool(ctx, "enabled")))))
                        .then(Commands.literal("mode")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.literal("percent")
                                        .then(Commands.argument("percent", DoubleArgumentType.doubleArg(0.0D, 100.0D))
                                                .executes(ctx -> setDeathPercent(ctx.getSource(),
                                                        DoubleArgumentType.getDouble(ctx, "percent"), 0L, 0L))
                                                .then(Commands.argument("minLoss", LongArgumentType.longArg(0L))
                                                        .executes(ctx -> setDeathPercent(ctx.getSource(),
                                                                DoubleArgumentType.getDouble(ctx, "percent"),
                                                                LongArgumentType.getLong(ctx, "minLoss"), 0L))
                                                        .then(Commands.argument("maxLoss", LongArgumentType.longArg(0L))
                                                                .executes(ctx -> setDeathPercent(ctx.getSource(),
                                                                        DoubleArgumentType.getDouble(ctx, "percent"),
                                                                        LongArgumentType.getLong(ctx, "minLoss"),
                                                                        LongArgumentType.getLong(ctx, "maxLoss")))))))
                                .then(Commands.literal("fixed")
                                        .then(Commands.argument("amount", LongArgumentType.longArg(0L))
                                                .executes(ctx -> {
                                                    MobDropConfigData next = MobDropConfigManager.get().copy();
                                                    next.deathLoss.mode = "FIXED";
                                                    next.deathLoss.fixedAmount = LongArgumentType.getLong(ctx, "amount");
                                                    MobDropConfigManager.save(next);
                                                    MobDropManager.broadcastSync(ctx.getSource().getServer());
                                                    ctx.getSource().sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                                                            .withStyle(ChatFormatting.GREEN), true);
                                                    return 1;
                                                })))
                                .then(Commands.literal("range")
                                        .then(Commands.argument("minLoss", LongArgumentType.longArg(0L))
                                                .then(Commands.argument("maxLoss", LongArgumentType.longArg(0L))
                                                        .executes(ctx -> {
                                                            MobDropConfigData next = MobDropConfigManager.get().copy();
                                                            next.deathLoss.mode = "RANGE";
                                                            next.deathLoss.minLoss = LongArgumentType.getLong(ctx, "minLoss");
                                                            next.deathLoss.maxLoss = LongArgumentType.getLong(ctx, "maxLoss");
                                                            MobDropConfigManager.save(next);
                                                            MobDropManager.broadcastSync(ctx.getSource().getServer());
                                                            ctx.getSource().sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                                                                    .withStyle(ChatFormatting.GREEN), true);
                                                            return 1;
                                                        })))))
                        .then(Commands.literal("protect")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument("balance", LongArgumentType.longArg(0L))
                                        .executes(ctx -> {
                                            MobDropConfigData next = MobDropConfigManager.get().copy();
                                            next.deathLoss.protectedBalance = LongArgumentType.getLong(ctx, "balance");
                                            MobDropConfigManager.save(next);
                                            MobDropManager.broadcastSync(ctx.getSource().getServer());
                                            ctx.getSource().sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                                                    .withStyle(ChatFormatting.GREEN), true);
                                            return 1;
                                        })))
                        .then(Commands.literal("pvp")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument("transfer", BoolArgumentType.bool())
                                        .executes(ctx -> setDeathPvp(ctx.getSource(),
                                                BoolArgumentType.getBool(ctx, "transfer"), -1.0D))
                                        .then(Commands.argument("ratioPercent", DoubleArgumentType.doubleArg(0.0D, 100.0D))
                                                .executes(ctx -> setDeathPvp(ctx.getSource(),
                                                        BoolArgumentType.getBool(ctx, "transfer"),
                                                        DoubleArgumentType.getDouble(ctx, "ratioPercent"))))))
                        .then(Commands.literal("onlypvp")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(ctx -> {
                                            MobDropConfigData next = MobDropConfigManager.get().copy();
                                            next.deathLoss.onlyPvp = BoolArgumentType.getBool(ctx, "enabled");
                                            MobDropConfigManager.save(next);
                                            MobDropManager.broadcastSync(ctx.getSource().getServer());
                                            ctx.getSource().sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                                                    .withStyle(ChatFormatting.GREEN), true);
                                            return 1;
                                        })))
                        .then(Commands.literal("keepinv")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument("respect", BoolArgumentType.bool())
                                        .executes(ctx -> {
                                            MobDropConfigData next = MobDropConfigManager.get().copy();
                                            next.deathLoss.respectKeepInventory = BoolArgumentType.getBool(ctx, "respect");
                                            MobDropConfigManager.save(next);
                                            MobDropManager.broadcastSync(ctx.getSource().getServer());
                                            ctx.getSource().sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                                                    .withStyle(ChatFormatting.GREEN), true);
                                            return 1;
                                        })))
                        .then(Commands.literal("cooldown")
                                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(0, 86_400))
                                        .executes(ctx -> {
                                            MobDropConfigData next = MobDropConfigManager.get().copy();
                                            next.deathLoss.cooldownSeconds = IntegerArgumentType.getInteger(ctx, "seconds");
                                            MobDropConfigManager.save(next);
                                            MobDropManager.broadcastSync(ctx.getSource().getServer());
                                            ctx.getSource().sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                                                    .withStyle(ChatFormatting.GREEN), true);
                                            return 1;
                                        })))));
    }

    private static int toggleEnabled(CommandSourceStack src, boolean value) {
        MobDropConfigData next = MobDropConfigManager.get().copy();
        next.enabled = value;
        MobDropConfigManager.save(next);
        MobDropManager.broadcastSync(src.getServer());
        src.sendSuccess(() -> Component.translatable(
                "msg.module_shop_mobdrop.toggled_enabled",
                Component.translatable(value ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off")
        ).withStyle(value ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int toggleAntiFarm(CommandSourceStack src, boolean value) {
        MobDropConfigData next = MobDropConfigManager.get().copy();
        next.antiFarm.enabled = value;
        MobDropConfigManager.save(next);
        MobDropManager.broadcastSync(src.getServer());
        src.sendSuccess(() -> Component.translatable(
                "msg.module_shop_mobdrop.toggled_antifarm",
                Component.translatable(value ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off")
        ).withStyle(value ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int setRule(CommandSourceStack src, String target, long min, long max, double chance) {
        MobDropRule rule = new MobDropRule("", target, "", min, max, chance, -1.0D, true, false, 20);
        rule.sanitize();
        if (rule.target.isEmpty()) {
            src.sendFailure(Component.translatable("gui.module_shop_mobdrop.err_target_empty"));
            return 0;
        }
        MobDropConfigData next = MobDropConfigManager.get().copy();
        boolean replaced = false;
        for (int i = 0; i < next.rules.size(); i++) {
            if (next.rules.get(i).target.equalsIgnoreCase(rule.target)) {
                rule.id = next.rules.get(i).id;
                next.rules.set(i, rule);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            next.rules.add(0, rule);
        }
        MobDropConfigManager.save(next);
        MobDropManager.broadcastSync(src.getServer());
        src.sendSuccess(() -> Component.translatable(
                "msg.module_shop_mobdrop.rule_saved",
                rule.target, rule.minAmount, rule.maxAmount, Math.round(rule.chance * 100.0D)
        ).withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int toggleDeathLoss(CommandSourceStack src, boolean value) {
        MobDropConfigData next = MobDropConfigManager.get().copy();
        next.deathLoss.enabled = value;
        MobDropConfigManager.save(next);
        MobDropManager.broadcastSync(src.getServer());
        src.sendSuccess(() -> Component.translatable(
                "msg.module_shop_mobdrop.toggled_death_loss",
                Component.translatable(value ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off")
        ).withStyle(value ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int setDeathPercent(CommandSourceStack src, double percent, long minLoss, long maxLoss) {
        MobDropConfigData next = MobDropConfigManager.get().copy();
        next.deathLoss.mode = "PERCENT";
        next.deathLoss.percent = percent;
        next.deathLoss.minLoss = minLoss;
        next.deathLoss.maxLoss = maxLoss;
        MobDropConfigManager.save(next);
        MobDropManager.broadcastSync(src.getServer());
        src.sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                .withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static int setDeathPvp(CommandSourceStack src, boolean transfer, double ratioPercent) {
        MobDropConfigData next = MobDropConfigManager.get().copy();
        next.deathLoss.pvpTransferToKiller = transfer;
        if (ratioPercent >= 0.0D) {
            next.deathLoss.pvpTransferRatio = ratioPercent / 100.0D;
        }
        MobDropConfigManager.save(next);
        MobDropManager.broadcastSync(src.getServer());
        src.sendSuccess(() -> Component.translatable("msg.module_shop_mobdrop.death_saved")
                .withStyle(ChatFormatting.GREEN), true);
        return 1;
    }

    private static String describeDeathRule(DeathLossConfig dl, String star) {
        return switch (DeathLossEngine.LossMode.parse(dl.mode)) {
            case FIXED -> "固定 " + dl.fixedAmount + " " + star;
            case RANGE -> "区间 " + dl.minLoss + "~" + dl.maxLoss + " " + star;
            case PERCENT -> {
                String base = formatPercent(dl.percent) + "%";
                if (dl.minLoss > 0L || dl.maxLoss > 0L) {
                    base += " (保底:" + dl.minLoss + " 封顶:" + (dl.maxLoss > 0L ? dl.maxLoss : "无") + ")";
                }
                yield base;
            }
        };
    }

    private static String formatPercent(double pct) {
        if (Math.abs(pct - Math.rint(pct)) < 1e-6) {
            return String.valueOf((long) Math.rint(pct));
        }
        return String.format(java.util.Locale.ROOT, "%.2f", pct).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String onOff(boolean v) {
        return v ? "开" : "关";
    }
}
