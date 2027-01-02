package cn.autoforged.module_shop_mobdrop.mixin;

import cn.autoforged.module_shop_mobdrop.server.MobDropEventHandler;
import javax.annotation.Nullable;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 记录生物生成来源（用于识别刷怪笼 / 试炼刷怪笼 / 刷怪蛋 / 发射器，防刷怪塔判定）。 */
@Mixin(Mob.class)
public abstract class MobSpawnTrackerMixin {
    @Inject(method = "finalizeSpawn", at = @At("HEAD"))
    private void moduleShopMobDrop$trackSpawn(ServerLevelAccessor level, DifficultyInstance difficulty,
            EntitySpawnReason reason, @Nullable SpawnGroupData spawnData,
            CallbackInfoReturnable<SpawnGroupData> cir) {
        if (level != null && !level.isClientSide() && reason != null) {
            MobDropEventHandler.recordSpawnReason((Mob) (Object) this, reason);
        }
    }
}
