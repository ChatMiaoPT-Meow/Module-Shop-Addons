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
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.server.ServerLifecycleHooks;

/** 模块商店附属 · 红包（Forge 1.20.1）。 */
@Mod(RedPacketMod.MODID)
public class RedPacketMod {
    public static final String MODID = "module_shop_redpacket";

    public RedPacketMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        checkApiVersion();
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, RedPacketConfig.SPEC);
        RedPacketNetwork.register();
        MinecraftForge.EVENT_BUS.addListener(RedPacketMod::onCommands);
        MinecraftForge.EVENT_BUS.addListener(RedPacketMod::onChat);
        MinecraftForge.EVENT_BUS.addListener(RedPacketMod::onServerTick);
        MinecraftForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> RedPacketManager.reset());
        if (FMLEnvironment.dist == Dist.CLIENT) {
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

    private static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            RedPacketManager.tick(server);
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
