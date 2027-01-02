package cn.autoforged.module_shop_redpacket;

import cn.autoforged.module_shop_redpacket.data.RedPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;

/**
 * Optional soft-dependency bridge to AtomChat 0.10.0+ Share Card API.
 *
 * <p>Uses cached reflection so {@code module_shop_redpacket} compiles and runs
 * cleanly even when AtomChat is absent or older than 0.10.0.
 */
public final class AtomChatRedPacketBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("module_shop_redpacket");
    private static volatile boolean resolved;
    private static Method sendRedPacketWithSourceMethod;
    private static Method sendRedPacketMethod;
    private static Method updateStateMethod;
    private static volatile boolean shopBrandResolved;
    private static Method shopDataGetMethod;
    private static java.lang.reflect.Field sidebarLayoutField;
    private static Method sidebarShopTitleMethod;

    private AtomChatRedPacketBridge() {
    }

    private static void ensureResolved() {
        if (resolved) return;
        resolved = true;
        try {
            if (!isAtomChatLoaded()) {
                return;
            }
            Class<?> cls = Class.forName("com.atom.chat.api.card.AtomChatCards");
            try {
                sendRedPacketWithSourceMethod = cls.getMethod("sendRedPacket",
                        MinecraftServer.class, ServerPlayer.class,
                        String.class, String.class, String.class,
                        boolean.class, boolean.class, String.class,
                        int.class, int.class, String.class,
                        String.class, boolean.class, String.class, Component.class);
            } catch (NoSuchMethodException ignored) {
                sendRedPacketWithSourceMethod = null;
            }
            sendRedPacketMethod = cls.getMethod("sendRedPacket",
                    MinecraftServer.class, ServerPlayer.class,
                    String.class, String.class, String.class,
                    boolean.class, boolean.class, String.class,
                    int.class, int.class, String.class,
                    String.class, boolean.class, Component.class);
            updateStateMethod = cls.getMethod("updateRedPacketState",
                    MinecraftServer.class, ServerPlayer.class,
                    String.class, boolean.class, String.class, String.class, String.class);
            LOGGER.info("Detected AtomChat ShareCard API; red packet chat cards enabled");
        } catch (Throwable ignored) {
            sendRedPacketMethod = null;
            updateStateMethod = null;
        }
    }

    private static boolean isAtomChatLoaded() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            return loader != null && loader.isModLoaded("atomchat");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isAvailable() {
        ensureResolved();
        return sendRedPacketMethod != null && updateStateMethod != null;
    }

    /**
     * Broadcasts a red packet as a rich AtomChat card (with automatic vanilla
     * fallback for players without AtomChat). Returns {@code false} if AtomChat
     * ShareCard API is unavailable so caller falls back to vanilla broadcast.
     */
    public static boolean sendPacket(MinecraftServer server, ServerPlayer sender,
                                     RedPacket packet, String currency, String greeting,
                                     Component vanillaFallback) {
        if (!isAvailable() || server == null || packet == null) {
            return false;
        }
        try {
            String typeLabel = packet.lucky ? "拼手气红包" : "普通红包";
            String status = packet.hasPassword()
                    ? typeLabel + " · 口令：" + packet.password
                    : typeLabel + " · 点击领取";
            String click = packet.hasPassword() ? packet.password : "/redpacket claim " + packet.id;
            if (sendRedPacketWithSourceMethod != null) {
                String sourceLabel = resolveShopSourceLabel(server);
                sendRedPacketWithSourceMethod.invoke(null,
                        server, sender,
                        packet.id, greeting, status,
                        packet.lucky, packet.hasPassword(), packet.password,
                        packet.claims.size(), packet.count, currency,
                        click, packet.hasPassword(), sourceLabel, vanillaFallback);
            } else {
                sendRedPacketMethod.invoke(null,
                        server, sender,
                        packet.id, greeting, status,
                        packet.lucky, packet.hasPassword(), packet.password,
                        packet.claims.size(), packet.count, currency,
                        click, packet.hasPassword(), vanillaFallback);
            }
            return true;
        } catch (Throwable t) {
            LOGGER.warn("AtomChat red packet card broadcast failed, falling back to vanilla chat", t);
            return false;
        }
    }

    /** Updates live card state for a claimer + remaining online players after a claim. */
    public static void onClaimed(MinecraftServer server, ServerPlayer claimer,
                                 RedPacket packet, long claimedAmount, String currency) {
        if (!isAvailable() || server == null || packet == null) return;
        String detailCmd = "/redpacket info " + packet.id;
        // Dim immediately for the player who just claimed it
        if (claimer != null) {
            updateState(server, claimer, packet.id, true,
                    "已领取 · " + claimedAmount + " " + currency + "（点看详情）",
                    "已领取", detailCmd);
        }
        int remaining = packet.pending.size();
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (claimer != null && other.getUUID().equals(claimer.getUUID())) continue;
            if (packet.claimOf(other.getUUID()) != null) continue; // Keep their own claimed amount
            if (packet.finished || remaining <= 0) {
                updateState(server, other, packet.id, true,
                        "红包已被抢光 · 点看手气最佳", "已领完", detailCmd);
            } else {
                String typeLabel = packet.lucky ? "拼手气红包" : "普通红包";
                String status = packet.hasPassword()
                        ? typeLabel + " · 口令：" + packet.password
                        : typeLabel + " · 点击领取";
                updateState(server, other, packet.id, false,
                        status, "剩余 " + remaining + "/" + packet.count, null);
            }
        }
    }

    /** Syncs dimmed state for a player clicking an already-claimed / empty / expired packet. */
    public static void syncTerminalStateFor(ServerPlayer player, RedPacket packet,
                                            String statusText, String badgeText) {
        if (!isAvailable() || player == null || packet == null) return;
        updateState(player.level().getServer(), player, packet.id, true,
                statusText, badgeText, "/redpacket info " + packet.id);
    }

    /** Dims expired packets for all online players who did not claim them. */
    public static void onExpired(MinecraftServer server, RedPacket packet) {
        if (!isAvailable() || server == null || packet == null) return;
        String detailCmd = "/redpacket info " + packet.id;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (packet.claimOf(player.getUUID()) != null) continue;
            updateState(server, player, packet.id, true,
                    "红包已过期 · 点看详情", "已过期", detailCmd);
        }
    }

    /** Reads Module-Shop's custom brand title on the server via safe reflection (falls back to "模块商店 · 红包"). */
    private static String resolveShopSourceLabel(MinecraftServer server) {
        try {
            if (!shopBrandResolved) {
                shopBrandResolved = true;
                Class<?> dataCls = Class.forName("cn.autoforged.module_shop.data.ShopSavedData");
                shopDataGetMethod = dataCls.getMethod("get", MinecraftServer.class);
                sidebarLayoutField = dataCls.getField("sidebarLayout");
                sidebarShopTitleMethod = sidebarLayoutField.getType().getMethod("shopTitle");
            }
            if (shopDataGetMethod != null && sidebarLayoutField != null && sidebarShopTitleMethod != null) {
                Object savedData = shopDataGetMethod.invoke(null, server);
                if (savedData != null) {
                    Object layout = sidebarLayoutField.get(savedData);
                    if (layout != null) {
                        Object title = sidebarShopTitleMethod.invoke(layout);
                        if (title instanceof String s) {
                            String trimmed = s.replaceAll("§.", "").trim();
                            if (!trimmed.isEmpty()) {
                                if (trimmed.length() > 20) trimmed = trimmed.substring(0, 20);
                                return trimmed + " · 红包";
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "模块商店 · 红包";
    }

    private static void updateState(MinecraftServer server, ServerPlayer target,
                                    String packetId, boolean dimmed,
                                    String statusText, String badgeText, String overrideClick) {
        try {
            updateStateMethod.invoke(null, server, target, packetId, dimmed, statusText, badgeText, overrideClick);
        } catch (Throwable ignored) {
        }
    }
}
