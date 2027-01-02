package com.atoms.Bshop.blind.network;

import com.atoms.Bshop.blind.BlindAuctionMod;
import com.atoms.Bshop.blind.server.BlindVaultEngine;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** 附属自有网络协议（Fabric 26.3，服务端侧零客户端类引用）。客户端只发动作，服务端按玩家下发各自的快照。 */
public final class BlindAuctionNetwork {
    public static final int SET_ZONE = 0;
    public static final int SET_ROLE = 1;
    public static final int USE_TOOL = 2;
    public static final int SET_SINGLE = 4;
    public static final int START = 5;
    public static final int CANCEL_QUEUE = 6;
    public static final int BID = 7;
    public static final int LEAVE_RESULT = 8;

    private static volatile Consumer<CustomPacketPayload> clientSender = payload -> {};

    private BlindAuctionNetwork() {}

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> type(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(BlindAuctionMod.MODID, path));
    }

    public static void setClientSender(Consumer<CustomPacketPayload> sender) {
        clientSender = sender == null ? payload -> {} : sender;
    }

    public static void registerCommon() {
        PayloadTypeRegistry.serverboundPlay().register(RequestSyncPacket.TYPE, RequestSyncPacket.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ActionPacket.TYPE, ActionPacket.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SnapshotPacket.TYPE, SnapshotPacket.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ToastPacket.TYPE, ToastPacket.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(RequestSyncPacket.TYPE, (pkt, ctx) -> {
            ServerPlayer sp = ctx.player();
            if (sp != null) {
                BlindVaultEngine.syncPlayer(sp);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(ActionPacket.TYPE, (pkt, ctx) -> {
            ServerPlayer sp = ctx.player();
            if (sp == null) return;
            switch (pkt.action) {
                case SET_ZONE -> BlindVaultEngine.setZone(sp, pkt.a);
                case SET_ROLE -> BlindVaultEngine.setRole(sp, pkt.a);
                case USE_TOOL -> BlindVaultEngine.useTool(sp, pkt.a, pkt.b);
                case SET_SINGLE -> BlindVaultEngine.setSingle(sp, pkt.a == 1);
                case START -> BlindVaultEngine.startMatch(sp);
                case CANCEL_QUEUE -> BlindVaultEngine.cancelQueue(sp);
                case BID -> BlindVaultEngine.submitBid(sp, pkt.amount);
                case LEAVE_RESULT -> BlindVaultEngine.leaveResult(sp);
                default -> { }
            }
        });
    }

    public static void requestSync() {
        clientSender.accept(new RequestSyncPacket());
    }

    public static void sendAction(int action, int a, int b, long amount) {
        clientSender.accept(new ActionPacket(action, a, b, amount));
    }

    public static void sendSnapshot(ServerPlayer player, CompoundTag tag) {
        if (player != null && ServerPlayNetworking.canSend(player, SnapshotPacket.TYPE)) {
            ServerPlayNetworking.send(player, new SnapshotPacket(tag));
        }
    }

    public static void sendToast(ServerPlayer player, String message) {
        if (player != null && ServerPlayNetworking.canSend(player, ToastPacket.TYPE)) {
            ServerPlayNetworking.send(player, new ToastPacket(message));
        }
    }

    public record RequestSyncPacket() implements CustomPacketPayload {
        public static final Type<RequestSyncPacket> TYPE = BlindAuctionNetwork.type("request_sync");
        public static final StreamCodec<FriendlyByteBuf, RequestSyncPacket> CODEC =
                StreamCodec.of((buf, pkt) -> {}, buf -> new RequestSyncPacket());

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ActionPacket(int action, int a, int b, long amount) implements CustomPacketPayload {
        public static final Type<ActionPacket> TYPE = BlindAuctionNetwork.type("action");
        public static final StreamCodec<FriendlyByteBuf, ActionPacket> CODEC = StreamCodec.of(
                (buf, pkt) -> {
                    buf.writeVarInt(pkt.action);
                    buf.writeVarInt(pkt.a);
                    buf.writeVarInt(pkt.b);
                    buf.writeVarLong(pkt.amount);
                },
                buf -> new ActionPacket(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record SnapshotPacket(CompoundTag tag) implements CustomPacketPayload {
        public static final Type<SnapshotPacket> TYPE = BlindAuctionNetwork.type("snapshot");
        public static final StreamCodec<FriendlyByteBuf, SnapshotPacket> CODEC = StreamCodec.of(
                (buf, pkt) -> buf.writeNbt(pkt.tag),
                buf -> {
                    CompoundTag tag = buf.readNbt();
                    return new SnapshotPacket(tag == null ? new CompoundTag() : tag);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record ToastPacket(String message) implements CustomPacketPayload {
        public static final Type<ToastPacket> TYPE = BlindAuctionNetwork.type("toast");
        public static final StreamCodec<FriendlyByteBuf, ToastPacket> CODEC = StreamCodec.of(
                (buf, pkt) -> buf.writeUtf(pkt.message, 200), buf -> new ToastPacket(buf.readUtf(200)));

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
