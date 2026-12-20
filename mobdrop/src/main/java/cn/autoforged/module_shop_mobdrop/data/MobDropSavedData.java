package cn.autoforged.module_shop_mobdrop.data;

import cn.autoforged.module_shop_mobdrop.MobDropMod;
import com.mojang.serialization.DataResult;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 玩家打怪掉钱统计数据持久化（{@code world/data/module_shop_mobdrop.dat}）。
 */
public final class MobDropSavedData extends SavedData {
    public static final String FILE_ID = "module_shop_mobdrop";

    public static final class PlayerDropStats {
        public long totalEarned;
        public long totalKills;
        public long maxSingleDrop;
        public long todayEpochDay;
        public long todayEarned;
        public long todayKills;
        public long todayAntiFarmBlocked;
        public long totalDeathLost;
        public long todayDeathLost;
        public long totalDeathLossCount;

        public void rollDay(long epochDay) {
            if (this.todayEpochDay != epochDay) {
                this.todayEpochDay = epochDay;
                this.todayEarned = 0L;
                this.todayKills = 0L;
                this.todayAntiFarmBlocked = 0L;
                this.todayDeathLost = 0L;
            }
        }

        public CompoundTag toTag(long currentEpochDay) {
            rollDay(currentEpochDay);
            CompoundTag tag = new CompoundTag();
            tag.putLong("totalEarned", this.totalEarned);
            tag.putLong("totalKills", this.totalKills);
            tag.putLong("maxSingleDrop", this.maxSingleDrop);
            tag.putLong("todayEpochDay", this.todayEpochDay);
            tag.putLong("todayEarned", this.todayEarned);
            tag.putLong("todayKills", this.todayKills);
            tag.putLong("todayAntiFarmBlocked", this.todayAntiFarmBlocked);
            tag.putLong("totalDeathLost", this.totalDeathLost);
            tag.putLong("todayDeathLost", this.todayDeathLost);
            tag.putLong("totalDeathLossCount", this.totalDeathLossCount);
            return tag;
        }

        public static PlayerDropStats fromTag(CompoundTag tag) {
            PlayerDropStats s = new PlayerDropStats();
            if (tag == null) {
                return s;
            }
            s.totalEarned = Math.max(0L, tag.getLongOr("totalEarned", 0L));
            s.totalKills = Math.max(0L, tag.getLongOr("totalKills", 0L));
            s.maxSingleDrop = Math.max(0L, tag.getLongOr("maxSingleDrop", 0L));
            s.todayEpochDay = tag.getLongOr("todayEpochDay", 0L);
            s.todayEarned = Math.max(0L, tag.getLongOr("todayEarned", 0L));
            s.todayKills = Math.max(0L, tag.getLongOr("todayKills", 0L));
            s.todayAntiFarmBlocked = Math.max(0L, tag.getLongOr("todayAntiFarmBlocked", 0L));
            s.totalDeathLost = Math.max(0L, tag.getLongOr("totalDeathLost", 0L));
            s.todayDeathLost = Math.max(0L, tag.getLongOr("todayDeathLost", 0L));
            s.totalDeathLossCount = Math.max(0L, tag.getLongOr("totalDeathLossCount", 0L));
            return s;
        }
    }

    private final Map<UUID, PlayerDropStats> stats = new HashMap<>();

    private static final SavedDataType<MobDropSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(MobDropMod.MODID, FILE_ID),
            level -> new MobDropSavedData(),
            level -> {
                var regs = level == null ? null : level.registryAccess();
                return CompoundTag.CODEC.flatXmap(tag -> {
                    try {
                        return DataResult.success(load(tag, regs));
                    } catch (RuntimeException ex) {
                        return DataResult.error(() -> "Invalid mobdrop saved data: " + ex);
                    }
                }, data -> {
                    try {
                        return DataResult.success(data.save(new CompoundTag(), regs));
                    } catch (RuntimeException ex) {
                        return DataResult.error(() -> "Cannot encode mobdrop saved data: " + ex);
                    }
                });
            });

    public MobDropSavedData() {
    }

    public static MobDropSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public static long currentEpochDay() {
        return LocalDate.now().toEpochDay();
    }

    public PlayerDropStats statsOf(UUID uuid) {
        PlayerDropStats s = stats.computeIfAbsent(uuid, k -> new PlayerDropStats());
        long today = currentEpochDay();
        if (s.todayEpochDay != today) {
            s.rollDay(today);
            setDirty();
        }
        return s;
    }

    public void recordDrop(UUID uuid, long amount) {
        if (uuid == null || amount <= 0L) {
            return;
        }
        PlayerDropStats s = statsOf(uuid);
        s.totalEarned = safeAdd(s.totalEarned, amount);
        s.totalKills++;
        if (amount > s.maxSingleDrop) {
            s.maxSingleDrop = amount;
        }
        s.todayEarned = safeAdd(s.todayEarned, amount);
        s.todayKills++;
        setDirty();
    }

    public void recordAntiFarmBlocked(UUID uuid) {
        if (uuid == null) {
            return;
        }
        PlayerDropStats s = statsOf(uuid);
        s.todayAntiFarmBlocked++;
        setDirty();
    }

    public void recordDeathLoss(UUID uuid, long lostAmount) {
        if (uuid == null || lostAmount <= 0L) {
            return;
        }
        PlayerDropStats s = statsOf(uuid);
        s.totalDeathLost = safeAdd(s.totalDeathLost, lostAmount);
        s.todayDeathLost = safeAdd(s.todayDeathLost, lostAmount);
        s.totalDeathLossCount++;
        setDirty();
    }

    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        long today = currentEpochDay();
        for (Map.Entry<UUID, PlayerDropStats> entry : stats.entrySet()) {
            CompoundTag item = entry.getValue().toTag(today);
            item.store("player", UUIDUtil.CODEC, entry.getKey());
            list.add(item);
        }
        tag.put("players", list);
        return tag;
    }

    public static MobDropSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        MobDropSavedData data = new MobDropSavedData();
        ListTag list = tag.getListOrEmpty("players");
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompoundOrEmpty(i);
            item.read("player", UUIDUtil.CODEC).ifPresent(uuid ->
                    data.stats.put(uuid, PlayerDropStats.fromTag(item)));
        }
        return data;
    }

    private static long safeAdd(long a, long b) {
        long r = a + b;
        return ((a ^ r) & (b ^ r)) < 0L ? Long.MAX_VALUE : r;
    }
}
