package cn.autoforged.module_shop_quest;

import cn.autoforged.module_shop.api.ApiVersion;
import cn.autoforged.module_shop_quest.config.QuestDataConfig;
import cn.autoforged.module_shop_quest.config.QuestTomlConfig;
import cn.autoforged.module_shop_quest.network.QuestNetwork;
import cn.autoforged.module_shop_quest.server.OnlineTimeService;
import cn.autoforged.module_shop_quest.server.QuestCommands;
import cn.autoforged.module_shop_quest.server.QuestEventBridge;
import cn.autoforged.module_shop_quest.server.QuestManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 星途纪行（Module Shop: Quest & Pass）Fabric 26.3 主入口类。
 * <p>
 * 严格遵循物理隔离规范：顶层绝不 import 客户端 Screen、Skija Canvas 或 AtomLib 类，
 * 确保专用服务器（Dedicated Server）零客户端依赖安全启动。
 */
public final class QuestMod implements ModInitializer {
    public static final String MODID = "module_shop_quest";
    public static final Logger LOGGER = LoggerFactory.getLogger(MODID);

    @Override
    public void onInitialize() {
        boolean apiOk;
        String apiDesc;
        try {
            apiOk = ApiVersion.atLeast(1, 9);
            apiDesc = ApiVersion.describe();
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "星途纪行附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），"
                            + "当前主模组版本过旧（缺少 ApiVersion.atLeast），请升级主模组后再启动。",
                    e);
        }
        if (!apiOk) {
            throw new IllegalStateException(
                    "星途纪行附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），当前版本："
                            + apiDesc);
        }

        QuestTomlConfig.SPEC.load();
        QuestNetwork.register();
        LOGGER.info("[{}] 已连接主模组公共 API：{}", MODID, apiDesc);
        QuestEventBridge.registerShopApiListeners();
        QuestEventBridge.registerFabricListeners();

        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(this::onServerStopping);
        ServerTickEvents.END_SERVER_TICK.register(this::onServerTick);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                QuestCommands.register(dispatcher));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                onPlayerLogin(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                onPlayerLogout(handler.getPlayer()));
    }

    private void onServerStarted(MinecraftServer server) {
        QuestTomlConfig.SPEC.load();
        QuestDataConfig.loadOrCreateAll(null);
        OnlineTimeService.resetRuntime();
        QuestEventBridge.resetRuntime();
        QuestNetwork.resetRuntime();
        QuestManager.ensureSeasonInitialized(server);
        LOGGER.info("[{}] 服务端配置与赛季状态初始化完成（当前赛季：{}）",
                MODID, QuestDataConfig.seasonPass().seasonId);
    }

    private void onServerStopping(MinecraftServer server) {
        OnlineTimeService.flushAll(server);
        OnlineTimeService.resetRuntime();
        QuestEventBridge.resetRuntime();
        QuestNetwork.resetRuntime();
    }

    private void onServerTick(MinecraftServer server) {
        if (!QuestTomlConfig.ENABLED.get()) {
            return;
        }
        OnlineTimeService.onServerTick(server);
        QuestEventBridge.onServerTick(server);
    }

    private void onPlayerLogin(ServerPlayer player) {
        if (player != null) {
            OnlineTimeService.onPlayerLogin(player);
            QuestEventBridge.onPlayerLogin(player);
            QuestManager.syncFullSnapshot(player);
        }
    }

    private void onPlayerLogout(ServerPlayer player) {
        if (player != null) {
            OnlineTimeService.onPlayerLogout(player);
            QuestEventBridge.onPlayerLogout(player);
            QuestNetwork.onPlayerLogout(player.getUUID());
        }
    }
}
