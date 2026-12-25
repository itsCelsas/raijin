package dev.skyblock.platform.fabric.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Entity.class)
public interface EntityAccessor {
    @Accessor("DATA_POSE")
    static EntityDataAccessor<Pose> skyblockPlatform$getDataPose() {
        throw new AssertionError();
    }
}
