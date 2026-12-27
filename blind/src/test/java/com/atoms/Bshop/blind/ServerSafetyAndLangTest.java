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

/** 专用服字节码隔离与双语键一致性自检。 */
class ServerSafetyAndLangTest {
    private static final List<String> FORBIDDEN_CLIENT_TOKENS = List.of(
            "io/github/humbleui/skija",
            "cn/autoforged/module_shop/api/client/",
            "cn/autoforged/module_shop/client/",
            "net/minecraft/client/",
            "com/atoms/Bshop/blind/client/"
    );

    @Test
    void modMainClassHasNoClientBytecodeReferences() throws IOException {
        Path cls = Path.of("build/classes/java/main/com/atoms/Bshop/blind/BlindAuctionMod.class");
        assertTrue(Files.isRegularFile(cls), "Missing compiled BlindAuctionMod.class: " + cls.toAbsolutePath());
        String bytes = new String(Files.readAllBytes(cls), StandardCharsets.ISO_8859_1);
        for (String token : FORBIDDEN_CLIENT_TOKENS) {
            assertFalse(bytes.contains(token),
                    "BlindAuctionMod.class must not reference client class token: " + token);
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

    private static Set<String> readLangKeys(String resourcePath) throws IOException {
        try (InputStream in = ServerSafetyAndLangTest.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertTrue(in != null, "Missing resource: " + resourcePath);
            JsonObject obj = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            return obj.keySet();
        }
    }
}
