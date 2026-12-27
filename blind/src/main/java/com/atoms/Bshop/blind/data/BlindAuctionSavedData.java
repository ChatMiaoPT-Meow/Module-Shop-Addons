package com.atoms.Bshop.blind.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 盲仓存档：每位玩家的备战配置、最近成交记录、以及「已收门票与高水位竞拍托管但对局尚未结束」的台账。
 * 进行中的对局只在内存里；服务器异常退出后，台账里的门票与托管额会按原锁定币种在下次开服时原路退回。
 */
public class BlindAuctionSavedData extends SavedData {
    private static final String DATA_NAME = "module_shop_blind_v2";
    public static final int HISTORY_LIMIT = 10;

    public static final class Loadout {
        public int zone = 2;
        public int role = 0;
        public boolean single = false;
    }

    /** 托管台账键：按玩家 UUID + 锁定币种键 + 账目类型（门票 / 竞拍托管）隔离，避免热切货币后串账及国库误扣。 */
    public record LedgerKey(UUID player, String currencyTierKey, boolean escrow) {
        public LedgerKey {
            currencyTierKey = currencyTierKey == null ? "" : currencyTierKey;
        }
    }

    private final Map<UUID, Loadout> loadouts = new LinkedHashMap<>();
    private final List<CompoundTag> history = new ArrayList<>();
    private final Map<LedgerKey, Long> feeLedger = new LinkedHashMap<>();

    public static BlindAuctionSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BlindAuctionSavedData::new, BlindAuctionSavedData::load, null), DATA_NAME);
    }

    public Loadout loadout(UUID player) {
        return loadouts.computeIfAbsent(player, k -> new Loadout());
    }

    public List<CompoundTag> history() { return history; }

    public void pushHistory(CompoundTag result) {
        history.add(0, result.copy());
        while (history.size() > HISTORY_LIMIT) history.remove(history.size() - 1);
        setDirty();
    }

    public Map<LedgerKey, Long> feeLedger() { return feeLedger; }

    public void ledgerAdd(UUID player, String currencyTierKey, boolean escrow, long amount) {
        if (amount <= 0L) return;
        feeLedger.merge(new LedgerKey(player, currencyTierKey, escrow), amount, Long::sum);
        setDirty();
    }

    public void ledgerRemove(UUID player, String currencyTierKey, boolean escrow, long amount) {
        if (amount <= 0L) return;
        LedgerKey key = new LedgerKey(player, currencyTierKey, escrow);
        Long left = feeLedger.computeIfPresent(key, (k, v) -> v - amount);
        if (left != null && left <= 0L) feeLedger.remove(key);
        setDirty();
    }

    public static BlindAuctionSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        BlindAuctionSavedData data = new BlindAuctionSavedData();
        ListTag ls = tag.getList("loadouts", Tag.TAG_COMPOUND);
        for (int i = 0; i < ls.size(); i++) {
            CompoundTag e = ls.getCompound(i);
            if (!e.hasUUID("p")) continue;
            Loadout l = new Loadout();
            l.zone = Math.floorMod(e.getInt("zone"), 3);
            l.role = Math.max(0, e.getInt("role"));
            l.single = e.getBoolean("single");
            data.loadouts.put(e.getUUID("p"), l);
        }
        ListTag hs = tag.getList("history", Tag.TAG_COMPOUND);
        for (int i = 0; i < hs.size() && i < HISTORY_LIMIT; i++) data.history.add(hs.getCompound(i));
        ListTag fs = tag.getList("feeLedger", Tag.TAG_COMPOUND);
        for (int i = 0; i < fs.size(); i++) {
            CompoundTag e = fs.getCompound(i);
            if (e.hasUUID("p") && e.getLong("a") > 0L) {
                // 向后兼容旧版纯数字 NBT（不含 "t" 字段视作 "" 星币账本，不含 "e" 标记视作门票）
                String tierKey = e.contains("t", Tag.TAG_STRING) ? e.getString("t") : "";
                boolean escrow = e.getBoolean("e");
                data.feeLedger.merge(new LedgerKey(e.getUUID("p"), tierKey, escrow), e.getLong("a"), Long::sum);
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag ls = new ListTag();
        for (Map.Entry<UUID, Loadout> en : loadouts.entrySet()) {
            CompoundTag e = new CompoundTag();
            e.putUUID("p", en.getKey());
            Loadout l = en.getValue();
            e.putInt("zone", l.zone);
            e.putInt("role", l.role);
            e.putBoolean("single", l.single);
            ls.add(e);
        }
        tag.put("loadouts", ls);
        ListTag hs = new ListTag();
        for (CompoundTag h : history) hs.add(h.copy());
        tag.put("history", hs);
        ListTag fs = new ListTag();
        for (Map.Entry<LedgerKey, Long> en : feeLedger.entrySet()) {
            CompoundTag e = new CompoundTag();
            e.putUUID("p", en.getKey().player());
            e.putString("t", en.getKey().currencyTierKey());
            e.putBoolean("e", en.getKey().escrow());
            e.putLong("a", en.getValue());
            fs.add(e);
        }
        tag.put("feeLedger", fs);
        return tag;
    }
}
