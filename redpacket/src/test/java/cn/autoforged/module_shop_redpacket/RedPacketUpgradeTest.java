package cn.autoforged.module_shop_redpacket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_redpacket.data.RedPacketSplitter;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class RedPacketUpgradeTest {

    @Test
    void mainModAndServerClassesDoNotReferenceClientOrSkijaClasses() throws IOException {
        List<String> forbidden = List.of(
                "io/github/humbleui/skija",
                "api/client/ShopTheme",
                "api/client/HomeWidget",
                "api/client/HomeWidgetKit",
                "client/ui/v2/V2",
                "client/RedPacketPage",
                "client/RedPacketHomeWidget",
                "client/RedPacketDetailAtomScreen",
                "client/RedPacketClient",
                "net/fabricmc/fabric/api/client/",
                "net/minecraft/client/");
        for (Class<?> cls : List.of(
                RedPacketMod.class,
                RedPacketConfig.class,
                AtomChatRedPacketBridge.class,
                cn.autoforged.module_shop_redpacket.network.RedPacketNetwork.class)) {
            try (InputStream in = cls.getResourceAsStream(cls.getSimpleName() + ".class")) {
                assertNotNull(in, cls.getSimpleName() + ".class should be readable from classpath");
                String bytecode = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
                for (String token : forbidden) {
                    assertFalse(bytecode.contains(token),
                            "Dedicated server safety violated: " + cls.getSimpleName() + " references " + token);
                }
            }
        }
    }

    @Test
    void fabricModJsonValidatesMetadataAndDependencies() throws IOException {
        try (InputStream in = RedPacketUpgradeTest.class.getResourceAsStream("/fabric.mod.json")) {
            assertNotNull(in, "Missing fabric.mod.json");
            JsonObject meta = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("module_shop_redpacket", meta.get("id").getAsString());
            assertEquals("1.4.0", meta.get("version").getAsString());
            assertTrue(meta.getAsJsonObject("depends").has("module_shop"));
            assertTrue(meta.getAsJsonObject("recommends").has("atomlib"));
        }
    }

    @Test
    void langFilesHaveExactOneToOneKeyParity() throws IOException {
        JsonObject zh = readLang("/assets/module_shop_redpacket/lang/zh_cn.json");
        JsonObject en = readLang("/assets/module_shop_redpacket/lang/en_us.json");
        Set<String> zhKeys = new TreeSet<>(zh.keySet());
        Set<String> enKeys = new TreeSet<>(en.keySet());
        Set<String> missingInEn = zhKeys.stream().filter(k -> !enKeys.contains(k)).collect(Collectors.toSet());
        Set<String> missingInZh = enKeys.stream().filter(k -> !zhKeys.contains(k)).collect(Collectors.toSet());
        assertTrue(missingInEn.isEmpty(), "Keys missing in en_us.json: " + missingInEn);
        assertTrue(missingInZh.isEmpty(), "Keys missing in zh_cn.json: " + missingInZh);
        assertTrue(zhKeys.contains("widget.module_shop_redpacket.lobby"));
        assertTrue(zhKeys.contains("widget.module_shop_redpacket.lobby.tip"));
        assertTrue(zhKeys.contains("gui.module_shop_redpacket.copied"));
        for (String key : zhKeys) {
            JsonElement zv = zh.get(key);
            JsonElement ev = en.get(key);
            assertFalse(zv.getAsString().isBlank(), "Blank zh_cn value for " + key);
            assertFalse(ev.getAsString().isBlank(), "Blank en_us value for " + key);
        }
    }

    @Test
    void splitterPreservesExactTotalAndMinimumShare() {
        List<Long> even = RedPacketSplitter.even(100L, 6);
        assertEquals(6, even.size());
        assertEquals(100L, even.stream().mapToLong(Long::longValue).sum());
        assertTrue(even.stream().allMatch(v -> v >= 16L && v <= 17L));

        Random rng = new Random(42L);
        for (int trial = 0; trial < 50; trial++) {
            List<Long> lucky = RedPacketSplitter.lucky(500L, 10, rng);
            assertEquals(10, lucky.size());
            assertEquals(500L, lucky.stream().mapToLong(Long::longValue).sum());
            assertTrue(lucky.stream().allMatch(v -> v >= 1L));
        }
    }

    @Test
    void atomChatBridgeSignatureRemainsIntact() throws NoSuchMethodException {
        Class<AtomChatRedPacketBridge> cls = AtomChatRedPacketBridge.class;
        assertNotNull(cls.getMethod("isAvailable"));
        assertNotNull(cls.getMethod("sendPacket",
                net.minecraft.server.MinecraftServer.class,
                net.minecraft.server.level.ServerPlayer.class,
                cn.autoforged.module_shop_redpacket.data.RedPacket.class,
                String.class, String.class,
                net.minecraft.network.chat.Component.class));
        assertNotNull(cls.getMethod("onClaimed",
                net.minecraft.server.MinecraftServer.class,
                net.minecraft.server.level.ServerPlayer.class,
                cn.autoforged.module_shop_redpacket.data.RedPacket.class,
                long.class, String.class));
        assertNotNull(cls.getMethod("syncTerminalStateFor",
                net.minecraft.server.level.ServerPlayer.class,
                cn.autoforged.module_shop_redpacket.data.RedPacket.class,
                String.class, String.class));
        assertNotNull(cls.getMethod("onExpired",
                net.minecraft.server.MinecraftServer.class,
                cn.autoforged.module_shop_redpacket.data.RedPacket.class));
    }

    private static JsonObject readLang(String resourcePath) throws IOException {
        try (InputStream in = RedPacketUpgradeTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing resource: " + resourcePath);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
