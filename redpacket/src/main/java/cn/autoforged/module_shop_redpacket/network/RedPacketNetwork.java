package cn.autoforged.module_shop_redpacket.network;

import cn.autoforged.module_shop_redpacket.RedPacketManager;
import cn.autoforged.module_shop_redpacket.RedPacketMod;
import com.mojang.serialization.JsonOps;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 两个通用 NBT 包（Fabric 26.3，服务端侧零客户端类引用）：
 * <ul>
 *     <li>C2S {@link Request}：{@code type = status}（打开发红包界面要余额）/ {@code send}（发红包）；</li>
 *     <li>S2C {@link Response}：{@code type = status / send_result / detail}。</li>
 * </ul>
 */
public final class RedPacketNetwork {
    private static volatile Consumer<CustomPacketPayload> clientSender = payload -> {};

    private RedPacketNetwork() {
    }

    public static void setClientSender(Consumer<CustomPacketPayload> sender) {
        clientSender = sender == null ? payload -> {} : sender;
    }

    public record Request(CompoundTag tag) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RedPacketMod.MODID, "request"));
        public static final StreamCodec<FriendlyByteBuf, Request> CODEC =
                ByteBufCodecs.COMPOUND_TAG.map(Request::new, Request::tag).cast();

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Response(CompoundTag tag) implements CustomPacketPayload {
        public static final Type<Response> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(RedPacketMod.MODID, "response"));
        public static final StreamCodec<FriendlyByteBuf, Response> CODEC =
                ByteBufCodecs.COMPOUND_TAG.map(Response::new, Response::tag).cast();

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void registerCommon() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (payload, context) ->
                handleRequest(payload, context.player()));
    }

    private static void handleRequest(Request payload, ServerPlayer player) {
        if (player == null) {
            return;
        }
        CompoundTag tag = payload.tag();
        switch (tag.getStringOr("type", "")) {
            case "status" -> RedPacketManager.sendStatus(player);
            case "send" -> {
                Component error = RedPacketManager.send(player, tag.getIntOr("count", 0),
                        tag.getLongOr("total", 0L), tag.getBooleanOr("lucky", false),
                        tag.getStringOr("password", ""), tag.getStringOr("greeting", ""));
                CompoundTag result = new CompoundTag();
                result.putString("type", "send_result");
                result.putBoolean("ok", error == null);
                if (error != null) {
                    String encoded;
                    try {
                        encoded = ComponentSerialization.CODEC.encodeStart(
                                player.registryAccess().createSerializationContext(JsonOps.INSTANCE), error)
                                .getOrThrow().toString();
                    } catch (Throwable ignored) {
                        encoded = error.getString();
                    }
                    result.putString("error", encoded);
                }
                sendToPlayer(player, result);
            }
            default -> {
            }
        }
    }

    public static void sendToPlayer(ServerPlayer player, CompoundTag tag) {
        if (player != null && ServerPlayNetworking.canSend(player, Response.TYPE)) {
            ServerPlayNetworking.send(player, new Response(tag));
        }
    }

    public static void sendToServer(CompoundTag tag) {
        clientSender.accept(new Request(tag));
    }
}
