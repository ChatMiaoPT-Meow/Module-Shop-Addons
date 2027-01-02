package com.atoms.Bshop.blind;

import cn.autoforged.module_shop.api.ApiVersion;
import com.atoms.Bshop.blind.network.BlindAuctionNetwork;
import com.atoms.Bshop.blind.server.BlindVaultServer;
import com.mojang.logging.LogUtils;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;

/** 模组商店附属 · 遗迹盲仓（Fabric 26.3 v3.8.0，适配 API 1.9.0）。 */
public class BlindAuctionMod implements ModInitializer {
    public static final String MODID = "module_shop_blind";
    public static final Logger LOGGER = LogUtils.getLogger();

    @Override
    public void onInitialize() {
        checkApiVersion();
        BlindAuctionConfig.init();
        BlindAuctionNetwork.registerCommon();
        BlindVaultServer.register();
    }

    static void checkApiVersion() {
        try {
            if (!ApiVersion.atLeast(1, 9)) {
                throw new IllegalStateException("遗迹盲仓附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），当前版本："
                        + ApiVersion.describe());
            }
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "当前附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），请升级模块商店本体！", e);
        }
    }
}
