package cn.autoforged.module_shop_redpacket;

import cn.autoforged.module_shop_redpacket.network.RedPacketNetwork;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** 模块商店附属 · 红包（Fabric 26.3 v1.4.0，服务端侧零客户端类引用）。 */
public class RedPacketMod implements ModInitializer {
    public static final String MODID = "module_shop_redpacket";

    @Override
    public void onInitialize() {
        checkApiVersion();
        RedPacketConfig.init();
        RedPacketNetwork.registerCommon();
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, env) -> registerCommands(dispatcher));
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            // 口令红包：聊天内容正好等于某个有效口令 → 领取（聊天照常发出，像群里发口令一样）。
            if (sender != null && message != null) {
                RedPacketManager.onChat(sender, message.signedContent());
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(RedPacketManager::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> RedPacketManager.reset());
    }

    static void checkApiVersion() {
        try {
            if (!cn.autoforged.module_shop.api.ApiVersion.atLeast(1, 9)) {
                throw new IllegalStateException("红包附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），当前版本："
                        + cn.autoforged.module_shop.api.ApiVersion.describe());
            }
        } catch (LinkageError e) {
            throw new IllegalStateException(
                    "当前附属需要 Module-Shop >= 2.1.0（API >= 1.9.0），请升级模块商店本体！", e);
        }
    }

    private static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("redpacket")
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
