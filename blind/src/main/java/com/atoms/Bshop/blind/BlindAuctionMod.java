package com.atoms.Bshop.blind;

import cn.autoforged.module_shop.api.ApiVersion;
import com.atoms.Bshop.blind.network.BlindAuctionNetwork;
import com.atoms.Bshop.blind.server.BlindVaultServer;
import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/** 模组商店附属 · 遗迹盲仓（NeoForge 26.3 v3.7.1，适配 API 1.5.0+）。 */
@Mod(BlindAuctionMod.MODID)
public class BlindAuctionMod {
    public static final String MODID = "module_shop_blind";
    public static final Logger LOGGER = LogUtils.getLogger();

    public BlindAuctionMod(IEventBus modBus, ModContainer container) {
        checkApiVersion();
        container.registerConfig(ModConfig.Type.LOCAL, BlindAuctionConfig.COMMON_SPEC, MODID + "-common.toml");
        modBus.addListener(BlindAuctionNetwork::register);
        NeoForge.EVENT_BUS.register(new BlindVaultServer());
        if (FMLEnvironment.getDist() == Dist.CLIENT) {
            com.atoms.Bshop.blind.client.BlindAuctionClient.init(modBus);
        }
    }

    static void checkApiVersion() {
        try {
            if (!ApiVersion.atLeast(1, 5)) {
                throw new IllegalStateException("遗迹盲仓附属需要 Module-Shop >= 1.8.1 或 Module-Shop-Eco >= 2.7.1（API >= 1.5.0），当前版本："
                        + ApiVersion.describe());
            }
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "当前附属需要 Module-Shop >= 1.8.1 或 Module-Shop-Eco >= 2.7.1（API >= 1.5.0），请升级模块商店本体！", e);
        }
    }
}
