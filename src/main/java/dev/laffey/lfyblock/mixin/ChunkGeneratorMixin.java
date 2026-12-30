package dev.laffey.lfyblock.mixin;

import dev.laffey.lfyblock.SkyWorldGen;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs the skyblock stripping right after all features and structure pieces
 * have been placed for a chunk, before lighting is initialized.
 */
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("TAIL"))
    private void lfyblock$stripAfterDecoration(WorldGenLevel level, ChunkAccess chunk,
            StructureManager structureManager, CallbackInfo ci) {
        SkyWorldGen.onApplyBiomeDecorationTail(level, chunk);
    }
}
