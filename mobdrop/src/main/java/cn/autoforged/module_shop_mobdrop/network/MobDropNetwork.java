package cn.autoforged.module_shop_mobdrop.network;

import cn.autoforged.module_shop_mobdrop.MobDropMod;
import cn.autoforged.module_shop_mobdrop.server.MobDropManager;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 两个通用 NBT 通道包（C2S {@link Request} 与 S2C {@link Response}，Forge 1.20.1 SimpleChannel）。
 * 客户端处理类仅在 DistExecutor lambda 中引用，确保专用服务器绝不加载客户端类。
 */
public final class MobDropNetwork {
    private static final String PROTOCOL_VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(new ResourceLocation(MobDropMod.MODID, "main"))
            .networkProtocolVersion(() -> PROTOCOL_VERSION)
            .clientAcceptedVersions(PROTOCOL_VERSION::equals)
            .serverAcceptedVersions(PROTOCOL_VERSION::equals)
            .simpleChannel();

    private MobDropNetwork() {
    }

    public record Request(CompoundTag tag) {
        static void encode(Request msg, FriendlyByteBuf buf) {
            buf.writeNbt(msg.tag() == null ? new CompoundTag() : msg.tag());
        }

        static Request decode(FriendlyByteBuf buf) {
            CompoundTag nbt = buf.readAnySizeNbt();
            return new Request(nbt == null ? new CompoundTag() : nbt);
        }
    }

    public record Response(CompoundTag tag) {
        static void encode(Response msg, FriendlyByteBuf buf) {
            buf.writeNbt(msg.tag() == null ? new CompoundTag() : msg.tag());
        }

        static Response decode(FriendlyByteBuf buf) {
            CompoundTag nbt = buf.readAnySizeNbt();
            return new Response(nbt == null ? new CompoundTag() : nbt);
        }
    }

    public static void register() {
        int id = 0;
        CHANNEL.messageBuilder(Request.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Request::encode)
                .decoder(Request::decode)
                .consumerMainThread(MobDropNetwork::handleRequest)
                .add();
        CHANNEL.messageBuilder(Response.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Response::encode)
                .decoder(Response::decode)
                .consumerMainThread(MobDropNetwork::handleResponse)
                .add();
    }

    private static void handleRequest(Request payload, Supplier<NetworkEvent.Context> context) {
        ServerPlayer player = context.get().getSender();
        context.get().setPacketHandled(true);
        if (player == null) {
            return;
        }
        MobDropManager.handleClientRequest(player, payload.tag());
    }

    private static void handleResponse(Response payload, Supplier<NetworkEvent.Context> context) {
        context.get().setPacketHandled(true);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> cn.autoforged.module_shop_mobdrop.client.MobDropClient.handle(payload.tag()));
    }

    public static void sendToPlayer(ServerPlayer player, CompoundTag tag) {
        if (player == null || tag == null) {
            return;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Response(tag));
    }

    public static void sendToServer(CompoundTag tag) {
        if (tag == null) {
            return;
        }
        CHANNEL.sendToServer(new Request(tag));
    }
}
