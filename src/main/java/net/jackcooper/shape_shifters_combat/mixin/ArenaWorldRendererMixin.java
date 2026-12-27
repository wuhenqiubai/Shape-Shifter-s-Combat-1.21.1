package net.jackcooper.shape_shifters_combat.mixin;

import net.jackcooper.shape_shifters_combat.client.ArenaScene;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = WorldRenderer.class, priority = 900)
abstract class ArenaWorldRendererMixin {
    // Sodium retains this method. Iris also calls it with its own shadow matrices.
    @Inject(method = "renderLayer", at = @At("RETURN"))
    private void shape_shifters_combat$drawArena(RenderLayer renderLayer,
                                                 double x, double y, double z,
                                                 Matrix4f matrix4f, Matrix4f positionMatrix,
                                                 CallbackInfo ci) {
        if (renderLayer == RenderLayer.getSolid() && ArenaScene.rendering()) {
            MatrixStack matrices = new MatrixStack();
            matrices.peek().getPositionMatrix().mul(matrix4f);
            ArenaScene.draw(matrices, x, y, z);
        }
    }
}
