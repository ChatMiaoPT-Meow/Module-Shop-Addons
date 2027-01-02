package cn.autoforged.module_shop_quest.mixin;

import cn.autoforged.module_shop_quest.server.QuestEventBridge;
import java.util.Collection;
import net.minecraft.advancements.triggers.FishingRodHookedTrigger;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 捕获原版钓鱼收杆掉落事件，驱动 VANILLA_FISH 任务。 */
@Mixin(FishingRodHookedTrigger.class)
public abstract class FishingRodHookedMixin {
    @Inject(method = "trigger", at = @At("HEAD"))
    private void moduleShopQuest$onFished(ServerPlayer player, ItemStack rod, FishingHook hook,
            Collection<ItemStack> items, CallbackInfo ci) {
        if (player != null && items != null && !items.isEmpty()) {
            QuestEventBridge.onItemFished(player, items);
        }
    }
}
