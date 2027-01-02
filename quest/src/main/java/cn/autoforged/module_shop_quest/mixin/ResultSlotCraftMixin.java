package cn.autoforged.module_shop_quest.mixin;

import cn.autoforged.module_shop_quest.server.QuestEventBridge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 捕获玩家工作台/合成格取走成品事件（包含单击合成与 Shift 批量快捷合成），驱动 VANILLA_CRAFT_ITEM 任务。 */
@Mixin(ResultSlot.class)
public abstract class ResultSlotCraftMixin {
    @Shadow
    @Final
    private Player player;

    @Shadow
    private int removeCount;

    @Inject(method = "checkTakeAchievements", at = @At("HEAD"))
    private void moduleShopQuest$onCrafted(ItemStack stack, CallbackInfo ci) {
        if (this.removeCount > 0 && this.player instanceof ServerPlayer serverPlayer && !stack.isEmpty()) {
            QuestEventBridge.onItemCrafted(serverPlayer, stack, this.removeCount);
        }
    }
}
