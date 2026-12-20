package cn.autoforged.module_shop_redpacket;

import cn.autoforged.module_shop_redpacket.network.RedPacketNetwork;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 模块商店附属 · 红包。 */
@Mod(RedPacketMod.MODID)
public class RedPacketMod {
    public static final String MODID = "module_shop_redpacket";

    public RedPacketMod(IEventBus modBus, ModContainer container) {
        checkApiVersion();
        container.registerConfig(ModConfig.Type.LOCAL, RedPacketConfig.SPEC, MODID + "-server.toml");
        modBus.addListener(RedPacketNetwork::register);
        NeoForge.EVENT_BUS.addListener(RedPacketMod::onCommands);
        NeoForge.EVENT_BUS.addListener(RedPacketMod::onChat);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> RedPacketManager.tick(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> RedPacketManager.reset());
        if (FMLEnvironment.getDist() == Dist.CLIENT) {
            cn.autoforged.module_shop_redpacket.client.RedPacketClient.init(modBus);
        }
    }

    static void checkApiVersion() {
        try {
            if (!cn.autoforged.module_shop.api.ApiVersion.atLeast(1, 5)) {
                throw new IllegalStateException("红包附属需要 Module-Shop >= 1.8.1 或 Module-Shop-Eco >= 2.7.1（API >= 1.5.0），当前版本："
                        + cn.autoforged.module_shop.api.ApiVersion.describe());
            }
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "当前附属需要 Module-Shop >= 1.8.1 或 Module-Shop-Eco >= 2.7.1（API >= 1.5.0），请升级模块商店本体！", e);
        }
    }

    private static void onChat(ServerChatEvent event) {
        // 口令红包：聊天内容正好等于某个有效口令 → 领取（聊天照常发出，像群里发口令一样）。
        RedPacketManager.onChat(event.getPlayer(), event.getRawText());
    }

    private static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("redpacket")
                .then(Commands.literal("claim")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(ctx -> {
                                    RedPacketManager.claim(ctx.getSource().getPlayerOrException(),
                                            StringArgumentType.getString(ctx, "id"), false);
                                    return 1;
                                })))
                .then(Commands.literal("info")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(ctx -> {
                                    RedPacketManager.sendDetail(ctx.getSource().getPlayerOrException(),
                                            StringArgumentType.getString(ctx, "id"));
                                    return 1;
                                })))
                // /redpacket send <个数> <总额> <lucky|even> [祝福语]：不开界面也能发（无口令）。
                .then(Commands.literal("send")
                        .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                .then(Commands.argument("total", LongArgumentType.longArg(1L))
                                        .then(Commands.literal("lucky")
                                                .executes(ctx -> sendCmd(ctx, true, ""))
                                                .then(Commands.argument("greeting", StringArgumentType.greedyString())
                                                        .executes(ctx -> sendCmd(ctx, true,
                                                                StringArgumentType.getString(ctx, "greeting")))))
                                        .then(Commands.literal("even")
                                                .executes(ctx -> sendCmd(ctx, false, ""))
                                                .then(Commands.argument("greeting", StringArgumentType.greedyString())
                                                        .executes(ctx -> sendCmd(ctx, false,
                                                                StringArgumentType.getString(ctx, "greeting")))))))));
    }

    private static int sendCmd(CommandContext<CommandSourceStack> ctx, boolean lucky, String greeting)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Component error = RedPacketManager.send(player, IntegerArgumentType.getInteger(ctx, "count"),
                LongArgumentType.getLong(ctx, "total"), lucky, "", greeting);
        if (error != null) {
            player.sendSystemMessage(error.copy().withStyle(ChatFormatting.RED));
            return 0;
        }
        return 1;
    }
}
