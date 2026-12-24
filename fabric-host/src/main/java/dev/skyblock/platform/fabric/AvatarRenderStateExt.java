package dev.skyblock.platform.fabric;

/**
 * Duck interface attached to Minecraft's AvatarRenderState to pass per-entity scale overrides cleanly.
 */
public interface AvatarRenderStateExt {
    float skyblockPlatform$getScaleX();
    float skyblockPlatform$getScaleY();
    float skyblockPlatform$getScaleZ();
    void skyblockPlatform$setScale(float x, float y, float z);
}
