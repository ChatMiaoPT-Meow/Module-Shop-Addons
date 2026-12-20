package cn.autoforged.module_shop_mobdrop.server;

import cn.autoforged.module_shop.api.ApiErrorCode;
import cn.autoforged.module_shop.api.ApiResult;
import cn.autoforged.module_shop.api.EconomyApi;
import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop.api.view.CurrencyUnit;
import cn.autoforged.module_shop_mobdrop.MobDropMod;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigManager;
import cn.autoforged.module_shop_mobdrop.data.MobDropSavedData;
import cn.autoforged.module_shop_mobdrop.data.MobDropSavedData.PlayerDropStats;
import cn.autoforged.module_shop_mobdrop.network.MobDropNetwork;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine.DeathContext;
import cn.autoforged.module_shop_mobdrop.server.PayoutAggregator.ReadyPayout;
import cn.autoforged.module_shop_mobdrop.server.PayoutAggregator.RecordSnapshot;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * 服务端核心调度器：负责聚合结算、商店经济 API 入账、客户端快照同步与管理员在线配置修改。
 */
public final class MobDropManager {
    private static final int FLUSH_CHECK_INTERVAL_TICKS = 10;
    private static final long CAP_NOTICE_COOLDOWN_MS = 10_000L;

    private static final PayoutAggregator AGGREGATOR = new PayoutAggregator();
    private static final AntiFarmTracker ANTI_FARM = new AntiFarmTracker();
    private static final DeathLossEngine DEATH_LOSS = new DeathLossEngine();
    private static final Map<UUID, Long> LAST_CAP_NOTICE_MS = new ConcurrentHashMap<>();
    private static int tickCounter = 0;

    private MobDropManager() {
    }

    public static AntiFarmTracker antiFarmTracker() {
        return ANTI_FARM;
    }

    public static DeathLossEngine deathLossEngine() {
        return DEATH_LOSS;
    }

    public static void resetRuntime() {
        AGGREGATOR.drainAll();
        ANTI_FARM.clear();
        DEATH_LOSS.clear();
        LAST_CAP_NOTICE_MS.clear();
        tickCounter = 0;
    }

    private static boolean isAdmin(ServerPlayer player) {
        return player != null && Commands.LEVEL_GAMEMASTERS.check(player.permissions());
    }

    /** 记录一笔打怪掉落并按聚合窗口入账。 */
    public static RecordSnapshot recordDrop(ServerPlayer player, long amount, String mobLabel) {
        MinecraftServer server = player.level().getServer();
        MobDropSavedData.get(server).recordDrop(player.getUUID(), amount);

        long nowMs = System.currentTimeMillis();
        MobDropConfigData cfg = MobDropConfigManager.get();
        RecordSnapshot snap = AGGREGATOR.record(player.getUUID(), amount, mobLabel, nowMs);

        if (cfg.aggregateWindowSeconds <= 0) {
            flushPlayer(server, player.getUUID());
        }
        return snap;
    }

    /** 检查是否应向玩家发送「同区块上限已触发」的限频 ActionBar 提示。 */
    public static boolean shouldSendChunkCapNotice(UUID playerId, long nowMs) {
        Long prev = LAST_CAP_NOTICE_MS.get(playerId);
        if (prev != null && (nowMs - prev) < CAP_NOTICE_COOLDOWN_MS) {
            return false;
        }
        LAST_CAP_NOTICE_MS.put(playerId, nowMs);
        return true;
    }

    public static void tick(MinecraftServer server) {
        tickCounter++;
        if (tickCounter < FLUSH_CHECK_INTERVAL_TICKS) {
            return;
        }
        tickCounter = 0;
        long windowMs = Math.max(0, MobDropConfigManager.get().aggregateWindowSeconds) * 1000L;
        List<ReadyPayout> ready = AGGREGATOR.pollReady(System.currentTimeMillis(), windowMs);
        for (ReadyPayout payout : ready) {
            settlePayout(server, payout);
        }
    }

    public static void flushPlayer(MinecraftServer server, UUID playerId) {
        ReadyPayout payout = AGGREGATOR.drainPlayer(playerId);
        if (payout != null) {
            settlePayout(server, payout);
        }
    }

    public static void flushAll(MinecraftServer server) {
        for (ReadyPayout payout : AGGREGATOR.drainAll()) {
            settlePayout(server, payout);
        }
    }

    public static void onPlayerLogout(ServerPlayer player) {
        flushPlayer(player.level().getServer(), player.getUUID());
        LAST_CAP_NOTICE_MS.remove(player.getUUID());
    }

    public static void onPlayerChangedDimension(ServerPlayer player) {
        flushPlayer(player.level().getServer(), player.getUUID());
    }

    /** 虚拟主货币（星币）显示名（动态跟随模块商店货币改名）。 */
    public static String starCurrencyName() {
        try {
            String name = ModuleShopApi.economy().currencyName();
            return (name == null || name.isBlank()) ? "星币" : name;
        } catch (Throwable ignored) {
            return "星币";
        }
    }

    /** 处理玩家真实死亡时的星币掉落扣除与可选 PvP 战利品转移。 */
    public static void handlePlayerDeath(ServerPlayer victim, ServerPlayer pvpKiller, boolean killerIsFake) {
        MinecraftServer server = victim == null ? null : victim.level().getServer();
        if (server == null) {
            return;
        }
        MobDropConfigData cfg = MobDropConfigManager.get();
        DeathLossConfig dl = cfg.deathLoss;
        if (dl == null || !dl.enabled) {
            return;
        }
        try {
            EconomyApi eco = ModuleShopApi.economy();
            long balance = eco.balance(victim.getUUID());
            boolean keepInv = Boolean.TRUE.equals(victim.level().getGameRules().get(GameRules.KEEP_INVENTORY));
            boolean creativeOrSpec = victim.isCreative() || victim.isSpectator();
            String dimId = victim.level().dimension().identifier().toString();
            UUID killerId = pvpKiller == null ? null : pvpKiller.getUUID();

            DeathContext ctx = new DeathContext(
                    victim.getUUID(),
                    balance,
                    dimId,
                    keepInv,
                    creativeOrSpec,
                    isAdmin(victim),
                    killerId,
                    killerIsFake
            );
            DeathLossEngine.Result res = DEATH_LOSS.evaluate(ctx, dl, System.currentTimeMillis(), ThreadLocalRandom.current());
            if (!res.triggered() || res.lossAmount() <= 0L) {
                return;
            }

            String starName = starCurrencyName();
            CurrencyUnit starUnit = CurrencyUnit.star(starName);
            String killerName = pvpKiller != null ? pvpKiller.getGameProfile().name() : "";
            String takeReason = (pvpKiller != null && !pvpKiller.getUUID().equals(victim.getUUID()))
                    ? "阵亡遗失（被 " + killerName + " 击败）"
                    : "阵亡遗失";

            // 使用带 CurrencyUnit.star 的重载：严格操作虚拟星币并自动推送最新商店余额快照
            ApiResult<Long> takeRes = eco.take(victim.getUUID(), starUnit, res.lossAmount(), takeReason);
            if (!takeRes.isOk()) {
                MobDropMod.LOGGER.warn("[{}] 死亡扣除星币失败：player={}, loss={}, code={}, msg={}",
                        MobDropMod.MODID, victim.getUUID(), res.lossAmount(), takeRes.code(), takeRes.message());
                return;
            }

            MobDropSavedData.get(server).recordDeathLoss(victim.getUUID(), res.lossAmount());
            long remaining = Math.max(0L, balance - res.lossAmount());

            boolean transferred = false;
            if (res.pvpTransferAmount() > 0L && pvpKiller != null && !killerIsFake) {
                String gainReason = "击败 " + victim.getGameProfile().name() + " 缴获";
                ApiResult<Long> addRes = eco.add(pvpKiller.getUUID(), starUnit, res.pvpTransferAmount(), gainReason);
                transferred = addRes.isOk();
                if (transferred && dl.sendChatNotice) {
                    pvpKiller.sendSystemMessage(Component.translatable(
                            "msg.module_shop_mobdrop.death_pvp_gain",
                            victim.getGameProfile().name(),
                            String.format("%,d", res.pvpTransferAmount()),
                            starName
                    ).withStyle(ChatFormatting.GOLD));
                }
            }

            if (dl.sendChatNotice) {
                if (transferred && pvpKiller != null) {
                    victim.sendSystemMessage(Component.translatable(
                            "msg.module_shop_mobdrop.death_lost_pvp",
                            String.format("%,d", res.lossAmount()),
                            starName,
                            pvpKiller.getGameProfile().name(),
                            String.format("%,d", remaining),
                            starName
                    ).withStyle(ChatFormatting.RED));
                } else {
                    victim.sendSystemMessage(Component.translatable(
                            "msg.module_shop_mobdrop.death_lost",
                            String.format("%,d", res.lossAmount()),
                            starName,
                            String.format("%,d", remaining),
                            starName
                    ).withStyle(ChatFormatting.RED));
                }
            }
            syncToPlayer(victim);
        } catch (Throwable t) {
            MobDropMod.LOGGER.error("[{}] 处理玩家死亡掉落星币异常：player={}", MobDropMod.MODID, victim.getUUID(), t);
        }
    }

    /** 当前附属生效货币显示名（动态跟随模块商店货币改名与实体货币设置）。 */
    public static String activeCurrencyName() {
        try {
            EconomyApi eco = ModuleShopApi.economy();
            CurrencyUnit unit = eco.activeCurrency();
            if (unit != null && unit.displayName() != null && !unit.displayName().isBlank()) {
                return unit.displayName();
            }
            String name = eco.currencyName();
            return (name == null || name.isBlank()) ? "星币" : name;
        } catch (Throwable ignored) {
            return "星币";
        }
    }

    private static void settlePayout(MinecraftServer server, ReadyPayout payout) {
        if (server == null || payout == null || payout.totalAmount() <= 0L) {
            return;
        }
        try {
            EconomyApi eco = ModuleShopApi.economy();
            ApiResult<Long> result = eco.addActive(payout.playerId(), payout.totalAmount(), payout.reason());
            if (!result.isOk()) {
                if (result.code() == ApiErrorCode.LIMIT_EXCEEDED) {
                    // 兜底：若出现满额未自动转邮件的边界场景，通过金钱邮件保证不丢钱
                    ModuleShopApi.mail().sendMoneyMail(
                            payout.playerId(),
                            payout.totalAmount(),
                            "讨伐赏金补发",
                            payout.reason()
                    );
                } else {
                    MobDropMod.LOGGER.warn("[{}] 结算打怪掉落入账失败：player={}, amount={}, code={}, msg={}",
                            MobDropMod.MODID, payout.playerId(), payout.totalAmount(), result.code(), result.message());
                }
            }
        } catch (Throwable t) {
            MobDropMod.LOGGER.error("[{}] 调用模块商店经济 API 结算异常：player={}, amount={}",
                    MobDropMod.MODID, payout.playerId(), payout.totalAmount(), t);
        }
    }

    // ---------------------------------------------------------------- 网络同步与管理操作

    public static void syncToPlayer(ServerPlayer player) {
        if (player == null) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        if (server == null) {
            return;
        }
        MobDropConfigData cfg = MobDropConfigManager.get();
        PlayerDropStats stats = MobDropSavedData.get(server).statsOf(player.getUUID());
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "snapshot");
        tag.put("config", cfg.toTag());
        tag.put("stats", stats.toTag(MobDropSavedData.currentEpochDay()));
        tag.putBoolean("isAdmin", isAdmin(player));
        tag.putString("currencyName", activeCurrencyName());
        tag.putString("starCurrencyName", starCurrencyName());
        MobDropNetwork.sendToPlayer(player, tag);
    }

    public static void broadcastSync(MinecraftServer server) {
        if (server == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            syncToPlayer(player);
        }
    }

    private static void sendNotice(ServerPlayer player, boolean ok, Component message) {
        CompoundTag tag = new CompoundTag();
        tag.putString("type", "notice");
        tag.putBoolean("ok", ok);
        tag.putString("text", message.getString());
        MobDropNetwork.sendToPlayer(player, tag);
    }

    public static void handleClientRequest(ServerPlayer player, CompoundTag tag) {
        if (player == null || tag == null) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        String type = tag.getStringOr("type", "");
        if ("sync".equals(type)) {
            syncToPlayer(player);
            return;
        }
        if (!isAdmin(player)) {
            sendNotice(player, false, Component.translatable("msg.module_shop_mobdrop.no_permission"));
            return;
        }
        switch (type) {
            case "toggle_enabled" -> {
                MobDropConfigData next = MobDropConfigManager.get().copy();
                next.enabled = tag.getBooleanOr("value", !next.enabled);
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.toggled_enabled",
                        Component.translatable(next.enabled ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off")));
            }
            case "toggle_antifarm" -> {
                MobDropConfigData next = MobDropConfigManager.get().copy();
                next.antiFarm.enabled = tag.getBooleanOr("value", !next.antiFarm.enabled);
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.toggled_antifarm",
                        Component.translatable(next.antiFarm.enabled ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off")));
            }
            case "toggle_death_loss" -> {
                MobDropConfigData next = MobDropConfigManager.get().copy();
                next.deathLoss.enabled = tag.getBooleanOr("value", !next.deathLoss.enabled);
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.toggled_death_loss",
                        Component.translatable(next.deathLoss.enabled ? "gui.module_shop_mobdrop.status_on" : "gui.module_shop_mobdrop.status_off")));
            }
            case "save_death_settings" -> {
                MobDropConfigData next = MobDropConfigManager.get().copy();
                DeathLossConfig dl = next.deathLoss;
                dl.enabled = tag.getBooleanOr("enabled", false);
                dl.mode = tag.getStringOr("mode", "PERCENT");
                dl.percent = tag.getDoubleOr("percent", 10.0D);
                dl.fixedAmount = tag.getLongOr("fixedAmount", 50L);
                dl.minLoss = tag.getLongOr("minLoss", 0L);
                dl.maxLoss = tag.getLongOr("maxLoss", 0L);
                dl.protectedBalance = tag.getLongOr("protectedBalance", 0L);
                dl.respectKeepInventory = tag.getBooleanOr("respectKeepInventory", true);
                dl.onlyPvp = tag.getBooleanOr("onlyPvp", false);
                dl.pvpTransferToKiller = tag.getBooleanOr("pvpTransferToKiller", false);
                dl.pvpTransferRatio = tag.getDoubleOr("pvpTransferRatio", 1.0D);
                dl.exemptCreativeSpectator = tag.getBooleanOr("exemptCreativeSpectator", true);
                dl.exemptOps = tag.getBooleanOr("exemptOps", false);
                dl.cooldownSeconds = tag.getIntOr("cooldownSeconds", 0);
                dl.sendChatNotice = tag.getBooleanOr("sendChatNotice", true);
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.death_saved"));
            }
            case "save_settings" -> {
                MobDropConfigData next = MobDropConfigManager.get().copy();
                next.enabled = tag.getBooleanOr("enabled", true);
                next.showActionBar = tag.getBooleanOr("showActionBar", true);
                next.aggregateWindowSeconds = tag.getIntOr("aggregateWindowSeconds", 3);
                next.defaultLootingBonusPerLevel = tag.getDoubleOr("defaultLootingBonusPerLevel", 0.15D);
                next.antiFarm.enabled = tag.getBooleanOr("antiFarmEnabled", true);
                next.antiFarm.blockSpawnerMobs = tag.getBooleanOr("blockSpawnerMobs", true);
                next.antiFarm.blockFakePlayers = tag.getBooleanOr("blockFakePlayers", true);
                next.antiFarm.requireDirectPlayerKill = tag.getBooleanOr("requireDirectPlayerKill", true);
                next.antiFarm.chunkDiminishingEnabled = tag.getBooleanOr("chunkDiminishingEnabled", true);
                next.antiFarm.exemptBossFromChunkLimit = tag.getBooleanOr("exemptBossFromChunkLimit", true);
                next.antiFarm.chunkWindowSeconds = tag.getIntOr("chunkWindowSeconds", 300);
                next.antiFarm.chunkFullKills = tag.getIntOr("chunkFullKills", 20);
                next.antiFarm.chunkMaxKills = tag.getIntOr("chunkMaxKills", 40);
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.saved"));
            }
            case "upsert_rule" -> {
                MobDropRule incoming = MobDropRule.fromTag(tag.getCompoundOrEmpty("rule"));
                if (incoming.target.isEmpty()) {
                    sendNotice(player, false, Component.translatable("gui.module_shop_mobdrop.err_target_empty"));
                    return;
                }
                MobDropConfigData next = MobDropConfigManager.get().copy();
                String editId = tag.getStringOr("editId", "");
                boolean updated = false;
                if (!editId.isBlank()) {
                    for (int i = 0; i < next.rules.size(); i++) {
                        if (next.rules.get(i).id.equals(editId)) {
                            incoming.id = editId;
                            next.rules.set(i, incoming);
                            updated = true;
                            break;
                        }
                    }
                }
                if (!updated) {
                    // 若未指定 editId 但已有同 target 规则，直接原地更新以防重复冗余
                    for (int i = 0; i < next.rules.size(); i++) {
                        if (next.rules.get(i).target.equalsIgnoreCase(incoming.target)) {
                            incoming.id = next.rules.get(i).id;
                            next.rules.set(i, incoming);
                            updated = true;
                            break;
                        }
                    }
                }
                if (!updated) {
                    next.rules.add(0, incoming);
                }
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.rule_saved",
                        incoming.target, incoming.minAmount, incoming.maxAmount, Math.round(incoming.chance * 100.0D)));
            }
            case "toggle_rule" -> {
                String ruleId = tag.getStringOr("ruleId", "");
                MobDropConfigData next = MobDropConfigManager.get().copy();
                boolean found = false;
                for (MobDropRule r : next.rules) {
                    if (r.id.equals(ruleId)) {
                        r.enabled = !r.enabled;
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    sendNotice(player, false, Component.translatable("msg.module_shop_mobdrop.rule_not_found", ruleId));
                    return;
                }
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.saved"));
            }
            case "delete_rule" -> {
                String ruleId = tag.getStringOr("ruleId", "");
                MobDropConfigData next = MobDropConfigManager.get().copy();
                boolean removed = next.rules.removeIf(r -> r.id.equals(ruleId));
                if (!removed) {
                    sendNotice(player, false, Component.translatable("msg.module_shop_mobdrop.rule_not_found", ruleId));
                    return;
                }
                MobDropConfigManager.save(next);
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.rule_deleted", ruleId));
            }
            case "reload" -> {
                MobDropConfigData loaded = MobDropConfigManager.loadOrCreate();
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.reloaded", loaded.rules.size()));
            }
            case "reset" -> {
                MobDropConfigManager.resetToDefault();
                ANTI_FARM.clear();
                DEATH_LOSS.clear();
                broadcastSync(server);
                sendNotice(player, true, Component.translatable("msg.module_shop_mobdrop.reset_done"));
            }
            default -> {
            }
        }
    }
}
