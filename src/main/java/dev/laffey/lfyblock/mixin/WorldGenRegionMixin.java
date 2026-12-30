package dev.laffey.lfyblock.mixin;

import dev.laffey.lfyblock.SkyWorldGen;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Guards worldgen side effects that would otherwise escape the stripping pass:
 * cross-chunk feature spills (FEATURES may write into the 8 neighbours) and
 * worldgen entities added after or outside the stripped area.
 */
@SuppressWarnings("deprecation")
@Mixin(WorldGenRegion.class)
public abstract class WorldGenRegionMixin {
    @Inject(method = "setBlock", at = @At("HEAD"), cancellable = true)
    private void lfyblock$guardCrossChunkWrite(BlockPos pos, BlockState state, int updateFlags,
            int updateLimit, CallbackInfoReturnable<Boolean> cir) {
        WorldGenRegion region = (WorldGenRegion) (Object) this;
        ServerLevel level = region.getLevel();
        if (SkyWorldGen.shouldCancelWorldGenWrite(level, region.getCenter(), pos, state)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "addFreshEntity", at = @At("HEAD"), cancellable = true)
    private void lfyblock$guardWorldGenEntity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        WorldGenRegion region = (WorldGenRegion) (Object) this;
        ServerLevel level = region.getLevel();
        if (SkyWorldGen.shouldCancelWorldGenEntity(level, region.getCenter(), entity)) {
            cir.setReturnValue(false);
        }
    }
}
