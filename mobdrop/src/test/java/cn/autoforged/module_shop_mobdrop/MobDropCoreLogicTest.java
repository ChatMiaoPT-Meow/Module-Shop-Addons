package cn.autoforged.module_shop_mobdrop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.AntiFarmConfig;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.DeathLossConfig;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigManager;
import cn.autoforged.module_shop_mobdrop.server.AntiFarmTracker;
import cn.autoforged.module_shop_mobdrop.server.AntiFarmTracker.BlockReason;
import cn.autoforged.module_shop_mobdrop.server.AntiFarmTracker.KillContext;
import cn.autoforged.module_shop_mobdrop.server.AntiFarmTracker.Verdict;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine.DeathContext;
import cn.autoforged.module_shop_mobdrop.server.DeathLossEngine.SkipReason;
import cn.autoforged.module_shop_mobdrop.server.DropRuleMatcher;
import cn.autoforged.module_shop_mobdrop.server.DropRuleMatcher.EntityClass;
import cn.autoforged.module_shop_mobdrop.server.PayoutAggregator;
import cn.autoforged.module_shop_mobdrop.server.PayoutAggregator.ReadyPayout;
import cn.autoforged.module_shop_mobdrop.server.PayoutAggregator.RecordSnapshot;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/**
 * 核心纯逻辑单元测试：规则优先级匹配、区间随机与抢夺加成、多层防刷怪塔、短期聚合结算、死亡掉星币、配置往返与语言文件一致性。
 */
final class MobDropCoreLogicTest {

    @Test
    void ruleMatchingPriorityExactBeatsTagBeatsNamespaceBeatsCategory() {
        List<MobDropRule> rules = List.of(
                new MobDropRule("cat_all", "@all", "", 1, 2, 1.0, -1, true, false, 100),
                new MobDropRule("cat_mon", "@monster", "", 3, 5, 1.0, -1, true, false, 100),
                new MobDropRule("ns_cat", "cataclysm:*", "", 10, 20, 1.0, -1, true, false, 10),
                new MobDropRule("tag_boss", "#c:bosses", "", 50, 80, 1.0, -1, true, true, 1),
                new MobDropRule("exact_ignis", "cataclysm:ignis", "", 300, 400, 1.0, -1, true, true, 0),
                new MobDropRule("disabled_exact", "minecraft:zombie", "", 999, 999, 1.0, -1, false, false, 999)
        );

        MobDropRule r1 = DropRuleMatcher.match("cataclysm:ignis", Set.of("c:bosses"), true, EntityClass.MONSTER, rules);
        assertNotNull(r1);
        assertEquals("exact_ignis", r1.id);

        MobDropRule r2 = DropRuleMatcher.match("cataclysm:leviathan", Set.of("c:bosses"), true, EntityClass.MONSTER, rules);
        assertNotNull(r2);
        assertEquals("tag_boss", r2.id);

        MobDropRule r3 = DropRuleMatcher.match("cataclysm:koboleton", Set.of(), false, EntityClass.MONSTER, rules);
        assertNotNull(r3);
        assertEquals("ns_cat", r3.id);

        // 禁用中的精确实体规则会被跳过，自动落到 @monster
        MobDropRule r4 = DropRuleMatcher.match("minecraft:zombie", Set.of("minecraft:undead"), false, EntityClass.MONSTER, rules);
        assertNotNull(r4);
        assertEquals("cat_mon", r4.id);

        MobDropRule r5 = DropRuleMatcher.match("minecraft:pig", Set.of(), false, EntityClass.ANIMAL, rules);
        assertNotNull(r5);
        assertEquals("cat_all", r5.id);
    }

    @Test
    void rewardRollingRespectsBoundsLootingDecayAndCap() {
        MobDropRule rule = new MobDropRule("z", "minecraft:zombie", "", 10, 20, 1.0, -1.0, true, false, 0);
        Random rng = new Random(42L);
        for (int i = 0; i < 100; i++) {
            long val = DropRuleMatcher.rollReward(rule, 0, 0.15, 1.0, 1_000_000L, rng);
            assertTrue(val >= 10 && val <= 20, "base roll out of [10,20]: " + val);
        }

        // 固定值 100 + 抢夺 III (+45%) = 145
        MobDropRule fixed = new MobDropRule("f", "minecraft:blaze", "", 100, 100, 1.0, -1.0, true, false, 0);
        assertEquals(145L, DropRuleMatcher.rollReward(fixed, 3, 0.15, 1.0, 1_000_000L, rng));

        // 区块衰减 50% -> 50
        assertEquals(50L, DropRuleMatcher.rollReward(fixed, 0, 0.0, 0.5, 1_000_000L, rng));

        // 单次安全封顶
        assertEquals(80L, DropRuleMatcher.rollReward(fixed, 3, 0.50, 1.0, 80L, rng));

        // 概率 0 必不掉
        MobDropRule zeroChance = new MobDropRule("zc", "minecraft:bat", "", 10, 20, 0.0, 0.0, true, false, 0);
        assertEquals(0L, DropRuleMatcher.rollReward(zeroChance, 3, 0.15, 1.0, 1_000_000L, rng));
    }

    @Test
    void antiFarmLayersAndMasterToggleWorkAsExpected() {
        AntiFarmTracker tracker = new AntiFarmTracker();
        AntiFarmConfig cfg = new AntiFarmConfig();
        cfg.enabled = true;
        cfg.blockSpawnerMobs = true;
        cfg.blockFakePlayers = true;
        cfg.requireDirectPlayerKill = true;
        cfg.chunkDiminishingEnabled = true;
        cfg.chunkWindowSeconds = 60;
        cfg.chunkFullKills = 2;
        cfg.chunkMaxKills = 4;
        cfg.chunkMinRate = 0.20;
        cfg.exemptBossFromChunkLimit = true;

        long t0 = 1_000_000L;

        Verdict spawner = tracker.evaluate(new KillContext("minecraft:overworld", 1, 2, "SPAWNER", false, true, false, false), cfg, t0);
        assertFalse(spawner.allowed());
        assertEquals(BlockReason.SPAWN_TYPE, spawner.reason());

        Verdict trial = tracker.evaluate(new KillContext("minecraft:overworld", 1, 2, "TRIAL_SPAWNER", false, true, false, false), cfg, t0);
        assertFalse(trial.allowed());
        assertEquals(BlockReason.SPAWN_TYPE, trial.reason());

        Verdict fake = tracker.evaluate(new KillContext("minecraft:overworld", 1, 2, "NATURAL", true, true, false, false), cfg, t0);
        assertFalse(fake.allowed());
        assertEquals(BlockReason.FAKE_PLAYER, fake.reason());

        Verdict indirect = tracker.evaluate(new KillContext("minecraft:overworld", 1, 2, "NATURAL", false, false, false, false), cfg, t0);
        assertFalse(indirect.allowed());
        assertEquals(BlockReason.NON_PLAYER_KILL, indirect.reason());

        KillContext natural = new KillContext("minecraft:overworld", 10, 20, "NATURAL", false, true, false, false);
        assertEquals(1.0, tracker.evaluate(natural, cfg, t0 + 1000).rateMultiplier(), 1e-6);
        assertEquals(1.0, tracker.evaluate(natural, cfg, t0 + 2000).rateMultiplier(), 1e-6);
        assertEquals(0.6, tracker.evaluate(natural, cfg, t0 + 3000).rateMultiplier(), 1e-6);
        assertEquals(0.2, tracker.evaluate(natural, cfg, t0 + 4000).rateMultiplier(), 1e-6);
        Verdict capped = tracker.evaluate(natural, cfg, t0 + 5000);
        assertFalse(capped.allowed());
        assertEquals(BlockReason.CHUNK_LIMIT, capped.reason());

        KillContext boss = new KillContext("minecraft:overworld", 10, 20, "NATURAL", false, true, true, false);
        Verdict bossVerdict = tracker.evaluate(boss, cfg, t0 + 6000);
        assertTrue(bossVerdict.allowed());
        assertEquals(1.0, bossVerdict.rateMultiplier(), 1e-6);

        Verdict recovered = tracker.evaluate(natural, cfg, t0 + 70_000L);
        assertTrue(recovered.allowed());
        assertEquals(1.0, recovered.rateMultiplier(), 1e-6);

        cfg.enabled = false;
        Verdict off = tracker.evaluate(new KillContext("minecraft:overworld", 1, 2, "SPAWNER", true, false, false, false), cfg, t0 + 71_000L);
        assertTrue(off.allowed());
        assertEquals(1.0, off.rateMultiplier(), 1e-6);
    }

    @Test
    void payoutAggregatorBatchesFlushesAndDrainsSafely() {
        PayoutAggregator agg = new PayoutAggregator();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();

        RecordSnapshot s1 = agg.record(p1, 10L, "僵尸", 1000L);
        assertEquals(10L, s1.pendingTotal());
        assertEquals(1, s1.pendingKills());

        RecordSnapshot s2 = agg.record(p1, 15L, "骷髅", 2000L);
        assertEquals(25L, s2.pendingTotal());
        assertEquals(2, s2.pendingKills());

        agg.record(p2, 50L, "末影人", 3500L);

        assertTrue(agg.pollReady(3999L, 3000L).isEmpty());

        List<ReadyPayout> ready = agg.pollReady(4000L, 3000L);
        assertEquals(1, ready.size());
        assertEquals(p1, ready.get(0).playerId());
        assertEquals(25L, ready.get(0).totalAmount());
        assertEquals(2, ready.get(0).killCount());
        assertTrue(ready.get(0).reason().contains("×2"));

        ReadyPayout p2Out = agg.drainPlayer(p2);
        assertNotNull(p2Out);
        assertEquals(50L, p2Out.totalAmount());
        assertNull(agg.drainPlayer(p2));
        assertEquals(0, agg.pendingPlayerCount());
    }

    @Test
    void deathLossModesFloorCapAndExemptionsWorkAsExpected() {
        DeathLossEngine engine = new DeathLossEngine();
        Random rng = new Random(123L);
        UUID victim = UUID.randomUUID();
        UUID killer = UUID.randomUUID();

        // 1. 百分比模式 + 最小保底 + 最大封顶 + 免扣保底余额
        DeathLossConfig pct = new DeathLossConfig();
        pct.enabled = true;
        pct.mode = "PERCENT";
        pct.percent = 12.5D;
        pct.minLoss = 20L;
        pct.maxLoss = 500L;
        pct.protectedBalance = 100L;
        pct.sanitize();

        assertEquals(0L, DeathLossEngine.calculateLoss(80L, pct, rng));     // 低于保底线 100 不扣
        assertEquals(15L, DeathLossEngine.calculateLoss(115L, pct, rng));   // 最多扣到剩余 100
        assertEquals(20L, DeathLossEngine.calculateLoss(150L, pct, rng));   // 12.5% = 19 < minLoss 20 -> 20
        assertEquals(125L, DeathLossEngine.calculateLoss(1_000L, pct, rng)); // 12.5% = 125
        assertEquals(500L, DeathLossEngine.calculateLoss(10_000L, pct, rng)); // 封顶 500

        // 2. 固定数值模式
        DeathLossConfig fixed = new DeathLossConfig();
        fixed.enabled = true;
        fixed.mode = "FIXED";
        fixed.fixedAmount = 75L;
        fixed.protectedBalance = 50L;
        assertEquals(75L, DeathLossEngine.calculateLoss(200L, fixed, rng));
        assertEquals(30L, DeathLossEngine.calculateLoss(80L, fixed, rng));  // 保留 50

        // 3. 随机区间模式
        DeathLossConfig range = new DeathLossConfig();
        range.enabled = true;
        range.mode = "RANGE";
        range.minLoss = 20L;
        range.maxLoss = 60L;
        for (int i = 0; i < 60; i++) {
            long loss = DeathLossEngine.calculateLoss(500L, range, rng);
            assertTrue(loss >= 20L && loss <= 60L, "range loss out of [20,60]: " + loss);
        }

        // 4. 完整判定：keepInventory / 创造 / OP / onlyPvp / 免疫维度 / 冷却 / PvP 转移比例
        DeathLossConfig full = new DeathLossConfig();
        full.enabled = true;
        full.mode = "PERCENT";
        full.percent = 10.0D;
        full.respectKeepInventory = true;
        full.exemptCreativeSpectator = true;
        full.exemptOps = true;
        full.onlyPvp = true;
        full.pvpTransferToKiller = true;
        full.pvpTransferRatio = 0.80D;
        full.cooldownSeconds = 60;
        full.exemptDimensions = List.of("minecraft:the_end");

        long t0 = 5_000_000L;
        assertEquals(SkipReason.KEEP_INVENTORY,
                engine.evaluate(new DeathContext(victim, 1000, "minecraft:overworld", true, false, false, killer, false), full, t0, rng).skipReason());
        assertEquals(SkipReason.GAMEMODE_EXEMPT,
                engine.evaluate(new DeathContext(victim, 1000, "minecraft:overworld", false, true, false, killer, false), full, t0, rng).skipReason());
        assertEquals(SkipReason.OP_EXEMPT,
                engine.evaluate(new DeathContext(victim, 1000, "minecraft:overworld", false, false, true, killer, false), full, t0, rng).skipReason());
        assertEquals(SkipReason.NOT_PVP,
                engine.evaluate(new DeathContext(victim, 1000, "minecraft:overworld", false, false, false, null, false), full, t0, rng).skipReason());
        assertEquals(SkipReason.DIMENSION_EXEMPT,
                engine.evaluate(new DeathContext(victim, 1000, "minecraft:the_end", false, false, false, killer, false), full, t0, rng).skipReason());

        // 正常 PvP 击杀：扣 100，80% (=80) 转给杀手
        DeathLossEngine.Result ok = engine.evaluate(
                new DeathContext(victim, 1000, "minecraft:overworld", false, false, false, killer, false), full, t0, rng);
        assertTrue(ok.triggered());
        assertEquals(100L, ok.lossAmount());
        assertEquals(80L, ok.pvpTransferAmount());

        // 冷却期内再次死亡被保护跳过
        assertEquals(SkipReason.COOLDOWN,
                engine.evaluate(new DeathContext(victim, 900, "minecraft:overworld", false, false, false, killer, false), full, t0 + 30_000L, rng).skipReason());

        // 冷却结束后再次触发；若击杀者是假人则扣币但不转给假人
        DeathLossEngine.Result fakeKiller = engine.evaluate(
                new DeathContext(victim, 900, "minecraft:overworld", false, false, false, killer, true), full, t0 + 65_000L, rng);
        assertTrue(fakeKiller.triggered());
        assertEquals(90L, fakeKiller.lossAmount());
        assertEquals(0L, fakeKiller.pvpTransferAmount());

        // 关闭开关后不触发
        full.enabled = false;
        assertEquals(SkipReason.DISABLED,
                engine.evaluate(new DeathContext(victim, 1000, "minecraft:overworld", false, false, false, killer, false), full, t0 + 200_000L, rng).skipReason());
    }

    @Test
    void configJsonAndNbtRoundTripWithSanitization() {
        MobDropConfigData cfg = MobDropConfigData.createDefault();
        cfg.aggregateWindowSeconds = 999; // 应被钳制到 60
        cfg.deathLoss.enabled = true;
        cfg.deathLoss.mode = "RANGE";
        cfg.deathLoss.minLoss = 80L;
        cfg.deathLoss.maxLoss = 20L; // 应自动交换为 [20, 80]
        cfg.deathLoss.protectedBalance = 150L;
        cfg.deathLoss.pvpTransferToKiller = true;
        cfg.deathLoss.pvpTransferRatio = 0.75D;
        cfg.deathLoss.exemptDimensions = List.of("Minecraft:The_End");
        cfg.rules.add(new MobDropRule("dup", "minecraft:slime", "", 30, 10, 1.5, -1, true, false, 5));
        cfg.rules.add(new MobDropRule("dup", "minecraft:magma_cube", "", 20, 40, -0.2, 0.0, true, false, 5));
        cfg.sanitize();

        assertEquals(60, cfg.aggregateWindowSeconds);
        assertEquals(20L, cfg.deathLoss.minLoss);
        assertEquals(80L, cfg.deathLoss.maxLoss);
        assertEquals(List.of("minecraft:the_end"), cfg.deathLoss.exemptDimensions);

        MobDropRule slime = cfg.rules.stream().filter(r -> r.target.equals("minecraft:slime")).findFirst().orElseThrow();
        assertEquals(10L, slime.minAmount);
        assertEquals(30L, slime.maxAmount);
        assertEquals(1.0D, slime.chance, 1e-6);

        MobDropRule magma = cfg.rules.stream().filter(r -> r.target.equals("minecraft:magma_cube")).findFirst().orElseThrow();
        assertEquals("dup_2", magma.id);
        assertEquals(0.0D, magma.chance, 1e-6);

        // JSON 往返
        String json = MobDropConfigManager.toJson(cfg);
        MobDropConfigData fromJson = MobDropConfigManager.fromJson(json);
        assertEquals(cfg.rules.size(), fromJson.rules.size());
        assertEquals(cfg.antiFarm.chunkFullKills, fromJson.antiFarm.chunkFullKills);
        assertTrue(fromJson.deathLoss.enabled);
        assertEquals("RANGE", fromJson.deathLoss.mode);
        assertEquals(150L, fromJson.deathLoss.protectedBalance);
        assertEquals(0.75D, fromJson.deathLoss.pvpTransferRatio, 1e-6);

        // NBT 往返
        CompoundTag tag = cfg.toTag();
        MobDropConfigData fromNbt = MobDropConfigData.fromTag(tag);
        assertEquals(cfg.rules.size(), fromNbt.rules.size());
        assertEquals(cfg.antiFarm.blockedSpawnTypes, fromNbt.antiFarm.blockedSpawnTypes);
        assertTrue(fromNbt.deathLoss.enabled);
        assertEquals(20L, fromNbt.deathLoss.minLoss);
        assertEquals(80L, fromNbt.deathLoss.maxLoss);
        assertEquals(List.of("minecraft:the_end"), fromNbt.deathLoss.exemptDimensions);
    }

    @Test
    void langFilesHaveExactSameKeySet() throws Exception {
        JsonObject zh = loadLang("/assets/module_shop_mobdrop/lang/zh_cn.json");
        JsonObject en = loadLang("/assets/module_shop_mobdrop/lang/en_us.json");
        assertEquals(zh.keySet(), en.keySet(), "zh_cn.json 与 en_us.json 必须保持完全一致的翻译键集合");
        assertTrue(zh.size() >= 100);
    }

    @Test
    void mainModClassStaysFreeOfClientUiReferences() throws Exception {
        try (InputStream in = MobDropMod.class.getResourceAsStream("MobDropMod.class")) {
            assertNotNull(in, "无法读取 MobDropMod.class 字节码");
            String text = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            assertFalse(text.contains("humbleui/skija"), "MobDropMod 主类不得直接引用 Skija");
            assertFalse(text.contains("api/client/ShopTheme"), "MobDropMod 主类不得直接引用 ShopTheme");
            assertFalse(text.contains("api/client/HomeWidget"), "MobDropMod 主类不得直接引用 HomeWidget");
            assertFalse(text.contains("api/client/HomeWidgetKit"), "MobDropMod 主类不得直接引用 HomeWidgetKit");
            assertFalse(text.contains("client/gui/screens/Screen"), "MobDropMod 主类不得直接引用 Screen");
        }
    }

    private static JsonObject loadLang(String resourcePath) throws Exception {
        try (InputStream in = MobDropCoreLogicTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "缺少语言文件：" + resourcePath);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
