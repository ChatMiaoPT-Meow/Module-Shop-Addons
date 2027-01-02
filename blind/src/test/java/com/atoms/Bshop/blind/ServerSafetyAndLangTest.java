package com.atoms.Bshop.blind;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 专用服字节码隔离、fabric.mod.json 校验与双语键一致性自检。 */
class ServerSafetyAndLangTest {
    private static final List<String> FORBIDDEN_CLIENT_TOKENS = List.of(
            "io/github/humbleui/skija",
            "cn/autoforged/module_shop/api/client/",
            "cn/autoforged/module_shop/client/",
            "net/minecraft/client/",
            "net/fabricmc/fabric/api/client/",
            "com/atoms/Bshop/blind/client/"
    );

    @Test
    void serverAndCommonClassesHaveNoClientBytecodeReferences() throws IOException {
        List<Path> classes = List.of(
                Path.of("build/classes/java/main/com/atoms/Bshop/blind/BlindAuctionMod.class"),
                Path.of("build/classes/java/main/com/atoms/Bshop/blind/BlindAuctionConfig.class"),
                Path.of("build/classes/java/main/com/atoms/Bshop/blind/network/BlindAuctionNetwork.class"),
                Path.of("build/classes/java/main/com/atoms/Bshop/blind/server/BlindVaultServer.class")
        );
        for (Path cls : classes) {
            assertTrue(Files.isRegularFile(cls), "Missing compiled class: " + cls.toAbsolutePath());
            String bytes = new String(Files.readAllBytes(cls), StandardCharsets.ISO_8859_1);
            for (String token : FORBIDDEN_CLIENT_TOKENS) {
                assertFalse(bytes.contains(token),
                        cls.getFileName() + " must not reference client class token: " + token);
            }
        }
    }

    @Test
    void langFilesHaveExactOneToOneKeyParity() throws IOException {
        Set<String> zh = readLangKeys("assets/module_shop_blind/lang/zh_cn.json");
        Set<String> en = readLangKeys("assets/module_shop_blind/lang/en_us.json");
        assertEquals(zh, en, "zh_cn.json and en_us.json must have identical translation keys");
        assertTrue(zh.contains("module_shop_blind.widget.title"));
        assertTrue(zh.contains("key.category.module_shop_blind.blind"));
    }

    @Test
    void fabricModJsonValidatesMetadataAndDependencies() throws IOException {
        try (InputStream in = ServerSafetyAndLangTest.class.getClassLoader().getResourceAsStream("fabric.mod.json")) {
            assertTrue(in != null, "Missing fabric.mod.json");
            JsonObject meta = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("module_shop_blind", meta.get("id").getAsString());
            assertEquals("3.8.0", meta.get("version").getAsString());
            assertTrue(meta.getAsJsonObject("depends").has("module_shop"));
            assertTrue(meta.getAsJsonObject("recommends").has("atomlib"));
        }
    }

    private static Set<String> readLangKeys(String resourcePath) throws IOException {
        try (InputStream in = ServerSafetyAndLangTest.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertTrue(in != null, "Missing resource: " + resourcePath);
            JsonObject obj = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            return obj.keySet();
        }
    }
}
