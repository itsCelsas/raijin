package dev.skyblock.platform.fabric;

/**
 * Duck interface attached to Minecraft's LivingEntityRenderState to carry per-entity tint and opacity overrides.
 */
public interface LivingEntityRenderStateExt {
    Integer skyblockPlatform$getTintColor();
    void skyblockPlatform$setTintColor(Integer tintColor);
    float skyblockPlatform$getOpacity();
    void skyblockPlatform$setOpacity(float opacity);
}
