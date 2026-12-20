package cn.autoforged.module_shop_mobdrop.network;

import cn.autoforged.module_shop_mobdrop.MobDropMod;
import cn.autoforged.module_shop_mobdrop.server.MobDropManager;
import java.util.function.Consumer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * 两个通用 NBT 通道包（C2S {@link Request} 与 S2C {@link Response}）。
 * 客户端处理类与发送器仅在客户端侧绑定/lambda 中引用，确保专用服务器绝不加载客户端类。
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

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(Request.TYPE, Request.CODEC, MobDropNetwork::handleRequest);
        registrar.playToClient(Response.TYPE, Response.CODEC, MobDropNetwork::handleResponse);
    }

    private static void handleRequest(Request payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            MobDropManager.handleClientRequest(player, payload.tag());
        });
    }

    private static void handleResponse(Response payload, IPayloadContext context) {
        context.enqueueWork(() -> cn.autoforged.module_shop_mobdrop.client.MobDropClient.handle(payload.tag()));
    }

    public static void sendToPlayer(ServerPlayer player, CompoundTag tag) {
        PacketDistributor.sendToPlayer(player, new Response(tag));
    }

    public static void sendToServer(CompoundTag tag) {
        Consumer<CustomPacketPayload> sender = clientSender;
        if (sender != null) {
            sender.accept(new Request(tag));
        }
    }
}
