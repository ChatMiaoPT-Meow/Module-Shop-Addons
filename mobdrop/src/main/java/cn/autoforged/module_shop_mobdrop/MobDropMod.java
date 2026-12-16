package cn.autoforged.module_shop_mobdrop;

import cn.autoforged.module_shop.api.ApiVersion;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigManager;
import cn.autoforged.module_shop_mobdrop.network.MobDropNetwork;
import cn.autoforged.module_shop_mobdrop.server.MobDropCommands;
import cn.autoforged.module_shop_mobdrop.server.MobDropEventHandler;
import cn.autoforged.module_shop_mobdrop.server.MobDropManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 模块商店独立附属：打怪掉钱（Module-Shop Mob Drop · Forge 1.20.1）。
 *
 * <p>严格物理隔离客户端类，确保专用服务器（无 AtomLib）零依赖安全启动。
 */
@Mod(MobDropMod.MODID)
public final class MobDropMod {
    public static final String MODID = "module_shop_mobdrop";
    public static final Logger LOGGER = LoggerFactory.getLogger(MODID);

    public MobDropMod() {
        checkApiVersion();
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        MobDropNetwork.register();

        IEventBus gameBus = MinecraftForge.EVENT_BUS;
        MobDropEventHandler.register(gameBus);
        gameBus.addListener(this::onServerStarted);
        gameBus.addListener(this::onServerStopping);
        gameBus.addListener(this::onServerTick);
        gameBus.addListener(this::onRegisterCommands);
        gameBus.addListener(this::onPlayerLogin);
        gameBus.addListener(this::onPlayerLogout);
        gameBus.addListener(this::onPlayerChangedDimension);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            cn.autoforged.module_shop_mobdrop.client.MobDropClient.init(modBus);
        }
    }

    static void checkApiVersion() {
        try {
            if (!ApiVersion.atLeast(1, 5)) {
                throw new IllegalStateException(
                        "打怪掉钱附属需要 Module-Shop >= 1.8.0（API >= 1.5.0），当前版本："
                                + ApiVersion.describe());
            }
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "打怪掉钱附属需要 Module-Shop >= 1.8.0（API >= 1.5.0），请升级模块商店本体！", e);
        }
    }

    private void onServerStarted(ServerStartedEvent event) {
        MobDropManager.resetRuntime();
        MobDropConfigManager.loadOrCreate();
    }

    private void onServerStopping(ServerStoppingEvent event) {
        MobDropManager.flushAll(event.getServer());
        MobDropManager.resetRuntime();
    }

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MobDropManager.tick(event.getServer());
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        MobDropCommands.register(event.getDispatcher());
    }

    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MobDropManager.syncToPlayer(player);
        }
    }

    private void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MobDropManager.onPlayerLogout(player);
        }
    }

    private void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MobDropManager.onPlayerChangedDimension(player);
        }
    }
}
