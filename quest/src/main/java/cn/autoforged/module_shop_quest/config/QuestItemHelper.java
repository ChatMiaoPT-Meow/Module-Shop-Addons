package cn.autoforged.module_shop_quest.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * 物品子类型鉴别（TACZ 枪械/配件/弹药/工作台、药水、附魔书等）与富文本防乱码统一工具类（NeoForge 1.21.1）。
 */
public final class QuestItemHelper {
    private static final String[] SUBTYPE_KEYS = {
            "GunId", "AttachmentId", "AmmoId", "BlockId", "Potion"
    };

    private QuestItemHelper() {
    }

    /** 提取决定物品子类型身份的关键鉴别键值（TACZ / 独立组件版 TACZ / 药水 / 附魔书等）。 */
    public static Map<String, String> extractSubtypeProps(ItemStack stack) {
        Map<String, String> props = new LinkedHashMap<>();
        if (stack == null || stack.isEmpty()) {
            return props;
        }
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd != null && !cd.isEmpty()) {
            CompoundTag tag = cd.copyTag();
            for (String key : SUBTYPE_KEYS) {
                if (tag.contains(key, Tag.TAG_STRING)) {
                    String val = tag.getString(key);
                    if (val != null && !val.isBlank()) {
                        props.put(key, val.trim());
                    }
                }
            }
        }
        // 兼容将 GunId / AmmoId / AttachmentId / BlockId 注册为独立 DataComponentType 的 1.21.1 TACZ 分支
        DataComponentPatch patch = stack.getComponentsPatch();
        if (patch != null && !patch.isEmpty()) {
            for (var entry : patch.entrySet()) {
                if (entry.getValue().isEmpty()) {
                    continue;
                }
                ResourceLocation compKey = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(entry.getKey());
                if (compKey == null) {
                    continue;
                }
                String path = compKey.getPath().toLowerCase(Locale.ROOT);
                String mappedKey = null;
                if (path.endsWith("gun_id")) {
                    mappedKey = "GunId";
                } else if (path.endsWith("ammo_id")) {
                    mappedKey = "AmmoId";
                } else if (path.endsWith("attachment_id")) {
                    mappedKey = "AttachmentId";
                } else if (path.endsWith("block_id")) {
                    mappedKey = "BlockId";
                }
                if (mappedKey != null && !props.containsKey(mappedKey)) {
                    String val = extractComponentStringValue(entry.getValue().get());
                    if (val != null && !val.isBlank()) {
                        props.put(mappedKey, val.trim());
                    }
                }
            }
        }
        PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
        if (pc != null && pc.potion().isPresent()) {
            pc.potion().get().unwrapKey().ifPresent(rk -> props.putIfAbsent("Potion", rk.location().toString()));
        }
        ItemEnchantments storedEnch = stack.get(DataComponents.STORED_ENCHANTMENTS);
        if (storedEnch != null && !storedEnch.isEmpty()) {
            List<String> enchIds = new ArrayList<>();
            for (var entry : storedEnch.entrySet()) {
                entry.getKey().unwrapKey().ifPresent(rk -> enchIds.add(rk.location().toString()));
            }
            if (!enchIds.isEmpty()) {
                Collections.sort(enchIds);
                props.put("StoredEnchant", String.join(",", enchIds));
            }
        }
        return props;
    }

    private static String extractComponentStringValue(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            return s;
        }
        if (raw instanceof ResourceLocation rl) {
            return rl.toString();
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || s.contains("@") || s.contains("{") || s.contains("}")) {
            return null;
        }
        return s;
    }

    /** 为物品生成用于任务目标匹配的标准串（含子类型鉴别键如 {@code tacz:modern_kinetic_gun{GunId:"tacz:ak47"}}）。 */
    public static String buildTargetId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String baseId = rl.toString();
        Map<String, String> props = extractSubtypeProps(stack);
        return ConfigModels.formatTargetId(baseId, props);
    }

    /** 生成用于全物品库去重的稳定摘要键（区分不同枪械、附魔书、药水等）。 */
    public static String catalogDedupKey(ItemStack stack) {
        return catalogDedupKey(stack, null);
    }

    public static String catalogDedupKey(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String baseId = rl.toString().toLowerCase(Locale.ROOT);
        Map<String, String> props = extractSubtypeProps(stack);
        if (!props.isEmpty()) {
            return ConfigModels.formatTargetId(baseId, props).toLowerCase(Locale.ROOT);
        }
        String snbt = QuestDataConfig.extractComponentsSnbt(stack, registries);
        if (!snbt.isEmpty()) {
            return baseId + "#" + snbt;
        }
        DataComponentPatch patch = stack.getComponentsPatch();
        if (patch != null && !patch.isEmpty()) {
            return baseId + "#" + patch;
        }
        return baseId;
    }

    /** 将带子类型鉴别键的目标串（如 {@code tacz:modern_kinetic_gun{GunId:"tacz:ak47"}}）还原为可渲染图标的预览栈。 */
    public static ItemStack buildPreviewStackFromTarget(String rawTargetId) {
        if (rawTargetId == null || rawTargetId.isBlank()) {
            return ItemStack.EMPTY;
        }
        String baseId = ConfigModels.extractBaseTargetId(rawTargetId);
        ResourceLocation rl = ResourceLocation.tryParse(baseId.toLowerCase(Locale.ROOT));
        if (rl == null) {
            return ItemStack.EMPTY;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(rl).orElse(Items.AIR);
        if (item == Items.AIR) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(item, 1);
        Map<String, String> props = ConfigModels.parseSubtypeProps(rawTargetId);
        if (!props.isEmpty()) {
            CompoundTag customTag = new CompoundTag();
            for (Map.Entry<String, String> e : props.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k == null || k.isBlank() || v == null || v.isBlank()) {
                    continue;
                }
                if ("Potion".equalsIgnoreCase(k)) {
                    ResourceLocation potRl = ResourceLocation.tryParse(v.trim().toLowerCase(Locale.ROOT));
                    if (potRl != null) {
                        BuiltInRegistries.POTION.getHolder(potRl).ifPresent(h ->
                                stack.set(DataComponents.POTION_CONTENTS, new PotionContents(h)));
                    }
                } else if (!"StoredEnchant".equalsIgnoreCase(k)) {
                    customTag.putString(k, v);
                }
            }
            if (!customTag.isEmpty()) {
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(customTag));
            }
        }
        return stack;
    }

    /** 清洗富文本组件：仅跳过 {@code §k} 混淆乱码段，其余交由码点级清洗精准剔除 PUA/颜色码/控制符，绝不误吞同段正常中文。 */
    public static String cleanDisplayText(Component component) {
        if (component == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try {
            component.visit((style, part) -> {
                if (style.isObfuscated() || part == null || part.isEmpty()) {
                    return Optional.empty();
                }
                sb.append(part);
                return Optional.empty();
            }, Style.EMPTY);
        } catch (Throwable ignored) {
            sb.setLength(0);
            sb.append(component.getString());
        }
        return ConfigModels.cleanDisplayString(sb.toString());
    }

    public static String cleanDisplayString(String raw) {
        return ConfigModels.cleanDisplayString(raw);
    }
}
