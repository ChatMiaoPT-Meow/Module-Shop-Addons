package cn.autoforged.module_shop_quest.config;

import cn.autoforged.module_shop_quest.QuestMod;
import cn.autoforged.module_shop_quest.config.ConfigModels.ItemRewardSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.OnlineMilestoneSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.OnlineRewardsConfig;
import cn.autoforged.module_shop_quest.config.ConfigModels.PassLevelSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.QuestDefSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.QuestPoolsConfig;
import cn.autoforged.module_shop_quest.config.ConfigModels.QuestTaskType;
import cn.autoforged.module_shop_quest.config.ConfigModels.RewardBundleSpec;
import cn.autoforged.module_shop_quest.config.ConfigModels.SeasonPassConfig;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.serialization.DynamicOps;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.fabricmc.loader.api.FabricLoader;

/**
 * 外部 JSON 数据表配置加载、热保存与可视化配置器双向序列化管理器（目录 {@code config/module_shop_quest/}）。
 */
public final class QuestDataConfig {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final Gson COMPACT_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .create();

    private static final int MAX_STACK_NBT_BASE64_LEN = 512 * 1024;
    private static final int ITEM_STACK_CACHE_LIMIT = 512;
    private static final Map<String, ItemStack> ITEM_STACK_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> WARNED_ITEM_KEYS = ConcurrentHashMap.newKeySet();

    private static volatile SeasonPassConfig seasonPass = createDefaultSeasonPass();
    private static volatile QuestPoolsConfig questPools = createDefaultQuestPools();
    private static volatile OnlineRewardsConfig onlineRewards = createDefaultOnlineRewards();

    public record DecodedJsonFile(String text, boolean needsRewrite, String detectedEncoding) {
    }

    public static void clearItemStackCache() {
        ITEM_STACK_CACHE.clear();
        WARNED_ITEM_KEYS.clear();
    }

    private static void warnOnce(String dedupKey, String format, Object... args) {
        if (WARNED_ITEM_KEYS.size() >= 1024) {
            WARNED_ITEM_KEYS.clear();
        }
        if (WARNED_ITEM_KEYS.add(dedupKey)) {
            QuestMod.LOGGER.warn(format, args);
        }
    }

    private QuestDataConfig() {
    }

    public static SeasonPassConfig seasonPass() {
        return seasonPass;
    }

    public static QuestPoolsConfig questPools() {
        return questPools;
    }

    public static OnlineRewardsConfig onlineRewards() {
        return onlineRewards;
    }

    public static Path configDir() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(QuestMod.MODID);
        } catch (Throwable ignored) {
            return Path.of("config").resolve(QuestMod.MODID);
        }
    }

    // ================================================================ JSON 编解码工具（供 GUI 配置器与快照共用）

    public static String toCompactJson(Object obj) {
        return obj == null ? "" : COMPACT_GSON.toJson(obj);
    }

    public static SeasonPassConfig parseSeasonPassJson(String json) {
        String clean = stripBom(json);
        if (clean.isBlank()) {
            return createDefaultSeasonPass();
        }
        SeasonPassConfig parsed = COMPACT_GSON.fromJson(clean, SeasonPassConfig.class);
        return parsed != null ? parsed : createDefaultSeasonPass();
    }

    public static QuestPoolsConfig parseQuestPoolsJson(String json) {
        String clean = stripBom(json);
        if (clean.isBlank()) {
            return createDefaultQuestPools();
        }
        QuestPoolsConfig parsed = COMPACT_GSON.fromJson(clean, QuestPoolsConfig.class);
        return parsed != null ? parsed : createDefaultQuestPools();
    }

    public static OnlineRewardsConfig parseOnlineRewardsJson(String json) {
        String clean = stripBom(json);
        if (clean.isBlank()) {
            return createDefaultOnlineRewards();
        }
        OnlineRewardsConfig parsed = COMPACT_GSON.fromJson(clean, OnlineRewardsConfig.class);
        return parsed != null ? parsed : createDefaultOnlineRewards();
    }

    private static String stripBom(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        return s.charAt(0) == '\uFEFF' ? s.substring(1) : s;
    }

    public static String serializeSeasonSnapshot(SeasonPassConfig cfg) {
        if (cfg == null) {
            return "";
        }
        try {
            return COMPACT_GSON.toJson(cfg);
        } catch (Exception e) {
            return "";
        }
    }

    public static List<PassLevelSpec> deserializeArchivedLevels(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            SeasonPassConfig archived = COMPACT_GSON.fromJson(json, SeasonPassConfig.class);
            if (archived == null) {
                return Collections.emptyList();
            }
            return archived.resolvedLevels();
        } catch (Exception e) {
            QuestMod.LOGGER.warn("[{}] 解析归档赛季快照失败，回退当前赛季表", QuestMod.MODID, e);
            return Collections.emptyList();
        }
    }

    /**
     * 接收来自 OP 游戏内可视化配置界面的 JSON 修改，校验后落盘写入 {@code config/module_shop_quest/} 并即时更新内存态。
     */
    public static synchronized boolean applyAndSaveAdminConfigs(
            String passJson, String poolsJson, String onlineJson, List<String> warningsOut) {
        List<String> warnings = warningsOut != null ? warningsOut : new ArrayList<>();
        try {
            Path dir = configDir();
            Files.createDirectories(dir);

            if (passJson != null && !passJson.isBlank()) {
                SeasonPassConfig parsedPass = COMPACT_GSON.fromJson(passJson, SeasonPassConfig.class);
                if (parsedPass != null) {
                    validateSeasonPass(parsedPass, seasonPass, warnings);
                    try (Writer w = Files.newBufferedWriter(dir.resolve("season_pass.json"), StandardCharsets.UTF_8)) {
                        GSON.toJson(parsedPass, w);
                    }
                    seasonPass = parsedPass;
                }
            }

            if (poolsJson != null && !poolsJson.isBlank()) {
                QuestPoolsConfig parsedPools = COMPACT_GSON.fromJson(poolsJson, QuestPoolsConfig.class);
                if (parsedPools != null) {
                    validateQuestPools(parsedPools, warnings);
                    try (Writer w = Files.newBufferedWriter(dir.resolve("quest_pools.json"), StandardCharsets.UTF_8)) {
                        GSON.toJson(parsedPools, w);
                    }
                    questPools = parsedPools;
                }
            }

            if (onlineJson != null && !onlineJson.isBlank()) {
                OnlineRewardsConfig parsedOnline = COMPACT_GSON.fromJson(onlineJson, OnlineRewardsConfig.class);
                if (parsedOnline != null) {
                    validateOnlineRewards(parsedOnline, warnings);
                    try (Writer w = Files.newBufferedWriter(dir.resolve("online_rewards.json"), StandardCharsets.UTF_8)) {
                        GSON.toJson(parsedOnline, w);
                    }
                    onlineRewards = parsedOnline;
                }
            }
            clearItemStackCache();
            return true;
        } catch (Exception e) {
            QuestMod.LOGGER.error("[{}] 保存可视化配置失败", QuestMod.MODID, e);
            warnings.add("保存配置失败：" + e.getMessage());
            return false;
        }
    }

    public static synchronized void loadOrCreateAll(List<String> warningsOut) {
        List<String> warnings = warningsOut != null ? warningsOut : new ArrayList<>();
        try {
            Path dir = configDir();
            Files.createDirectories(dir);

            SeasonPassConfig previousPass = seasonPass;
            SeasonPassConfig loadedPass = readOrWriteDefault(
                    dir.resolve("season_pass.json"), SeasonPassConfig.class, createDefaultSeasonPass(), warnings);
            validateSeasonPass(loadedPass, previousPass, warnings);
            seasonPass = loadedPass;

            QuestPoolsConfig loadedPools = readOrWriteDefault(
                    dir.resolve("quest_pools.json"), QuestPoolsConfig.class, createDefaultQuestPools(), warnings);
            validateQuestPools(loadedPools, warnings);
            questPools = loadedPools;

            OnlineRewardsConfig loadedOnline = readOrWriteDefault(
                    dir.resolve("online_rewards.json"), OnlineRewardsConfig.class, createDefaultOnlineRewards(), warnings);
            validateOnlineRewards(loadedOnline, warnings);
            onlineRewards = loadedOnline;
            clearItemStackCache();

            int passBytes = toCompactJson(seasonPass).getBytes(StandardCharsets.UTF_8).length;
            int poolsBytes = toCompactJson(questPools).getBytes(StandardCharsets.UTF_8).length;
            int onlineBytes = toCompactJson(onlineRewards).getBytes(StandardCharsets.UTF_8).length;
            if (passBytes >= 32 * 1024 || poolsBytes >= 32 * 1024) {
                QuestMod.LOGGER.info(
                        "[{}] 配置体积诊断：season_pass={}B ({}级), quest_pools={}B (日{}/周{}), online_rewards={}B（已启用 GZIP+分片安全同步）",
                        QuestMod.MODID, passBytes, seasonPass.resolvedLevels().size(),
                        poolsBytes, questPools.dailyPool.size(), questPools.weeklyPool.size(), onlineBytes);
            }
        } catch (Exception e) {
            String msg = "加载配置目录失败，继续沿用内存配置：" + e.getMessage();
            warnings.add(msg);
            QuestMod.LOGGER.error("[{}] {}", QuestMod.MODID, msg, e);
        }
    }

    public static synchronized void updatePassLevelRewardAndSave(
            int level, boolean premium, long money, ItemStack heldTemplate, HolderLookup.Provider registries)
            throws IOException {
        SeasonPassConfig cfg = seasonPass;
        if (cfg.pointsRule != null && level > cfg.pointsRule.maxLevel) {
            cfg.pointsRule.maxLevel = level;
        }
        PassLevelSpec target = null;
        if (cfg.levels == null) {
            cfg.levels = new ArrayList<>();
        }
        for (PassLevelSpec spec : cfg.levels) {
            if (spec != null && spec.level == level) {
                target = spec;
                break;
            }
        }
        if (target == null) {
            List<PassLevelSpec> resolved = cfg.resolvedLevels();
            PassLevelSpec fallback = (level >= 1 && level <= resolved.size())
                    ? resolved.get(level - 1)
                    : new PassLevelSpec(level, level * 100L, level % 5 == 0,
                            new RewardBundleSpec(), new RewardBundleSpec());
            target = new PassLevelSpec(level, fallback.requiredPoints, fallback.highlight,
                    copyBundle(fallback.freeReward), copyBundle(fallback.premiumReward));
            cfg.levels.add(target);
            cfg.levels.sort((a, b) -> Integer.compare(a.level, b.level));
        }

        List<ItemRewardSpec> items = new ArrayList<>();
        if (heldTemplate != null && !heldTemplate.isEmpty()) {
            items.add(fromItemStack(heldTemplate, registries));
        }
        RewardBundleSpec updated = new RewardBundleSpec(Math.max(0L, money), 0L, items);
        if (premium) {
            target.premiumReward = updated;
        } else {
            target.freeReward = updated;
        }

        Path out = configDir().resolve("season_pass.json");
        Files.createDirectories(out.getParent());
        try (Writer writer = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            GSON.toJson(cfg, writer);
        }
    }

    public static CompoundTag encodeItemStack(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            return new CompoundTag();
        }
        DynamicOps<Tag> ops = registries != null
                ? registries.createSerializationContext(NbtOps.INSTANCE)
                : NbtOps.INSTANCE;
        var encoded = ItemStack.CODEC.encodeStart(ops, stack).result();
        if (encoded.isPresent() && encoded.get() instanceof CompoundTag ct) {
            return ct;
        }
        return new CompoundTag();
    }

    public static ItemStack decodeItemStack(HolderLookup.Provider registries, CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return ItemStack.EMPTY;
        }
        DynamicOps<Tag> ops = registries != null
                ? registries.createSerializationContext(NbtOps.INSTANCE)
                : NbtOps.INSTANCE;
        return ItemStack.CODEC.parse(ops, tag).result().orElse(ItemStack.EMPTY);
    }

    public static ItemStack buildItemStack(ItemRewardSpec spec, HolderLookup.Provider registries) {
        if (spec == null || spec.item == null || spec.item.isBlank() || spec.count <= 0) {
            return ItemStack.EMPTY;
        }
        Identifier rl = Identifier.tryParse(spec.item.trim());
        if (rl == null) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(rl).orElse(Items.AIR);
        if (item == Items.AIR) {
            return ItemStack.EMPTY;
        }

        String cacheKey = buildItemCacheKey(rl, spec, registries);
        ItemStack cachedProto = ITEM_STACK_CACHE.get(cacheKey);
        if (cachedProto != null && !cachedProto.isEmpty()) {
            int maxStack = Math.max(1, cachedProto.getMaxStackSize());
            int clamped = Math.max(1, Math.min(maxStack, spec.count));
            return cachedProto.copyWithCount(clamped);
        }

        DynamicOps<Tag> ops = registries != null
                ? registries.createSerializationContext(NbtOps.INSTANCE)
                : NbtOps.INSTANCE;

        ItemStack stack = ItemStack.EMPTY;

        // 1. 优先：100% 比特级无损 Base64 NBT（指纹未变或未手写 componentsSnbt）
        if (spec.shouldUseBase64()) {
            String b64 = spec.stackNbtBase64.trim();
            if (b64.length() > MAX_STACK_NBT_BASE64_LEN) {
                warnOnce("b64_len:" + rl + ":" + b64.length(),
                        "[{}] 物品 {} 的 stackNbtBase64 长度超过 512KB 上限（{}），跳过 Base64 回退 SNBT",
                        QuestMod.MODID, spec.item, b64.length());
            } else {
                try {
                    byte[] rawBytes = Base64.getDecoder().decode(b64);
                    CompoundTag savedTag = NbtIo.readCompressed(
                            new ByteArrayInputStream(rawBytes), NbtAccounter.create(2L * 1024L * 1024L));
                    Identifier savedId = Identifier.tryParse(savedTag.getStringOr("id", ""));
                    if (savedId == null || !savedId.equals(rl)) {
                        warnOnce("b64_id_mismatch:" + rl + ":" + savedId,
                                "[{}] 物品 {} 的 stackNbtBase64 内 id({}) 与配置不一致，跳过 Base64 按新物品构建",
                                QuestMod.MODID, rl, savedId);
                        stack = ItemStack.EMPTY;
                    } else {
                        savedTag.putInt("count", 1);
                        if (registries != null) {
                            stack = decodeItemStack(registries, savedTag);
                        }
                        if (stack.isEmpty()) {
                            stack = new ItemStack(item, 1);
                            ItemStack targetStack = stack;
                            savedTag.getCompound("components").ifPresent(compTag ->
                                    DataComponentPatch.CODEC.parse(ops, compTag)
                                            .resultOrPartial(msg -> QuestMod.LOGGER.debug(
                                                    "[{}] 部分解析物品 {} 的 Base64 组件：{}", QuestMod.MODID, spec.item, msg))
                                            .ifPresent(targetStack::applyComponents));
                        }
                    }
                } catch (Exception e) {
                    warnOnce("b64_err:" + rl + ":" + safeStr(spec.snbtHash),
                            "[{}] 解析物品 {} 的 stackNbtBase64 失败，尝试回退 SNBT：{}",
                            QuestMod.MODID, spec.item, e.getMessage());
                    stack = ItemStack.EMPTY;
                }
            }
        }

        // 2. 其次：服主手改或手写的 componentsSnbt / nbt 别名（智能兼容 26.3 组件格式与 1.20/TACZ 自定义 NBT 格式）
        if (stack.isEmpty() && spec.componentsSnbt != null && !spec.componentsSnbt.isBlank()) {
            try {
                CompoundTag comp = TagParser.parseCompoundFully(spec.componentsSnbt.trim());
                boolean hasNamespacedKey = false;
                for (String key : comp.keySet()) {
                    if (key.indexOf(':') >= 0) {
                        hasNamespacedKey = true;
                        break;
                    }
                }
                if (hasNamespacedKey) {
                    if (registries != null) {
                        CompoundTag wrapper = new CompoundTag();
                        wrapper.putString("id", rl.toString());
                        wrapper.putInt("count", 1);
                        wrapper.put("components", comp);
                        stack = decodeItemStack(registries, wrapper);
                    }
                    if (stack.isEmpty()) {
                        stack = new ItemStack(item, 1);
                        DataComponentPatch.CODEC.parse(ops, comp)
                                .resultOrPartial(msg -> QuestMod.LOGGER.debug(
                                        "[{}] 部分解析物品 {} 的 SNBT 组件：{}", QuestMod.MODID, spec.item, msg))
                                .ifPresent(stack::applyComponents);
                    }
                } else {
                    // 服主手写 1.20/TACZ 风格，例如 {GunId:"tacz:ak47"} -> 自动写入 CUSTOM_DATA
                    stack = new ItemStack(item, 1);
                    stack.set(DataComponents.CUSTOM_DATA, CustomData.of(comp));
                }
            } catch (Exception e) {
                warnOnce("snbt_err:" + rl + ":" + spec.componentsSnbt.hashCode(),
                        "[{}] 解析物品 {} 的 componentsSnbt 失败：{}",
                        QuestMod.MODID, spec.item, e.getMessage());
                stack = ItemStack.EMPTY;
            }
        }

        if (stack.isEmpty()) {
            stack = new ItemStack(item, 1);
        }

        // 3. 仅当栈本身未携带自定义名称/附魔组件时，叠加旧版字段（保持 100% 向后兼容且不破坏富文本字体）
        if (spec.customName != null && !spec.customName.isBlank() && !stack.has(DataComponents.CUSTOM_NAME)) {
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(spec.customName));
        }
        if (registries != null && spec.enchantments != null && !spec.enchantments.isEmpty()
                && stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty()) {
            try {
                HolderLookup.RegistryLookup<Enchantment> enchLookup = registries.lookupOrThrow(Registries.ENCHANTMENT);
                ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
                for (Map.Entry<String, Integer> entry : spec.enchantments.entrySet()) {
                    Identifier enchId = Identifier.tryParse(entry.getKey());
                    int lvl = entry.getValue() == null ? 0 : entry.getValue();
                    if (enchId != null && lvl > 0) {
                        ResourceKey<Enchantment> key = ResourceKey.create(Registries.ENCHANTMENT, enchId);
                        enchLookup.get(key).ifPresent((Holder.Reference<Enchantment> h) -> mutable.set(h, lvl));
                    }
                }
                ItemEnchantments built = mutable.toImmutable();
                if (!built.isEmpty()) {
                    stack.set(DataComponents.ENCHANTMENTS, built);
                }
            } catch (Exception e) {
                QuestMod.LOGGER.debug("[{}] 解析附魔组件跳过：{}", QuestMod.MODID, e.getMessage());
            }
        }

        stack.setCount(1);
        if (ITEM_STACK_CACHE.size() >= ITEM_STACK_CACHE_LIMIT) {
            ITEM_STACK_CACHE.clear();
        }
        ITEM_STACK_CACHE.put(cacheKey, stack.copy());

        int maxStack = Math.max(1, stack.getMaxStackSize());
        int clamped = Math.max(1, Math.min(maxStack, spec.count));
        return stack.copyWithCount(clamped);
    }

    private static String buildItemCacheKey(Identifier rl, ItemRewardSpec spec, HolderLookup.Provider registries) {
        String b64 = safeStr(spec.stackNbtBase64);
        String b64Sig = b64.isEmpty() ? "" : (b64.length() + ":" + b64.hashCode());
        return rl + "|" + safeStr(spec.snbtHash) + "|" + safeStr(spec.componentsSnbt)
                + "|" + b64Sig + "|" + safeStr(spec.customName)
                + "|" + (spec.enchantments == null || spec.enchantments.isEmpty() ? "" : spec.enchantments)
                + "|" + System.identityHashCode(registries);
    }

    private static String safeStr(String s) {
        return s == null ? "" : s.trim();
    }

    /** 提取物品组件补丁的稳定 SNBT 字符串（供目录去重等场景替代不稳定的 {@code patch.toString()}）。 */
    public static String extractComponentsSnbt(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        DataComponentPatch patch = stack.getComponentsPatch();
        if (patch == null || patch.isEmpty()) {
            return "";
        }
        try {
            DynamicOps<Tag> ops = registries != null
                    ? registries.createSerializationContext(NbtOps.INSTANCE)
                    : NbtOps.INSTANCE;
            var encoded = DataComponentPatch.CODEC.encodeStart(ops, patch)
                    .resultOrPartial(msg -> QuestMod.LOGGER.debug("[{}] 编码组件 SNBT 部分跳过：{}", QuestMod.MODID, msg));
            if (encoded.isPresent() && encoded.get() instanceof CompoundTag compTag && !compTag.isEmpty()) {
                return compTag.toString();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static List<ItemStack> materializeItems(RewardBundleSpec bundle, HolderLookup.Provider registries) {
        return buildItemStacks(bundle, registries);
    }

    public static List<ItemStack> previewItems(RewardBundleSpec bundle, HolderLookup.Provider registries) {
        if (bundle == null || bundle.items == null || bundle.items.isEmpty()) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>();
        for (ItemRewardSpec spec : bundle.items) {
            ItemStack st = buildItemStack(spec, registries);
            if (!st.isEmpty()) {
                out.add(st);
            }
        }
        return out;
    }

    public static List<ItemStack> buildItemStacks(RewardBundleSpec bundle, HolderLookup.Provider registries) {
        if (bundle == null || bundle.items == null || bundle.items.isEmpty()) {
            return List.of();
        }
        List<ItemStack> result = new ArrayList<>();
        for (ItemRewardSpec spec : bundle.items) {
            if (spec == null || spec.count <= 0) {
                continue;
            }
            ItemStack proto = buildItemStack(spec.copyWithCount(1), registries);
            if (proto.isEmpty()) {
                QuestMod.LOGGER.warn("[{}] 配置了不存在的奖励物品 ID：{}，已跳过", QuestMod.MODID, spec.item);
                continue;
            }
            int remaining = spec.count;
            int maxStack = Math.max(1, proto.getMaxStackSize());
            while (remaining > 0) {
                int batch = Math.min(maxStack, remaining);
                ItemStack batchStack = proto.copy();
                batchStack.setCount(batch);
                result.add(batchStack);
                remaining -= batch;
            }
        }
        return result;
    }

    public static ItemRewardSpec fromItemStack(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            return new ItemRewardSpec("minecraft:air", 0);
        }
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        ItemRewardSpec spec = new ItemRewardSpec(itemId, Math.max(1, stack.getCount()), "");

        ItemStack single = stack.copy();
        single.setCount(1);
        DataComponentPatch patch = single.getComponentsPatch();
        boolean hasCustomComponents = patch != null && !patch.isEmpty();

        if (hasCustomComponents) {
            CompoundTag saved = null;
            if (registries != null) {
                try {
                    CompoundTag ct = encodeItemStack(single, registries);
                    if (!ct.isEmpty()) {
                        saved = ct;
                    }
                } catch (Exception e) {
                    QuestMod.LOGGER.debug("[{}] encodeItemStack 序列化物品 {} 失败，降级 DataComponentPatch：{}",
                            QuestMod.MODID, itemId, e.getMessage());
                }
            }
            if (saved == null) {
                try {
                    var encoded = DataComponentPatch.CODEC.encodeStart(NbtOps.INSTANCE, patch).result();
                    if (encoded.isPresent() && encoded.get() instanceof CompoundTag compTag && !compTag.isEmpty()) {
                        saved = new CompoundTag();
                        saved.putString("id", itemId);
                        saved.putInt("count", 1);
                        saved.put("components", compTag);
                    }
                } catch (Exception e) {
                    QuestMod.LOGGER.debug("[{}] DataComponentPatch 编码物品 {} 失败：{}",
                            QuestMod.MODID, itemId, e.getMessage());
                }
            }
            if (saved != null) {
                try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                    NbtIo.writeCompressed(saved, baos);
                    spec.stackNbtBase64 = Base64.getEncoder().encodeToString(baos.toByteArray());
                } catch (Exception e) {
                    QuestMod.LOGGER.warn("[{}] 压缩物品 {} NBT 为 Base64 失败：{}", QuestMod.MODID, itemId, e.getMessage());
                }
                if (saved.get("components") instanceof CompoundTag comp) {
                    spec.componentsSnbt = comp.isEmpty() ? "" : comp.toString();
                }
                spec.snbtHash = ItemRewardSpec.computeSnbtHash(spec.item, spec.componentsSnbt);
            }
        }

        // 仅在未能通过完整组件捕获时回退填充旧字段，绝不把富文本 CUSTOM_NAME 拍平二次覆盖导致自定义字体变 □□□
        boolean capturedComponents = !spec.stackNbtBase64.isBlank() || !spec.componentsSnbt.isBlank();
        if (!capturedComponents && hasCustomComponents) {
            Component custom = stack.get(DataComponents.CUSTOM_NAME);
            if (custom != null) {
                spec.customName = QuestItemHelper.cleanDisplayText(custom);
            }
            ItemEnchantments enchs = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
            for (var entry : enchs.entrySet()) {
                entry.getKey().unwrapKey().ifPresent(k -> spec.enchantments.put(k.identifier().toString(), entry.getIntValue()));
            }
        }
        return spec;
    }

    private static RewardBundleSpec copyBundle(RewardBundleSpec src) {
        if (src == null) {
            return new RewardBundleSpec();
        }
        List<ItemRewardSpec> items = new ArrayList<>();
        if (src.items != null) {
            for (ItemRewardSpec i : src.items) {
                if (i != null) {
                    items.add(i.copy());
                }
            }
        }
        return new RewardBundleSpec(src.money, src.points, items);
    }

    /**
     * 安全解码 JSON 配置文件文本（绝不在读取阶段直接覆写磁盘）：
     * <ul>
     *     <li>识别 UTF-8 BOM（EF BB BF）、UTF-16LE BOM（FF FE）、UTF-16BE BOM（FE FF）并严格 {@code REPORT} 解码；</li>
     *     <li>无 BOM 时优先 UTF-8 {@code REPORT} 解码，失败时回退 GB18030 {@code REPORT} 解码，严禁把半截坏文件静默转乱码。</li>
     * </ul>
     */
    public static DecodedJsonFile decodeJsonFile(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            String text = decodeStrict(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
            return new DecodedJsonFile(text, true, "UTF-8 BOM");
        }
        if (bytes.length >= 2
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xFE) {
            String text = decodeStrict(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
            return new DecodedJsonFile(text, true, "UTF-16LE");
        }
        if (bytes.length >= 2
                && (bytes[0] & 0xFF) == 0xFE
                && (bytes[1] & 0xFF) == 0xFF) {
            String text = decodeStrict(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
            return new DecodedJsonFile(text, true, "UTF-16BE");
        }
        try {
            String text = decodeStrict(bytes, 0, bytes.length, StandardCharsets.UTF_8);
            return new DecodedJsonFile(text, false, "UTF-8");
        } catch (CharacterCodingException utf8Ex) {
            try {
                String text = decodeStrict(bytes, 0, bytes.length, Charset.forName("GB18030"));
                return new DecodedJsonFile(text, true, "GB18030");
            } catch (CharacterCodingException gbkEx) {
                throw new IOException("文件 " + file.getFileName() + " 既不是合法 UTF-8 也不是合法 GB18030，拒绝覆盖原文件", gbkEx);
            }
        }
    }

    private static String decodeStrict(byte[] bytes, int offset, int len, Charset charset)
            throws CharacterCodingException {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return decoder.decode(ByteBuffer.wrap(bytes, offset, len)).toString();
    }

    /**
     * 只读解码 JSON 文本（不触碰磁盘），供仅需解码的调用方使用。
     */
    public static String readJsonTextWithEncodingRepair(Path file, List<String> warnings) throws IOException {
        DecodedJsonFile decoded = decodeJsonFile(file);
        if (decoded.needsRewrite() && warnings != null) {
            warnings.add(file.getFileName() + " 检测到 " + decoded.detectedEncoding() + " 编码");
        }
        return decoded.text();
    }

    /**
     * 先严格解码并完成 {@code GSON.fromJson} 解析校验；仅在解析出非空配置对象且原文件为非标准编码时，
     * 先保留 {@code .bak} 备份，再通过临时文件原子替换为标准无 BOM UTF-8。
     */
    public static <T> T readJsonFileWithSafeEncodingRepair(Path file, Class<T> type, List<String> warnings)
            throws IOException {
        DecodedJsonFile decoded = decodeJsonFile(file);
        T parsed = GSON.fromJson(decoded.text(), type);
        if (parsed != null && decoded.needsRewrite()) {
            if ("UTF-8 BOM".equals(decoded.detectedEncoding())) {
                QuestMod.LOGGER.info("[{}] 检测到 {} 含 UTF-8 BOM，已备份并原子写回无 BOM UTF-8",
                        QuestMod.MODID, file.getFileName());
            } else {
                String warn = file.getFileName() + " 检测到 " + decoded.detectedEncoding()
                        + " 编码，已校验 JSON 合法并自动转换为 UTF-8 保存（原文件已备份 .bak）";
                if (warnings != null) {
                    warnings.add(warn);
                }
                QuestMod.LOGGER.warn("[{}] {}", QuestMod.MODID, warn);
            }
            rewriteUtf8AtomicallyWithBackup(file, decoded.text());
        }
        return parsed;
    }

    private static void rewriteUtf8AtomicallyWithBackup(Path file, String utf8Text) {
        try {
            Path bak = file.resolveSibling(file.getFileName().toString() + ".bak");
            if (!Files.exists(bak)) {
                Files.copy(file, bak);
            }
            Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
            Files.writeString(tmp, utf8Text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception writeEx) {
            QuestMod.LOGGER.warn("[{}] 自动回写修复 {} 为 UTF-8 失败：{}",
                    QuestMod.MODID, file.getFileName(), writeEx.getMessage());
        }
    }

    private static <T> T readOrWriteDefault(Path file, Class<T> type, T defaultObj, List<String> warnings)
            throws IOException {
        if (!Files.isRegularFile(file)) {
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                GSON.toJson(defaultObj, writer);
            }
            return defaultObj;
        }
        try {
            T parsed = readJsonFileWithSafeEncodingRepair(file, type, warnings);
            if (parsed == null) {
                warnings.add(file.getFileName() + " 内容为空，已恢复默认配置");
                return defaultObj;
            }
            return parsed;
        } catch (Exception ex) {
            warnings.add(file.getFileName() + " JSON 解析失败（" + ex.getMessage() + "），已临时采用默认配置");
            QuestMod.LOGGER.warn("[{}] 解析 {} 失败", QuestMod.MODID, file, ex);
            return defaultObj;
        }
    }

    private static void validateSeasonPass(SeasonPassConfig cfg, SeasonPassConfig prev, List<String> warnings) {
        if (cfg.seasonId == null || cfg.seasonId.isBlank()) {
            cfg.seasonId = "s1_2026";
            warnings.add("season_pass.json 缺少 seasonId，已设为 s1_2026");
        }
        cfg.durationWeeks = Math.max(1, Math.min(52, cfg.durationWeeks));
        cfg.graceClaimDaysAfterEnd = Math.max(0, Math.min(30, cfg.graceClaimDaysAfterEnd));
        cfg.rolloverPercent = Math.max(0, Math.min(100, cfg.rolloverPercent));
        cfg.rolloverCapPoints = Math.max(0L, cfg.rolloverCapPoints);
        if (cfg.freeTrackName == null || cfg.freeTrackName.isBlank()) {
            cfg.freeTrackName = "免费奖励";
        }
        if (cfg.premiumTrack == null) {
            cfg.premiumTrack = new ConfigModels.PremiumTrackSpec();
        }
        if (cfg.premiumTrack.trackName == null || cfg.premiumTrack.trackName.isBlank()) {
            cfg.premiumTrack.trackName = "进阶通行证";
        }
        cfg.premiumTrack.unlockStarCoinCost = Math.max(0L, cfg.premiumTrack.unlockStarCoinCost);
        cfg.premiumTrack.unlockBonusPoints = Math.max(0L, cfg.premiumTrack.unlockBonusPoints);
        if (cfg.premiumTrack.deluxeTrackName == null || cfg.premiumTrack.deluxeTrackName.isBlank()) {
            cfg.premiumTrack.deluxeTrackName = "典藏通行证";
        }
        if (cfg.premiumTrack.deluxeStarCoinCost < cfg.premiumTrack.unlockStarCoinCost) {
            cfg.premiumTrack.deluxeStarCoinCost = cfg.premiumTrack.unlockStarCoinCost + 2000L;
        }
        if (cfg.premiumTrack.deluxeOriginalStarCoinCost < cfg.premiumTrack.deluxeStarCoinCost) {
            cfg.premiumTrack.deluxeOriginalStarCoinCost = cfg.premiumTrack.deluxeStarCoinCost;
        }
        cfg.premiumTrack.deluxeBonusLevels = Math.max(0, Math.min(100, cfg.premiumTrack.deluxeBonusLevels));
        if (cfg.premiumTrack.deluxeExtraReward == null) {
            cfg.premiumTrack.deluxeExtraReward = new ConfigModels.PremiumTrackSpec().deluxeExtraReward;
        }
        if (cfg.pointsRule == null) {
            cfg.pointsRule = new ConfigModels.PointsRuleSpec();
        }
        cfg.pointsRule.maxLevel = Math.max(1, Math.min(200, cfg.pointsRule.maxLevel));
        cfg.pointsRule.basePointsPerLevel = Math.max(10L, cfg.pointsRule.basePointsPerLevel);
        cfg.pointsRule.buyLevelStarCoinCost = Math.max(1L, cfg.pointsRule.buyLevelStarCoinCost);
    }

    private static void validateQuestPools(QuestPoolsConfig cfg, List<String> warnings) {
        if (cfg.dailyPool == null) {
            cfg.dailyPool = new ArrayList<>();
        }
        if (cfg.weeklyPool == null) {
            cfg.weeklyPool = new ArrayList<>();
        }
        cfg.dailyPool.removeIf(q -> {
            if (q == null || q.id == null || q.id.isBlank()) {
                return true;
            }
            QuestTaskType t = q.parsedType();
            if (t == null || t.isForbiddenInDaily()) {
                warnings.add("已剔除不合规每日任务：" + q.id + " (type=" + q.type + ")");
                return true;
            }
            q.type = t.name();
            if (q.reward == null) {
                q.reward = new RewardBundleSpec();
            }
            q.syncLegacyFieldsFromTargets();
            return false;
        });
        cfg.weeklyPool.removeIf(q -> {
            if (q == null || q.id == null || q.id.isBlank()) {
                return true;
            }
            QuestTaskType t = q.parsedType();
            if (t == null || t.isForbiddenInDaily()) {
                warnings.add("已剔除不合规每周任务：" + q.id + " (type=" + q.type + ")");
                return true;
            }
            q.type = t.name();
            if (q.reward == null) {
                q.reward = new RewardBundleSpec();
            }
            q.syncLegacyFieldsFromTargets();
            return false;
        });
    }

    private static void validateOnlineRewards(OnlineRewardsConfig cfg, List<String> warnings) {
        if (cfg.dailyMilestones == null || cfg.dailyMilestones.isEmpty()) {
            cfg.dailyMilestones = createDefaultOnlineRewards().dailyMilestones;
            warnings.add("online_rewards.json 每日档位为空，已恢复默认三档");
        }
        if (cfg.weeklyMilestones == null || cfg.weeklyMilestones.isEmpty()) {
            cfg.weeklyMilestones = createDefaultOnlineRewards().weeklyMilestones;
            warnings.add("online_rewards.json 每周档位为空，已恢复默认三档");
        }
    }

    // ================================================================ 干净直白的默认配置（无浮夸修辞）

    public static SeasonPassConfig createDefaultSeasonPass() {
        SeasonPassConfig cfg = new SeasonPassConfig();
        cfg.seasonId = "s1_2026";
        cfg.seasonName = "第 1 赛季";
        cfg.seasonStartEpochSecond = 0L;
        cfg.durationWeeks = 8;
        cfg.graceClaimDaysAfterEnd = 7;
        cfg.rolloverPercent = 30;
        cfg.rolloverCapPoints = 600L;
        cfg.freeTrackName = "免费奖励";

        cfg.premiumTrack.enabled = true;
        cfg.premiumTrack.trackName = "进阶通行证";
        cfg.premiumTrack.unlockStarCoinCost = 2880L;
        cfg.premiumTrack.unlockBonusPoints = 200L;
        cfg.premiumTrack.deluxeEnabled = true;
        cfg.premiumTrack.deluxeTrackName = "典藏通行证";
        cfg.premiumTrack.deluxeStarCoinCost = 4880L;
        cfg.premiumTrack.deluxeOriginalStarCoinCost = 5880L;
        cfg.premiumTrack.deluxeBonusLevels = 10;
        cfg.premiumTrack.deluxeExtraReward = new RewardBundleSpec(680L, 0L, List.of(
                new ItemRewardSpec("minecraft:totem_of_undying", 1),
                new ItemRewardSpec("minecraft:enchanted_golden_apple", 2),
                new ItemRewardSpec("minecraft:netherite_ingot", 1)
        ));
        cfg.premiumTrack.allowPermissionBypass = false;
        cfg.premiumTrack.bypassPermissionNode = "module_shop_quest.pass.vip";

        cfg.pointsRule.maxLevel = 30;
        cfg.pointsRule.curveMode = "FORMULA";
        cfg.pointsRule.basePointsPerLevel = 100L;
        cfg.pointsRule.stepEveryLevels = 10;
        cfg.pointsRule.stepPointsIncrement = 20L;
        cfg.pointsRule.allowBuyLevels = true;
        cfg.pointsRule.buyLevelStarCoinCost = 150L;
        cfg.pointsRule.milestoneEveryLevels = 5;

        cfg.levels.add(new PassLevelSpec(1, 0L, true,
                new RewardBundleSpec(60L, 0L, List.of(new ItemRewardSpec("minecraft:bread", 16))),
                new RewardBundleSpec(150L, 0L, List.of(
                        new ItemRewardSpec("minecraft:golden_carrot", 12),
                        new ItemRewardSpec("minecraft:emerald", 4)))));
        cfg.levels.add(new PassLevelSpec(5, 0L, true,
                new RewardBundleSpec(120L, 0L, List.of(new ItemRewardSpec("minecraft:diamond", 2))),
                new RewardBundleSpec(280L, 0L, List.of(
                        new ItemRewardSpec("minecraft:diamond", 5),
                        new ItemRewardSpec("minecraft:golden_apple", 2)))));
        cfg.levels.add(new PassLevelSpec(10, 0L, true,
                new RewardBundleSpec(200L, 0L, List.of(
                        new ItemRewardSpec("minecraft:diamond", 4),
                        new ItemRewardSpec("minecraft:experience_bottle", 16))),
                new RewardBundleSpec(450L, 0L, List.of(
                        new ItemRewardSpec("minecraft:diamond", 8),
                        new ItemRewardSpec("minecraft:netherite_scrap", 1)))));
        cfg.levels.add(new PassLevelSpec(15, 0L, true,
                new RewardBundleSpec(260L, 0L, List.of(
                        new ItemRewardSpec("minecraft:emerald_block", 2))),
                new RewardBundleSpec(550L, 0L, List.of(
                        new ItemRewardSpec("minecraft:diamond_block", 1),
                        new ItemRewardSpec("minecraft:golden_apple", 4)))));
        cfg.levels.add(new PassLevelSpec(20, 0L, true,
                new RewardBundleSpec(350L, 0L, List.of(
                        new ItemRewardSpec("minecraft:netherite_scrap", 2))),
                new RewardBundleSpec(750L, 0L, List.of(
                        new ItemRewardSpec("minecraft:netherite_ingot", 1),
                        new ItemRewardSpec("minecraft:totem_of_undying", 1)))));
        cfg.levels.add(new PassLevelSpec(25, 0L, true,
                new RewardBundleSpec(420L, 0L, List.of(
                        new ItemRewardSpec("minecraft:diamond", 8))),
                new RewardBundleSpec(900L, 0L, List.of(
                        new ItemRewardSpec("minecraft:netherite_ingot", 1),
                        new ItemRewardSpec("minecraft:enchanted_golden_apple", 1)))));
        cfg.levels.add(new PassLevelSpec(30, 0L, true,
                new RewardBundleSpec(600L, 0L, List.of(
                        new ItemRewardSpec("minecraft:netherite_ingot", 1),
                        new ItemRewardSpec("minecraft:diamond_block", 1))),
                new RewardBundleSpec(1500L, 0L, List.of(
                        new ItemRewardSpec("minecraft:nether_star", 1),
                        new ItemRewardSpec("minecraft:netherite_ingot", 2),
                        new ItemRewardSpec("minecraft:enchanted_golden_apple", 2)))));
        return cfg;
    }

    public static QuestPoolsConfig createDefaultQuestPools() {
        QuestPoolsConfig pools = new QuestPoolsConfig();

        pools.dailyPool.add(new QuestDefSpec(
                "d_shop_signin", "商店签到", "完成 1 次每日签到",
                "signin", "module_shop", QuestTaskType.SHOP_SIGN_IN, "", 1, 25,
                new RewardBundleSpec(30L, 35L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_buy_daily", "商店购买", "在每日商店或购物城购买 1 次商品",
                "shop_buy", "module_shop", QuestTaskType.SHOP_BUY_ANY, "", 1, 22,
                new RewardBundleSpec(40L, 40L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_sell_buyback", "出售物品", "在每日收购或出货箱出售 1 次物品",
                "shop_sell", "module_shop", QuestTaskType.SHOP_SELL_BUYBACK, "", 1, 22,
                new RewardBundleSpec(45L, 40L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_stall_or_bid", "摊位与拍卖", "在玩家摊位买东西或参与 1 次拍卖出价",
                "market_social", "module_shop", QuestTaskType.STALL_BUY, "", 1, 14,
                new RewardBundleSpec(50L, 45L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_stock_spot", "股市交易", "在股市完成 1 笔买入或卖出成交",
                "stock", "module_shop_stock", QuestTaskType.STOCK_SPOT_TRADE, "", 1, 16,
                new RewardBundleSpec(55L, 45L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_blind_match", "遗迹盲仓", "参与 1 局真人遗迹盲仓",
                "blind", "module_shop_blind", QuestTaskType.BLIND_PARTICIPATE, "", 1, 14,
                new RewardBundleSpec(65L, 50L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_lottery_pull", "抽卡抽奖", "参与 1 次抽卡或刮刮乐",
                "lottery", "lottery", QuestTaskType.LOTTERY_PULL, "", 1, 15,
                new RewardBundleSpec(45L, 40L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_mine_ores", "挖掘矿石", "挖掘 8 个任意矿石方块",
                "vanilla_mine", "minecraft", QuestTaskType.VANILLA_BREAK_BLOCK, "_ore", 8, 12,
                new RewardBundleSpec(35L, 30L, List.of(new ItemRewardSpec("minecraft:torch", 16)))));
        pools.dailyPool.add(new QuestDefSpec(
                "d_kill_mobs", "击杀怪物", "击杀 10 只敌对生物",
                "vanilla_combat", "minecraft", QuestTaskType.VANILLA_KILL_MOB, "", 10, 12,
                new RewardBundleSpec(40L, 35L, List.of(new ItemRewardSpec("minecraft:cooked_beef", 4)))));
        pools.dailyPool.add(new QuestDefSpec(
                "d_fish_catch", "钓鱼", "成功钓起 3 次物品",
                "vanilla_fish", "minecraft", QuestTaskType.VANILLA_FISH, "", 3, 10,
                new RewardBundleSpec(35L, 30L, List.of())));
        pools.dailyPool.add(new QuestDefSpec(
                "d_craft_items", "合成物品", "合成 16 件任意物品",
                "vanilla_craft", "minecraft", QuestTaskType.VANILLA_CRAFT_ITEM, "", 16, 10,
                new RewardBundleSpec(30L, 30L, List.of())));

        pools.weeklyPool.add(new QuestDefSpec(
                "w_signin_5", "累计签到", "本周累计签到 5 次",
                "w_signin", "module_shop", QuestTaskType.SHOP_SIGN_IN, "", 5, 25,
                new RewardBundleSpec(180L, 180L, List.of(new ItemRewardSpec("minecraft:emerald", 4)))));
        pools.weeklyPool.add(new QuestDefSpec(
                "w_shop_buy_6", "商店采购", "本周累计购买 6 次商品",
                "w_buy", "module_shop", QuestTaskType.SHOP_BUY_ANY, "", 6, 20,
                new RewardBundleSpec(200L, 200L, List.of(new ItemRewardSpec("minecraft:diamond", 2)))));
        pools.weeklyPool.add(new QuestDefSpec(
                "w_buyback_6", "批量出售", "本周累计在收购或出货箱出售 6 次",
                "w_sell", "module_shop", QuestTaskType.SHOP_SELL_BUYBACK, "", 6, 20,
                new RewardBundleSpec(220L, 200L, List.of(new ItemRewardSpec("minecraft:diamond", 2)))));
        pools.weeklyPool.add(new QuestDefSpec(
                "w_stock_3", "股市交易", "本周完成 3 笔股票买卖",
                "w_stock", "module_shop_stock", QuestTaskType.STOCK_SPOT_TRADE, "", 3, 15,
                new RewardBundleSpec(240L, 220L, List.of(new ItemRewardSpec("minecraft:golden_apple", 2)))));
        pools.weeklyPool.add(new QuestDefSpec(
                "w_blind_2", "盲仓竞拍", "本周参与 2 局真人遗迹盲仓",
                "w_blind", "module_shop_blind", QuestTaskType.BLIND_PARTICIPATE, "", 2, 14,
                new RewardBundleSpec(260L, 240L, List.of(new ItemRewardSpec("minecraft:diamond", 3)))));
        pools.weeklyPool.add(new QuestDefSpec(
                "w_kill_45", "清理怪物", "本周累计击杀 45 只敌对生物",
                "w_combat", "minecraft", QuestTaskType.VANILLA_KILL_MOB, "", 45, 14,
                new RewardBundleSpec(180L, 160L, List.of(new ItemRewardSpec("minecraft:golden_apple", 1)))));
        pools.weeklyPool.add(new QuestDefSpec(
                "w_mine_32", "挖掘矿石", "本周累计挖掘 32 个矿石方块",
                "w_mine", "minecraft", QuestTaskType.VANILLA_BREAK_BLOCK, "_ore", 32, 14,
                new RewardBundleSpec(180L, 160L, List.of(new ItemRewardSpec("minecraft:iron_ingot", 16)))));

        return pools;
    }

    public static OnlineRewardsConfig createDefaultOnlineRewards() {
        OnlineRewardsConfig cfg = new OnlineRewardsConfig();
        cfg.dailyMilestones.add(new OnlineMilestoneSpec(
                "day_15m", "今日在线 15 分钟", 15,
                new RewardBundleSpec(25L, 25L, List.of(new ItemRewardSpec("minecraft:cooked_salmon", 4)))));
        cfg.dailyMilestones.add(new OnlineMilestoneSpec(
                "day_30m", "今日在线 30 分钟", 30,
                new RewardBundleSpec(45L, 35L, List.of(new ItemRewardSpec("minecraft:golden_carrot", 4)))));
        cfg.dailyMilestones.add(new OnlineMilestoneSpec(
                "day_60m", "今日在线 60 分钟", 60,
                new RewardBundleSpec(80L, 55L, List.of(new ItemRewardSpec("minecraft:emerald", 2)))));

        cfg.weeklyMilestones.add(new OnlineMilestoneSpec(
                "week_120m", "本周在线 120 分钟", 120,
                new RewardBundleSpec(150L, 100L, List.of(new ItemRewardSpec("minecraft:diamond", 2)))));
        cfg.weeklyMilestones.add(new OnlineMilestoneSpec(
                "week_240m", "本周在线 240 分钟", 240,
                new RewardBundleSpec(260L, 150L, List.of(new ItemRewardSpec("minecraft:golden_apple", 2)))));
        cfg.weeklyMilestones.add(new OnlineMilestoneSpec(
                "week_360m", "本周在线 360 分钟", 360,
                new RewardBundleSpec(400L, 220L, List.of(new ItemRewardSpec("minecraft:netherite_scrap", 1)))));
        return cfg;
    }
}
