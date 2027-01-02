package cn.autoforged.module_shop_mobdrop.server;

import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigData.MobDropRule;
import cn.autoforged.module_shop_mobdrop.config.MobDropConfigManager;
import cn.autoforged.module_shop_mobdrop.data.MobDropSavedData;
import cn.autoforged.module_shop_mobdrop.server.AntiFarmTracker.BlockReason;
import cn.autoforged.module_shop_mobdrop.server.AntiFarmTracker.KillContext;
import cn.autoforged.module_shop_mobdrop.server.AntiFarmTracker.Verdict;
import cn.autoforged.module_shop_mobdrop.server.DropRuleMatcher.EntityClass;
import cn.autoforged.module_shop_mobdrop.server.PayoutAggregator.RecordSnapshot;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * 生物生成标记、击杀掉钱与玩家死亡掉星币事件监听器（纯服务端逻辑，Fabric 26.3）。
 */
public final class MobDropEventHandler {
    /** 生物生成来源键名与内存缓存上限。 */
    public static final String TAG_SPAWN_TYPE = "module_shop_mobdrop_spawn_type";
    private static final int MAX_TRACKED_SPAWNS = 32_768;
    private static final Map<UUID, String> SPAWN_TYPES = new ConcurrentHashMap<>();

    private MobDropEventHandler() {
    }

    public static void resetRuntime() {
        SPAWN_TYPES.clear();
    }

    public static void register() {
        // AFTER_DEATH 仅在死亡未被 ALLOW_DEATH 取消时触发，确保复活/免死模组不会误扣星币
        ServerLivingEntityEvents.AFTER_DEATH.register(MobDropEventHandler::onEntityAfterDeath);
    }

    /** 由 MobSpawnTrackerMixin 在 Mob.finalizeSpawn 时调用，记录刷怪笼/刷怪蛋等生成来源。 */
    public static void recordSpawnReason(Mob mob, EntitySpawnReason reason) {
        if (mob == null || reason == null) {
            return;
        }
        if (SPAWN_TYPES.size() >= MAX_TRACKED_SPAWNS) {
            SPAWN_TYPES.clear();
        }
        SPAWN_TYPES.put(mob.getUUID(), reason.name());
    }

    private static void onEntityAfterDeath(LivingEntity victim, DamageSource source) {
        if (victim == null || victim.level().isClientSide()) {
            return;
        }
        if (victim instanceof ServerPlayer deadPlayer) {
            if (deadPlayer instanceof FakePlayer) {
                return;
            }
            ResolvedKiller killer = resolveKiller(deadPlayer, source);
            ServerPlayer pvpKiller = null;
            boolean killerIsFake = false;
            if (killer != null && killer.player() != null && !killer.player().getUUID().equals(deadPlayer.getUUID())) {
                pvpKiller = killer.player();
                killerIsFake = pvpKiller instanceof FakePlayer;
            }
            MobDropManager.handlePlayerDeath(deadPlayer, pvpKiller, killerIsFake);
            return;
        }
        if (victim instanceof Player) {
            return;
        }
        String spawnType = SPAWN_TYPES.remove(victim.getUUID());
        if (spawnType == null) {
            spawnType = "";
        }
        handleMobKill(victim, source, spawnType);
    }

    private static void handleMobKill(LivingEntity victim, DamageSource source, String spawnType) {
        MobDropConfigData cfg = MobDropConfigManager.get();
        if (!cfg.enabled || cfg.rules.isEmpty()) {
            return;
        }

        // 解析击杀归属玩家与是否属于真实玩家直接/投射物/宠物击杀
        ResolvedKiller resolved = resolveKiller(victim, source);
        if (resolved == null) {
            return;
        }
        ServerPlayer killer = resolved.player();
        boolean fakePlayer = killer instanceof FakePlayer;

        // 收集实体 ID、标签、Boss 标识与分类
        Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType());
        if (key == null) {
            return;
        }
        String entityId = key.toString();
        Set<String> entityTags = extractEntityTags(victim);
        boolean isBoss = isBossEntity(victim, entityTags);
        EntityClass entityClass = classifyEntity(victim);

        MobDropRule matched = DropRuleMatcher.match(entityId, entityTags, isBoss, entityClass, cfg.rules);
        if (matched == null) {
            return;
        }

        // 多层防刷怪塔校验（防刷总开关关闭或规则单独豁免时直接放行）
        String dimId = victim.level().dimension().identifier().toString();
        int chunkX = victim.blockPosition().getX() >> 4;
        int chunkZ = victim.blockPosition().getZ() >> 4;
        long nowMs = System.currentTimeMillis();

        KillContext killCtx = new KillContext(
                dimId,
                chunkX,
                chunkZ,
                spawnType,
                fakePlayer,
                resolved.directPlayerKill(),
                isBoss,
                matched.bypassAntiFarm
        );
        Verdict verdict = MobDropManager.antiFarmTracker().evaluate(killCtx, cfg.antiFarm, nowMs);
        if (!verdict.allowed()) {
            if (!fakePlayer) {
                MobDropSavedData.get(killer.level().getServer()).recordAntiFarmBlocked(killer.getUUID());
                if (verdict.reason() == BlockReason.CHUNK_LIMIT
                        && cfg.showActionBar
                        && MobDropManager.shouldSendChunkCapNotice(killer.getUUID(), nowMs)) {
                    killer.sendSystemMessage(
                            Component.translatable("msg.module_shop_mobdrop.actionbar_chunk_capped")
                                    .withStyle(ChatFormatting.YELLOW),
                            true
                    );
                }
            }
            return;
        }

        // 计算抢夺附魔等级并随机掷出本次掉落金额
        int lootingLevel = fakePlayer ? 0 : lootingLevelOf(killer);
        long drop = DropRuleMatcher.rollReward(
                matched,
                lootingLevel,
                cfg.defaultLootingBonusPerLevel,
                verdict.rateMultiplier(),
                cfg.maxSingleDrop,
                ThreadLocalRandom.current()
        );
        if (drop <= 0L) {
            return;
        }

        String mobLabel = victim.getType().getDescription().getString();
        RecordSnapshot snap = MobDropManager.recordDrop(killer, drop, mobLabel);

        if (cfg.showActionBar && !fakePlayer) {
            String currency = MobDropManager.activeCurrencyName();
            Component barMsg;
            if (verdict.rateMultiplier() < 0.999D) {
                int pct = (int) Math.round(verdict.rateMultiplier() * 100.0D);
                barMsg = Component.translatable("msg.module_shop_mobdrop.actionbar_diminished",
                        formatMoney(drop), currency, pct).withStyle(ChatFormatting.GOLD);
            } else if (cfg.aggregateWindowSeconds > 0 && snap.pendingKills() > 1) {
                barMsg = Component.translatable("msg.module_shop_mobdrop.actionbar_batch",
                        formatMoney(drop), currency, formatMoney(snap.pendingTotal()), snap.pendingKills())
                        .withStyle(ChatFormatting.GOLD);
            } else {
                barMsg = Component.translatable("msg.module_shop_mobdrop.actionbar_single",
                        formatMoney(drop), currency).withStyle(ChatFormatting.GOLD);
            }
            killer.sendSystemMessage(barMsg, true);
        }
    }

    private record ResolvedKiller(ServerPlayer player, boolean directPlayerKill) {
    }

    private static ResolvedKiller resolveKiller(LivingEntity victim, DamageSource source) {
        if (source != null) {
            Entity attacker = source.getEntity();
            if (attacker instanceof ServerPlayer sp) {
                return new ResolvedKiller(sp, true);
            }
            if (attacker instanceof OwnableEntity ownable && ownable.getOwner() instanceof ServerPlayer owner) {
                return new ResolvedKiller(owner, true);
            }
            Entity direct = source.getDirectEntity();
            if (direct instanceof ServerPlayer sp) {
                return new ResolvedKiller(sp, true);
            }
        }
        // 非直接致死（摔落、岩浆、窒息、挤压等）：仅记录归属玩家并标记 directPlayerKill = false，交由防刷层决策
        LivingEntity credit = victim.getKillCredit();
        if (credit instanceof ServerPlayer sp) {
            return new ResolvedKiller(sp, false);
        }
        LivingEntity lastHurt = victim.getLastHurtByMob();
        if (lastHurt instanceof ServerPlayer sp) {
            return new ResolvedKiller(sp, false);
        }
        return null;
    }

    private static Set<String> extractEntityTags(LivingEntity entity) {
        Set<String> tags = new HashSet<>();
        entity.getType().builtInRegistryHolder().tags().forEach(tk -> tags.add(tk.location().toString()));
        return tags;
    }

    private static boolean isBossEntity(LivingEntity entity, Set<String> tags) {
        if (entity instanceof EnderDragon
                || entity instanceof WitherBoss
                || entity instanceof Warden
                || entity instanceof ElderGuardian) {
            return true;
        }
        return tags.contains("c:bosses") || tags.contains("neoforge:bosses") || tags.contains("forge:bosses");
    }

    private static EntityClass classifyEntity(LivingEntity entity) {
        MobCategory cat = entity.getType().getCategory();
        if (entity instanceof Enemy || cat == MobCategory.MONSTER) {
            return EntityClass.MONSTER;
        }
        if (cat == MobCategory.CREATURE || cat == MobCategory.AMBIENT
                || cat == MobCategory.WATER_CREATURE || cat == MobCategory.WATER_AMBIENT
                || cat == MobCategory.AXOLOTLS || cat == MobCategory.UNDERGROUND_WATER_CREATURE) {
            return EntityClass.ANIMAL;
        }
        return EntityClass.OTHER;
    }

    private static int lootingLevelOf(ServerPlayer player) {
        try {
            return player.level().registryAccess()
                    .lookup(Registries.ENCHANTMENT)
                    .flatMap(reg -> reg.get(Enchantments.LOOTING))
                    .map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder, player.getMainHandItem()))
                    .orElse(0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String formatMoney(long amount) {
        return String.format("%,d", amount);
    }
}
