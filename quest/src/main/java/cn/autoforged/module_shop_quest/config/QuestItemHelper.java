package cn.autoforged.module_shop_quest.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 物品子类型鉴别（TACZ 枪械/配件/弹药/工作台、药水、附魔书等）与富文本防乱码统一工具类（Forge 1.20.1）。
 */
public final class QuestItemHelper {
    private static final String[] SUBTYPE_KEYS = {
            "GunId", "AttachmentId", "AmmoId", "BlockId", "Potion"
    };

    private QuestItemHelper() {
    }

    /** 提取决定物品子类型身份的关键鉴别键值（TACZ / 药水 / 附魔书等）。 */
    public static Map<String, String> extractSubtypeProps(ItemStack stack) {
        Map<String, String> props = new LinkedHashMap<>();
        if (stack == null || stack.isEmpty() || !stack.hasTag() || stack.getTag() == null) {
            return props;
        }
        CompoundTag tag = stack.getTag();
        for (String key : SUBTYPE_KEYS) {
            if (tag.contains(key, Tag.TAG_STRING)) {
                String val = tag.getString(key);
                if (val != null && !val.isBlank()) {
                    props.put(key, val.trim());
                }
            }
        }
        if (tag.contains("StoredEnchantments", Tag.TAG_LIST)) {
            ListTag enchList = tag.getList("StoredEnchantments", Tag.TAG_COMPOUND);
            List<String> enchIds = new ArrayList<>();
            for (int i = 0; i < enchList.size(); i++) {
                CompoundTag eTag = enchList.getCompound(i);
                String id = eTag.getString("id");
                if (id != null && !id.isBlank()) {
                    ResourceLocation rl = ResourceLocation.tryParse(id.trim());
                    enchIds.add(rl != null ? rl.toString() : id.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (!enchIds.isEmpty()) {
                Collections.sort(enchIds);
                props.put("StoredEnchant", String.join(",", enchIds));
            }
        }
        return props;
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
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String baseId = rl.toString().toLowerCase(Locale.ROOT);
        Map<String, String> props = extractSubtypeProps(stack);
        if (!props.isEmpty()) {
            return ConfigModels.formatTargetId(baseId, props).toLowerCase(Locale.ROOT);
        }
        String snbt = QuestDataConfig.extractComponentsSnbt(stack);
        if (!snbt.isEmpty()) {
            return baseId + "#" + snbt;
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
            CompoundTag tag = new CompoundTag();
            for (Map.Entry<String, String> e : props.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k == null || k.isBlank() || v == null || v.isBlank()) {
                    continue;
                }
                if ("StoredEnchant".equalsIgnoreCase(k)) {
                    ListTag list = new ListTag();
                    for (String enchId : v.split(",")) {
                        String trimmed = enchId.trim();
                        if (!trimmed.isEmpty()) {
                            CompoundTag et = new CompoundTag();
                            et.putString("id", trimmed);
                            et.putShort("lvl", (short) 1);
                            list.add(et);
                        }
                    }
                    if (!list.isEmpty()) {
                        tag.put("StoredEnchantments", list);
                    }
                } else {
                    tag.putString(k, v);
                }
            }
            if (!tag.isEmpty()) {
                stack.setTag(tag);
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
