package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Host-owned Mixin observing server ping packets to drive server-tick listeners.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientCommonPacketListenerImplMixin {

    @Inject(method = "handlePing", at = @At("HEAD"))
    private void skyblockPlatform$onPing(ClientboundPingPacket packet, CallbackInfo ci) {
        if (packet == null) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        int id = packet.getId();
        if (id != 0) {
            SkyblockPlatformMod.INSTANCE.emitServerTick(id);
        }
    }
}
