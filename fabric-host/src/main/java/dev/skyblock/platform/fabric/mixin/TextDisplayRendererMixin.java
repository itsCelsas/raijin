package dev.skyblock.platform.fabric.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.adapter.HubMapTextureCache;
import dev.skyblock.platform.sdk.VisualEnvironmentOverride;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.entity.state.TextDisplayEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin replacing the Hypixel hub map TextDisplay with a custom registered image quad.
 */
@Mixin(DisplayRenderer.TextDisplayRenderer.class)
public abstract class TextDisplayRendererMixin {

    @Inject(
        method = "submitInner(Lnet/minecraft/client/renderer/entity/state/TextDisplayEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IF)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void skyblockPlatform$replaceHubMap(
        TextDisplayEntityRenderState state,
        PoseStack poseStack,
        SubmitNodeCollector collector,
        int packedLight,
        float partialTicks,
        CallbackInfo ci
    ) {
        if (state == null || state.textRenderState == null) return;
        if (!SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks()) return;
        if (!SkyblockPlatformMod.INSTANCE.hasCustomImages()) return;
        VisualEnvironmentOverride env = SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment();
        String key = env.getHubMapImageKey();
        if (key == null) return;
        Component text = state.textRenderState.text();
        if (text == null || !text.getString().contains("hypixel_skyblock:map")) return;
        var asset = SkyblockPlatformMod.INSTANCE.getCustomImageAsset(key);
        if (asset == null) return;
        Identifier textureId = HubMapTextureCache.INSTANCE.resolve(
            Minecraft.getInstance(),
            asset.getQualifiedKey(),
            asset.getBytes(),
            asset.getContentHash(),
            env.getHubMapCropMode()
        );
        if (textureId == null) return;

        collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(textureId), (pose, vc) -> {
            vc.addVertex(pose, -1f, -0.5f, 0f).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);
            vc.addVertex(pose, 1f, -0.5f, 0f).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);
            vc.addVertex(pose, 1f, 0.5f, 0f).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);
            vc.addVertex(pose, -1f, 0.5f, 0f).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);
        });
        ci.cancel();
    }
}
