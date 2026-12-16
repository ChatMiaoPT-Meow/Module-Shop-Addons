package cn.autoforged.module_shop_quest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_quest.config.ConfigModels;
import cn.autoforged.module_shop_quest.config.ConfigModels.ItemRewardSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.PassLevelSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.PeriodClock;
import cn.autoforged.module_shop_quest.config.ConfigModels.QuestDefSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.QuestPoolsConfig;
import cn.autoforged.module_shop_quest.config.ConfigModels.QuestTaskType;
import cn.autoforged.module_shop_quest.config.ConfigModels.RewardBundleSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.SeasonPassConfig;
import cn.autoforged.module_shop_quest.config.ConfigModels.SubTargetState;
import cn.autoforged.module_shop_quest.config.ConfigModels.TaskTarget;
import cn.autoforged.module_shop_quest.config.QuestDataConfig;
import cn.autoforged.module_shop_quest.data.QuestSavedData;
import cn.autoforged.module_shop_quest.network.ChunkedPayloadCodec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QuestCoreLogicTest {

    @Test
    void seasonPassFormulaAndDeluxeBonusLevelsAreConsistent() {
        SeasonPassConfig cfg = QuestDataConfig.createDefaultSeasonPass();
        List<PassLevelSpec> levels = cfg.resolvedLevels();
        assertEquals(30, levels.size());

        long prev = 0L;
        for (PassLevelSpec spec : levels) {
            assertTrue(spec.requiredPoints > prev, "等级阈值应严格递增");
            prev = spec.requiredPoints;
        }

        assertEquals(0, cfg.computeLevel(0L));
        assertEquals(1, cfg.computeLevel(100L));
        assertEquals(5, cfg.computeLevel(500L));

        long curPts = 250L;
        assertEquals(2, cfg.computeLevel(curPts));
        long delta = cfg.computePointsDeltaForBonusLevels(curPts, 10);
        long boosted = curPts + delta;
        assertEquals(12, cfg.computeLevel(boosted));
    }

    @Test
    void rolloverAndArchivedSnapshotRoundTripWork() {
        SeasonPassConfig cfg = QuestDataConfig.createDefaultSeasonPass();
        assertEquals(300L, cfg.computeRolloverPoints(1000L));
        assertEquals(600L, cfg.computeRolloverPoints(5000L));

        String snap = QuestDataConfig.serializeSeasonSnapshot(cfg);
        assertFalse(snap.isBlank());
        List<PassLevelSpec> parsed = QuestDataConfig.deserializeArchivedLevels(snap);
        assertEquals(30, parsed.size());
        assertEquals(1500L, parsed.get(29).premiumReward.money);
    }

    @Test
    void questPoolRespectsSoftDepsAndSafetyFilter() {
        QuestPoolsConfig pools = QuestDataConfig.createDefaultQuestPools();
        List<QuestDefSpec> drawnWithoutAddons = QuestPoolsConfig.drawQuests(
                pools.dailyPool, 4, 0.75D, Set.of("minecraft", "module_shop"), true, new Random(42L));
        assertEquals(4, drawnWithoutAddons.size());
        for (QuestDefSpec q : drawnWithoutAddons) {
            assertTrue(q.requiredMod.isBlank()
                    || "minecraft".equals(q.requiredMod)
                    || "module_shop".equals(q.requiredMod));
        }

        assertEquals(QuestTaskType.HIGH_RISK_FORBIDDEN, QuestTaskType.fromName("STOCK_SHORT_SELL"));
        assertEquals(QuestTaskType.HIGH_RISK_FORBIDDEN, QuestTaskType.fromName("LOTTERY_TEN_PULL"));
    }

    @Test
    void periodClockAndRequestIdAreDeterministic() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        String dKey = PeriodClock.dayKey(1762819200L, shanghai, 4);
        String wKey = PeriodClock.weekKey(1762819200L, shanghai, 4, 1);
        assertNotNull(dKey);
        assertTrue(wKey.contains("-W"));

        UUID id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        String req = PeriodClock.formatRequestId("s1:test", id, "pass-deluxe", "season", "medal");
        assertEquals("quest:s1_test:123e4567-e89b-12d3-a456-426614174000:pass-deluxe:season:medal", req);
    }

    @Test
    void huge200LevelSeasonPassGzipChunkedRoundTripWorks() throws IOException {
        SeasonPassConfig huge = QuestDataConfig.createDefaultSeasonPass();
        huge.seasonId = "s_ultra_200";
        huge.seasonName = "超大 200 级压力测试赛季";
        huge.pointsRule.maxLevel = 200;
        huge.levels.clear();

        for (int lv = 1; lv <= 200; lv++) {
            List<ItemRewardSpec> freeItems = new ArrayList<>();
            List<ItemRewardSpec> premItems = new ArrayList<>();
            for (int k = 0; k < 15; k++) {
                ItemRewardSpec f = new ItemRewardSpec(
                        "minecraft:diamond_sword", 1, "星途神剑·Lv" + lv + "#" + k + "-" + UUID.randomUUID());
                f.enchantments.put("minecraft:sharpness", 5);
                f.enchantments.put("minecraft:unbreaking", 3);
                f.enchantments.put("minecraft:mending", 1);
                freeItems.add(f);

                ItemRewardSpec p = new ItemRewardSpec(
                        "minecraft:netherite_pickaxe", 1, "星辉矿镐·Lv" + lv + "#" + k + "-" + UUID.randomUUID());
                p.enchantments.put("minecraft:efficiency", 5);
                p.enchantments.put("minecraft:fortune", 3);
                p.enchantments.put("minecraft:unbreaking", 3);
                premItems.add(p);
            }
            huge.levels.add(new PassLevelSpec(
                    lv, lv * 120L, lv % 5 == 0,
                    new RewardBundleSpec(lv * 50L, 0L, freeItems),
                    new RewardBundleSpec(lv * 150L, 0L, premItems)
            ));
        }

        String passJson = QuestDataConfig.toCompactJson(huge);
        int jsonBytes = passJson.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(jsonBytes > 200_000, "200级x15附魔物品配置应远超 65535 字节（实测=" + jsonBytes + "B）");

        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("action", "admin_save_config");
        payload.put("passJson", passJson);

        byte[] compressed = ChunkedPayloadCodec.encodeStringMapCompressed(payload);
        assertTrue(compressed.length < jsonBytes / 2, "GZIP 压缩比应显著缩小载荷体积");

        List<byte[]> c2sChunks = ChunkedPayloadCodec.splitChunks(compressed, ChunkedPayloadCodec.MAX_C2S_CHUNK_BYTES);
        assertTrue(c2sChunks.size() >= 2, "超大 C2S 载荷应自动切分为多片");
        for (byte[] chunk : c2sChunks) {
            assertTrue(chunk.length <= ChunkedPayloadCodec.MAX_C2S_CHUNK_BYTES, "C2S 单片不得超过 20KB");
        }

        ChunkedPayloadCodec.ChunkAssembler assembler = new ChunkedPayloadCodec.ChunkAssembler(64, 8, 5_000L);
        byte[] merged = null;
        for (int i = 0; i < c2sChunks.size(); i += 2) {
            byte[] res = assembler.accept("player-1", 42, i, c2sChunks.size(), c2sChunks.get(i), 1_000L);
            if (merged == null) {
                merged = res;
            }
        }
        assertNull(assembler.accept("player-1", 42, 0, c2sChunks.size(), c2sChunks.get(0), 1_050L));
        assertNull(merged, "未收齐所有分片前不应返回重组结果");
        for (int i = 1; i < c2sChunks.size(); i += 2) {
            byte[] res = assembler.accept("player-1", 42, i, c2sChunks.size(), c2sChunks.get(i), 1_100L);
            if (res != null) {
                merged = res;
            }
        }
        assertNotNull(merged, "收齐所有分片后应成功重组");
        assertEquals(0, assembler.pendingCount(), "重组完成后应立即清除缓存");

        Map<String, String> decoded = ChunkedPayloadCodec.decodeStringMapCompressed(
                merged, ChunkedPayloadCodec.MAX_C2S_DECOMPRESSED_BYTES);
        assertEquals("admin_save_config", decoded.get("action"));
        assertEquals(passJson, decoded.get("passJson"));

        SeasonPassConfig reparsed = QuestDataConfig.parseSeasonPassJson(decoded.get("passJson"));
        assertEquals(200, reparsed.resolvedLevels().size());
        assertEquals(15, reparsed.resolvedLevels().get(199).premiumReward.items.size());

        List<byte[]> s2cChunks = ChunkedPayloadCodec.splitChunks(compressed, ChunkedPayloadCodec.MAX_S2C_CHUNK_BYTES);
        for (byte[] chunk : s2cChunks) {
            assertTrue(chunk.length <= ChunkedPayloadCodec.MAX_S2C_CHUNK_BYTES, "S2C 单片不得超过 240KB");
        }
        byte[] gzStr = ChunkedPayloadCodec.gzipString(passJson);
        assertEquals(passJson, ChunkedPayloadCodec.gunzipString(gzStr, ChunkedPayloadCodec.MAX_S2C_DECOMPRESSED_BYTES));

        assertNull(assembler.accept("player-2", 99, 0, 3, new byte[]{1, 2, 3}, 1_000L));
        assertEquals(1, assembler.pendingCount());
        assertNotNull(assembler.accept("player-2", 100, 0, 1, new byte[]{9}, 7_000L));
        assertEquals(0, assembler.pendingCount());
        assertThrows(IOException.class, () -> assembler.accept("player-2", 101, 5, 3, new byte[]{1}, 7_100L));
    }

    @Test
    void multiTargetQuestsBatchSubmitAndLegacyCompatibilityWork() {
        QuestDefSpec multiKill = new QuestDefSpec(
                "d_multi_hunt", "多目标狩猎", "击杀指定生物", "combat", "minecraft",
                QuestTaskType.VANILLA_KILL_MOB,
                List.of(
                        new TaskTarget("minecraft:zombie", "僵尸", 5),
                        new TaskTarget("#minecraft:skeletons", "骷髅类", 3),
                        new TaskTarget("minecraft:cow", "牛", 2)
                ),
                10,
                new RewardBundleSpec(100L, 80L, List.of())
        );
        assertEquals(10, multiKill.totalTargetCount());
        assertEquals(10, multiKill.targetCount);
        assertTrue(multiKill.hasMultiTargets());

        List<SubTargetState> killStates = SubTargetState.fromDef(multiKill);
        assertEquals(3, killStates.size());
        assertFalse(SubTargetState.allCompleted(killStates));

        assertFalse(SubTargetState.advanceAll(killStates, "minecraft:zombie_villager", Set.of("minecraft:undead"), 1, true, true));
        assertTrue(SubTargetState.advanceAll(killStates, "minecraft:zombie", Set.of("minecraft:undead"), 3, true, true));
        assertEquals(3, killStates.get(0).progress);
        assertEquals(3, SubTargetState.totalProgress(killStates));

        assertTrue(SubTargetState.advanceAll(killStates, "minecraft:stray", Set.of("minecraft:skeletons"), 3, true, true));
        assertTrue(killStates.get(1).isCompleted());
        assertFalse(SubTargetState.allCompleted(killStates));

        assertTrue(SubTargetState.advanceAll(killStates, "minecraft:cow", Set.of(), 2, true, false));
        assertTrue(killStates.get(2).isCompleted());
        assertFalse(SubTargetState.allCompleted(killStates));

        assertTrue(SubTargetState.advanceAll(killStates, "minecraft:zombie", Set.of(), 5, true, true));
        assertEquals(5, killStates.get(0).progress);
        assertEquals(10, SubTargetState.totalProgress(killStates));
        assertTrue(SubTargetState.allCompleted(killStates));

        QuestDefSpec wildcardKill = new QuestDefSpec(
                "d_any_enemy", "击杀怪物", "击杀任意敌对生物", "combat", "minecraft",
                QuestTaskType.fromName("KILL_ENTITY"), "", 2, 10, new RewardBundleSpec());
        assertEquals(QuestTaskType.VANILLA_KILL_MOB, wildcardKill.parsedType());
        List<SubTargetState> wildStates = SubTargetState.fromDef(wildcardKill);
        assertFalse(SubTargetState.advanceAll(wildStates, "minecraft:cow", Set.of(), 1, true, false));
        assertTrue(SubTargetState.advanceAll(wildStates, "minecraft:creeper", Set.of(), 2, true, true));
        assertTrue(SubTargetState.allCompleted(wildStates));

        QuestDefSpec submitDef = new QuestDefSpec(
                "d_submit_mats", "物资补给", "提交指定物资", "submit", "minecraft",
                QuestTaskType.SUBMIT_ITEM,
                List.of(
                        new TaskTarget("minecraft:iron_ingot", "铁锭", 10),
                        new TaskTarget("#minecraft:logs", "任意原木", 8)
                ),
                12,
                new RewardBundleSpec(120L, 60L, List.of())
        );
        List<SubTargetState> submitStates = SubTargetState.fromDef(submitDef);
        assertEquals(0, SubTargetState.consumeSubmittedItem(submitStates, "minecraft:dirt", Set.of(), 64, -1));
        assertEquals(4, SubTargetState.consumeSubmittedItem(submitStates, "minecraft:iron_ingot", Set.of(), 4, -1));
        assertEquals(4, submitStates.get(0).progress);
        assertFalse(SubTargetState.allCompleted(submitStates));
        assertEquals(6, SubTargetState.consumeSubmittedItem(submitStates, "minecraft:iron_ingot", Set.of(), 20, -1));
        assertEquals(8, SubTargetState.consumeSubmittedItem(submitStates, "minecraft:oak_log", Set.of("minecraft:logs"), 16, -1));
        assertTrue(SubTargetState.allCompleted(submitStates));
        assertEquals(18, SubTargetState.totalProgress(submitStates));

        String legacyJson = "{\"dailyPool\":[{\"id\":\"old_mine\",\"title\":\"旧挖矿\",\"type\":\"VANILLA_BREAK_BLOCK\",\"targetFilter\":\"_ore\",\"targetCount\":8,\"weight\":10}]}";
        QuestPoolsConfig legacyPools = QuestDataConfig.parseQuestPoolsJson(legacyJson);
        assertEquals(1, legacyPools.dailyPool.size());
        QuestDefSpec legacyDef = legacyPools.dailyPool.get(0);
        assertEquals(1, legacyDef.resolvedTargets().size());
        assertEquals("_ore", legacyDef.resolvedTargets().get(0).target);
        assertEquals(8, legacyDef.resolvedTargets().get(0).count);

        List<SubTargetState> migrated = SubTargetState.fromLegacy("_ore", 8, 5);
        assertEquals(1, migrated.size());
        assertEquals(5, migrated.get(0).progress);
        assertTrue(SubTargetState.advanceAll(migrated, "minecraft:deepslate_diamond_ore", Set.of(), 3, false, true));
        assertTrue(SubTargetState.allCompleted(migrated));

        assertEquals(QuestTaskType.VISIT_BIOME, QuestTaskType.fromName("VISIT_BIOME"));
        assertEquals(QuestTaskType.VISIT_STRUCTURE, QuestTaskType.fromName("VISIT_STRUCTURE"));
        assertEquals(QuestTaskType.VANILLA_BREAK_BLOCK, QuestTaskType.fromName("MINE_BLOCK"));
        assertEquals(QuestTaskType.VANILLA_CRAFT_ITEM, QuestTaskType.fromName("CRAFT_ITEM"));
        assertEquals("biome", QuestTaskType.VISIT_BIOME.targetKind());
        assertEquals("structure", QuestTaskType.VISIT_STRUCTURE.targetKind());
        assertEquals("entity", QuestTaskType.VANILLA_KILL_MOB.targetKind());
        assertEquals("block", QuestTaskType.VANILLA_BREAK_BLOCK.targetKind());
        assertEquals("item", QuestTaskType.SUBMIT_ITEM.targetKind());
    }

    @Test
    void itemRewardSpecAliasesTemplateEqualityAndSnbtHashWork() {
        String json = "{\"seasonId\":\"s_tacz\",\"levels\":[{\"level\":1,\"freeReward\":{\"items\":["
                + "{\"item\":\"tacz:modern_kinetic_gun\",\"count\":2,\"nbt\":\"{GunId:\\\"tacz:ak47\\\"}\"},"
                + "{\"item\":\"tacz:modern_kinetic_gun\",\"count\":1,\"componentsSnbt\":\"{GunId:\\\"tacz:m4a1\\\"}\"},"
                + "{\"item\":\"artifacts:power_glove\",\"count\":1,\"tag\":\"{Bonus:5}\"},"
                + "{\"item\":\"minecraft:potion\",\"count\":3,\"components\":\"{Potion:\\\"minecraft:healing\\\"}\"}"
                + "]}}]}";
        SeasonPassConfig parsed = QuestDataConfig.parseSeasonPassJson(json);
        List<ItemRewardSpec> items = parsed.levels.get(0).freeReward.items;
        assertEquals(4, items.size());
        assertEquals("{GunId:\"tacz:ak47\"}", items.get(0).componentsSnbt);
        assertEquals(2, items.get(0).count);
        assertEquals("{GunId:\"tacz:m4a1\"}", items.get(1).componentsSnbt);
        assertEquals("{Bonus:5}", items.get(2).componentsSnbt);
        assertTrue(items.get(3).componentsSnbt.contains("minecraft:healing"));

        ItemRewardSpec ak47 = items.get(0);
        ItemRewardSpec m4a1 = items.get(1);
        ItemRewardSpec ak47Copy = ak47.copyWithCount(1);
        assertFalse(ak47.sameStackTemplate(m4a1), "AK47 与 M4A1 绝不能判定为同一模板");
        assertTrue(ak47.sameStackTemplate(ak47Copy), "相同 GunId 的副本应判定为同一模板");
        assertEquals(1, ak47Copy.count);
        assertEquals(ak47.componentsSnbt, ak47Copy.componentsSnbt);

        ak47.stackNbtBase64 = "H4sIAAAAAAAAA0tJTQEA";
        ak47.snbtHash = ItemRewardSpec.computeSnbtHash(ak47.item, ak47.componentsSnbt);
        assertTrue(ak47.shouldUseBase64());
        ak47.componentsSnbt = "{GunId:\"tacz:hk416d\"}";
        assertFalse(ak47.shouldUseBase64(), "服主手改 componentsSnbt 后指纹失效，应优先解析手改 SNBT");
        ak47.snbtHash = ItemRewardSpec.computeSnbtHash(ak47.item, ak47.componentsSnbt);
        assertTrue(ak47.shouldUseBase64());
        ak47.item = "tacz:ammo";
        assertFalse(ak47.shouldUseBase64(), "服主手改 item 后指纹失效，应停止使用旧 Base64");
    }

    @Test
    void subtypeTaskTargetMatchesExactlyAndExcludesOtherGuns() {
        TaskTarget akTarget = new TaskTarget("tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}", "AK-47", 2);
        assertTrue(akTarget.matches("tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}"));
        assertFalse(akTarget.matches("tacz:modern_kinetic_gun{GunId:\"tacz:m4a1\"}"));
        assertFalse(akTarget.matches("tacz:modern_kinetic_gun"));
        assertFalse(akTarget.matches("tacz:ammo{AmmoId:\"tacz:762x39\"}"));

        TaskTarget anyGun = new TaskTarget("tacz:modern_kinetic_gun", "任意枪械", 1);
        assertTrue(anyGun.matches("tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}"));
        assertTrue(anyGun.matches("tacz:modern_kinetic_gun{GunId:\"tacz:m4a1\"}"));

        TaskTarget twoGuns = new TaskTarget(
                "tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}|tacz:modern_kinetic_gun{GunId:\"tacz:m4a1\"}", 2);
        assertTrue(twoGuns.matches("tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}"));
        assertTrue(twoGuns.matches("tacz:modern_kinetic_gun{GunId:\"tacz:m4a1\"}"));
        assertFalse(twoGuns.matches("tacz:modern_kinetic_gun{GunId:\"tacz:scar_h\"}"));

        List<SubTargetState> states = List.of(new SubTargetState("tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}", "AK-47", 2, 0));
        assertEquals(0, SubTargetState.consumeSubmittedItem(states, "tacz:modern_kinetic_gun{GunId:\"tacz:m4a1\"}", Set.of(), 1, -1));
        assertEquals(1, SubTargetState.consumeSubmittedItem(states, "tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}", Set.of(), 1, -1));
        assertFalse(SubTargetState.allCompleted(states));
        assertEquals(1, SubTargetState.consumeSubmittedItem(states, "tacz:modern_kinetic_gun{GunId:\"tacz:ak47\"}", Set.of(), 3, -1));
        assertTrue(SubTargetState.allCompleted(states));
    }

    @Test
    void cleanDisplayStringStripsFormattingEmojiSurrogatesAndPua() {
        assertEquals("传说步枪 AK-47", ConfigModels.cleanDisplayString("§#FFAA00§l传说步枪 §x§A§B§C§D§E§FAK-47§r"));

        String withSectionEmoji = "§\uD83D\uDD25烈焰核心";
        String cleanedEmoji = ConfigModels.cleanDisplayString(withSectionEmoji);
        assertEquals("烈焰核心", cleanedEmoji);
        for (int i = 0; i < cleanedEmoji.length(); i++) {
            assertFalse(Character.isSurrogate(cleanedEmoji.charAt(i)), "不得残留孤立代理字符");
        }

        String withPua = "\uE001\uF8FF\u200B\uFEFF"
                + new String(Character.toChars(0xF0001))
                + new String(Character.toChars(0x100001))
                + "星辉饰品\u0007★\uD83D\uDD25";
        assertEquals("星辉饰品★\uD83D\uDD25", ConfigModels.cleanDisplayString(withPua));
        assertEquals("传说之剑", ConfigModels.cleanDisplayString("\uE001 传说之剑"));
        assertEquals("第一行 第二行 第三行", ConfigModels.cleanDisplayString("第一行\r\n\t  第二行\n第三行"));
    }

    @Test
    void jsonConfigSelfHealsUtf8BomUtf16AndGb18030WithoutCorruptingBrokenFiles(@TempDir Path tempDir) throws IOException {
        String sampleJson = "{\"seasonId\":\"s_cn\",\"seasonName\":\"第一赛季·星途纪行\"}";

        Path bomFile = tempDir.resolve("season_pass_bom.json");
        byte[] utf8Bytes = sampleJson.getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[utf8Bytes.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(utf8Bytes, 0, withBom, 3, utf8Bytes.length);
        Files.write(bomFile, withBom);

        assertEquals(sampleJson, QuestDataConfig.readJsonTextWithEncodingRepair(bomFile, new ArrayList<>()));
        assertTrue(Arrays.equals(withBom, Files.readAllBytes(bomFile)), "只读解码阶段绝不能修改原文件");

        List<String> bomWarnings = new ArrayList<>();
        SeasonPassConfig parsedBom = QuestDataConfig.readJsonFileWithSafeEncodingRepair(
                bomFile, SeasonPassConfig.class, bomWarnings);
        assertEquals("第一赛季·星途纪行", parsedBom.seasonName);
        assertTrue(Files.isRegularFile(tempDir.resolve("season_pass_bom.json.bak")), "回写前必须保留 .bak 备份");
        byte[] rewrittenBom = Files.readAllBytes(bomFile);
        assertFalse(rewrittenBom.length >= 3
                && (rewrittenBom[0] & 0xFF) == 0xEF
                && (rewrittenBom[1] & 0xFF) == 0xBB
                && (rewrittenBom[2] & 0xFF) == 0xBF, "回写后不应再包含 UTF-8 BOM");

        Path utf16LeFile = tempDir.resolve("season_pass_utf16le.json");
        byte[] leBody = sampleJson.getBytes(StandardCharsets.UTF_16LE);
        byte[] withLeBom = new byte[leBody.length + 2];
        withLeBom[0] = (byte) 0xFF;
        withLeBom[1] = (byte) 0xFE;
        System.arraycopy(leBody, 0, withLeBom, 2, leBody.length);
        Files.write(utf16LeFile, withLeBom);
        SeasonPassConfig parsedLe = QuestDataConfig.readJsonFileWithSafeEncodingRepair(
                utf16LeFile, SeasonPassConfig.class, new ArrayList<>());
        assertEquals("第一赛季·星途纪行", parsedLe.seasonName);
        assertEquals(sampleJson, Files.readString(utf16LeFile, StandardCharsets.UTF_8));
        assertTrue(Files.isRegularFile(tempDir.resolve("season_pass_utf16le.json.bak")));

        Path utf16BeFile = tempDir.resolve("season_pass_utf16be.json");
        byte[] beBody = sampleJson.getBytes(StandardCharsets.UTF_16BE);
        byte[] withBeBom = new byte[beBody.length + 2];
        withBeBom[0] = (byte) 0xFE;
        withBeBom[1] = (byte) 0xFF;
        System.arraycopy(beBody, 0, withBeBom, 2, beBody.length);
        Files.write(utf16BeFile, withBeBom);
        SeasonPassConfig parsedBe = QuestDataConfig.readJsonFileWithSafeEncodingRepair(
                utf16BeFile, SeasonPassConfig.class, new ArrayList<>());
        assertEquals("第一赛季·星途纪行", parsedBe.seasonName);
        assertEquals(sampleJson, Files.readString(utf16BeFile, StandardCharsets.UTF_8));

        Path gbkFile = tempDir.resolve("season_pass_gbk.json");
        Files.write(gbkFile, sampleJson.getBytes(Charset.forName("GB18030")));
        List<String> gbkWarnings = new ArrayList<>();
        SeasonPassConfig parsedGbk = QuestDataConfig.readJsonFileWithSafeEncodingRepair(
                gbkFile, SeasonPassConfig.class, gbkWarnings);
        assertEquals("第一赛季·星途纪行", parsedGbk.seasonName);
        assertFalse(gbkWarnings.isEmpty(), "GB18030 自愈应记录告警提示");
        assertEquals(sampleJson, Files.readString(gbkFile, StandardCharsets.UTF_8), "磁盘文件应已自动修复为标准 UTF-8");
        assertTrue(Files.isRegularFile(tempDir.resolve("season_pass_gbk.json.bak")));

        Path brokenGbkFile = tempDir.resolve("broken_gbk.json");
        byte[] brokenBytes = "{\"seasonId\":\"s_bad\",\"seasonName\":\"半截损坏".getBytes(Charset.forName("GB18030"));
        Files.write(brokenGbkFile, brokenBytes);
        assertThrows(Exception.class, () -> QuestDataConfig.readJsonFileWithSafeEncodingRepair(
                brokenGbkFile, SeasonPassConfig.class, new ArrayList<>()));
        assertTrue(Arrays.equals(brokenBytes, Files.readAllBytes(brokenGbkFile)), "JSON 解析失败时绝不得覆写原文件");
        assertFalse(Files.exists(tempDir.resolve("broken_gbk.json.bak")));
    }

    @Test
    void redTeamFixesLargeNbtJsonObjectAndSubstringGuardWork() throws IOException {
        // 1. P0-1: QuestInstance 含超过 65535 字节的 componentsSnbt 与 stackNbtBase64 时通过 writeLargeString 落盘绝不抛 UTFDataFormatException
        String hugeSnbt = "{pages:[\"" + "A".repeat(72_000) + "\"]}";
        String hugeBase64 = "H4sI" + "B".repeat(72_000);
        QuestSavedData.QuestInstance inst = new QuestSavedData.QuestInstance();
        inst.id = "q_huge_nbt";
        inst.title = "超大 NBT 奖励任务";
        inst.type = QuestTaskType.SHOP_SIGN_IN.name();
        ItemRewardSpec hugeSpec = new ItemRewardSpec("minecraft:shulker_box", 1);
        hugeSpec.componentsSnbt = hugeSnbt;
        hugeSpec.stackNbtBase64 = hugeBase64;
        hugeSpec.snbtHash = ItemRewardSpec.computeSnbtHash(hugeSpec.item, hugeSpec.componentsSnbt);
        inst.fallbackReward = new RewardBundleSpec(100L, 50L, List.of(hugeSpec));

        CompoundTag savedInst = inst.toTag();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        NbtIo.writeCompressed(savedInst, baos);
        CompoundTag reloadedTag = NbtIo.readCompressed(new ByteArrayInputStream(baos.toByteArray()));
        QuestSavedData.QuestInstance restored = QuestSavedData.QuestInstance.fromTag(reloadedTag);
        assertEquals(1, restored.fallbackReward.items.size());
        assertEquals(hugeSnbt, restored.fallbackReward.items.get(0).componentsSnbt);
        assertEquals(hugeBase64, restored.fallbackReward.items.get(0).stackNbtBase64);

        // 2. P2-2: componentsSnbt / nbt 写成 JSON 对象时容错转为字符串，不炸毁整份配置
        String objNbtJson = "{\"seasonId\":\"s_obj\",\"levels\":[{\"level\":1,\"freeReward\":{\"items\":["
                + "{\"item\":\"tacz:modern_kinetic_gun\",\"count\":1,\"nbt\":{\"GunId\":\"tacz:ak47\",\"AmmoCount\":30}}"
                + "]}}]}";
        SeasonPassConfig objParsed = QuestDataConfig.parseSeasonPassJson(objNbtJson);
        assertEquals(1, objParsed.levels.get(0).freeReward.items.size());
        String snbtFromObj = objParsed.levels.get(0).freeReward.items.get(0).componentsSnbt;
        assertTrue(snbtFromObj.contains("GunId") && snbtFromObj.contains("tacz:ak47"),
                "JSON 对象形式 nbt 应安全转为 SNBT 字符串：" + snbtFromObj);

        // 3. P2-1: 旧式子串匹配只比对 actualBaseId，不误匹配花括号内子类型键名（防 "potion" 误匹配药箭）
        TaskTarget potionSub = new TaskTarget("potion", "药水", 1);
        assertTrue(potionSub.matches("minecraft:potion{Potion:\"minecraft:healing\"}"));
        assertTrue(potionSub.matches("minecraft:splash_potion{Potion:\"minecraft:swiftness\"}"));
        assertFalse(potionSub.matches("minecraft:tipped_arrow{Potion:\"minecraft:healing\"}"),
                "子串 potion 绝不能误匹配含 {Potion:...} 的药箭");

        // 4. P1-5: 附魔书 StoredEnchant 子类型精确鉴别，防止交耐久 I 书完成经验修补书任务
        TaskTarget mendingBook = new TaskTarget("minecraft:enchanted_book{StoredEnchant:\"minecraft:mending\"}", "经验修补", 1);
        assertTrue(mendingBook.matches("minecraft:enchanted_book{StoredEnchant:\"minecraft:mending\"}"));
        assertFalse(mendingBook.matches("minecraft:enchanted_book{StoredEnchant:\"minecraft:unbreaking\"}"));
        assertFalse(mendingBook.matches("minecraft:enchanted_book"));
    }
}
