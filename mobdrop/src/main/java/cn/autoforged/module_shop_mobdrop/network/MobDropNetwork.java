package cn.autoforged.module_shop_mobdrop.network;

import cn.autoforged.module_shop_mobdrop.MobDropMod;
import cn.autoforged.module_shop_mobdrop.server.MobDropManager;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 两个通用 NBT 通道包（C2S {@link Request} 与 S2C {@link Response}，Fabric 26.3）。
 * 客户端发送器与接收器仅在 {@code MobDropClient} 注册，服务端零客户端类引用。
 */
public final class MobDropNetwork {
    private static volatile Consumer<CustomPacketPayload> clientSender;

    private MobDropNetwork() {
    }

    public static void bindClientSender(Consumer<CustomPacketPayload> sender) {
        clientSender = sender;
    }

    public record Request(CompoundTag tag) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(MobDropMod.MODID, "request"));
        public static final StreamCodec<FriendlyByteBuf, Request> CODEC =
                ByteBufCodecs.COMPOUND_TAG.map(Request::new, Request::tag).cast();

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record Response(CompoundTag tag) implements CustomPacketPayload {
        public static final Type<Response> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(MobDropMod.MODID, "response"));
        public static final StreamCodec<FriendlyByteBuf, Response> CODEC =
                ByteBufCodecs.COMPOUND_TAG.map(Response::new, Response::tag).cast();

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (player != null) {
                MobDropManager.handleClientRequest(player, payload.tag());
            }
        });
    }

    public static void sendToPlayer(ServerPlayer player, CompoundTag tag) {
        if (player != null && ServerPlayNetworking.canSend(player, Response.TYPE)) {
            ServerPlayNetworking.send(player, new Response(tag));
        }
    }

    public static void sendToServer(CompoundTag tag) {
        Consumer<CustomPacketPayload> sender = clientSender;
        if (sender != null) {
            sender.accept(new Request(tag));
        }
    }
}
