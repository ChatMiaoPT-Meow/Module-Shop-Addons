package cn.autoforged.module_shop_mobdrop;

import cn.autoforged.module_shop.api.ApiVersion;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigManager;
import cn.autoforged.module_shop_mobdrop.network.MobDropNetwork;
import cn.autoforged.module_shop_mobdrop.server.MobDropCommands;
import cn.autoforged.module_shop_mobdrop.server.MobDropEventHandler;
import cn.autoforged.module_shop_mobdrop.server.MobDropManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模块商店独立附属：打怪掉钱（Module-Shop Mob Drop，Fabric 26.3）。
 *
 * <p>严格物理隔离客户端类，确保专用服务器（无 AtomLib）零依赖安全启动。
 */
public final class MobDropMod implements ModInitializer {
    public static final String MODID = "module_shop_mobdrop";
    public static final Logger LOGGER = LoggerFactory.getLogger(MODID);

    @Override
    public void onInitialize() {
        checkApiVersion();
        MobDropNetwork.register();
        MobDropEventHandler.register();

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            MobDropManager.resetRuntime();
            MobDropEventHandler.resetRuntime();
            MobDropConfigManager.loadOrCreate();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            MobDropManager.flushAll(server);
            MobDropManager.resetRuntime();
            MobDropEventHandler.resetRuntime();
        });
        ServerTickEvents.END_SERVER_TICK.register(MobDropManager::tick);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                MobDropCommands.register(dispatcher));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.player;
            if (player != null) {
                MobDropManager.syncToPlayer(player);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer player = handler.player;
            if (player != null) {
                MobDropManager.onPlayerLogout(player);
            }
        });
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> {
            if (player != null) {
                MobDropManager.onPlayerChangedDimension(player);
            }
        });
    }

    static void checkApiVersion() {
        try {
            if (!ApiVersion.atLeast(1, 9)) {
                throw new IllegalStateException(
                        "打怪掉钱附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），当前版本："
                                + ApiVersion.describe());
            }
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "打怪掉钱附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），请升级模块商店本体！", e);
        }
    }
}
