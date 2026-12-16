package cn.autoforged.module_shop_mobdrop.client;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;

/**
 * 开发期实机 UI 巡检钩子（仅在 {@code -Dmobdrop.tour=true} 时启用，平时零开销）。
 *
 * <p>配合主模组 {@code -Pmsprops=moduleshop.uitour,moduleshop.tourquit,moduleshop.tourtabs=module_shop_mobdrop,mobdrop.tour}
 * 使用：自动下发测试指令启用死亡掉落星币，并在 1080p / 720p / 480p 三个窗口尺寸下依次截取
 * 「掉落总览 / 打怪配置 / 死亡掉落（百分比・随机区间・固定数值）」实机画面。
 */
final class MobDropTour {
    private static final StringBuilder LOG = new StringBuilder();
    private static final Set<String> COMPLETED_SIZES = new HashSet<>();

    private static int worldTicks = 0;
    private static boolean commandsSent = false;
    private static String activeSizeKey = "";
    private static int sizeStage = 0;
    private static int waitTicks = 0;

    private MobDropTour() {
    }

    static void registerIfEnabled() {
        if (!Boolean.getBoolean("mobdrop.tour")) {
            return;
        }
        MinecraftForge.EVENT_BUS.addListener(MobDropTour::onClientTick);
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        worldTicks++;

        // 在主模组 UiV2Tour 发完 /shop 后下发真实服务端指令，使实机截图展示真实同步态
        if (!commandsSent && worldTicks == 100) {
            commandsSent = true;
            mc.player.connection.sendCommand("mobdrop status");
            mc.player.connection.sendCommand("mobdrop death toggle true");
            mc.player.connection.sendCommand("mobdrop death mode percent 12.5 20 500");
            mc.player.connection.sendCommand("mobdrop death protect 100");
            mc.player.connection.sendCommand("mobdrop death pvp true 80");
            mc.player.connection.sendCommand("mobdrop death status");
            LOG.append("commandsSent at tick=").append(worldTicks).append('\n');
            flushReport(mc);
            return;
        }

        // 仅当本附属页面正在渲染时推进多页签连拍（近 200ms 内调用过 MobDropPage.render）
        if (System.currentTimeMillis() - MobDropPage.lastRenderTimeMs > 250L) {
            return;
        }

        int w = mc.getWindow().getWidth();
        int h = mc.getWindow().getHeight();
        String sizeKey = w + "x" + h;
        if (COMPLETED_SIZES.contains(sizeKey)) {
            return;
        }

        if (!sizeKey.equals(activeSizeKey)) {
            activeSizeKey = sizeKey;
            sizeStage = 0;
            waitTicks = 12;
            MobDropClientState.activeTab = 0;
            MobDropClientState.loadDraftFromConfig();
            MobDropClientState.loadDeathDraftFromConfig();
            LOG.append("begin size=").append(sizeKey)
                    .append(" gui=").append((int) mc.getWindow().getGuiScale())
                    .append(" received=").append(MobDropClientState.received)
                    .append(" isAdmin=").append(MobDropClientState.isAdmin)
                    .append(" rules=").append(MobDropClientState.rules().size())
                    .append(" deathEnabled=").append(MobDropClientState.config.deathLoss.enabled)
                    .append('\n');
            flushReport(mc);
            return;
        }

        if (waitTicks > 0) {
            waitTicks--;
            return;
        }

        switch (sizeStage) {
            case 0 -> {
                grab(mc, "mobdrop-" + sizeKey + "-0-overview");
                MobDropClientState.activeTab = 1;
                MobDropClientState.loadDraftFromConfig();
                sizeStage = 1;
                waitTicks = 8;
            }
            case 1 -> {
                grab(mc, "mobdrop-" + sizeKey + "-1-admin");
                MobDropClientState.activeTab = 2;
                MobDropClientState.loadDeathDraftFromConfig();
                MobDropClientState.deathDraftMode = "PERCENT";
                sizeStage = 2;
                waitTicks = 8;
            }
            case 2 -> {
                grab(mc, "mobdrop-" + sizeKey + "-2-death-percent");
                MobDropClientState.deathDraftMode = "RANGE";
                MobDropClientState.deathDraftMin = "20";
                MobDropClientState.deathDraftMax = "80";
                MobDropClientState.deathDraftDirty = true;
                sizeStage = 3;
                waitTicks = 8;
            }
            case 3 -> {
                grab(mc, "mobdrop-" + sizeKey + "-3-death-range");
                MobDropClientState.deathDraftMode = "FIXED";
                MobDropClientState.deathDraftFixed = "50";
                MobDropClientState.deathDraftDirty = true;
                sizeStage = 4;
                waitTicks = 8;
            }
            case 4 -> {
                grab(mc, "mobdrop-" + sizeKey + "-4-death-fixed");
                MobDropClientState.loadDeathDraftFromConfig();
                MobDropClientState.activeTab = 0;
                COMPLETED_SIZES.add(sizeKey);
                sizeStage = 5;
                flushReport(mc);
            }
            default -> {
            }
        }
    }

    private static void grab(Minecraft mc, String name) {
        File dir = new File(mc.gameDirectory, "autoshot");
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        LOG.append("shot ").append(name)
                .append(" tab=").append(MobDropClientState.activeTab)
                .append(" mode=").append(MobDropClientState.deathDraftMode)
                .append('\n');
        Screenshot.grab(dir, name + ".png", mc.getMainRenderTarget(), c -> {
        });
        flushReport(mc);
    }

    private static void flushReport(Minecraft mc) {
        try {
            File dir = new File(mc.gameDirectory, "autoshot");
            dir.mkdirs();
            Files.writeString(new File(dir, "mobdrop-tour-report.txt").toPath(), LOG.toString(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }
}
