package dev.skyblock.platform.fabric.mixin;

import com.mojang.datafixers.util.Pair;
import dev.skyblock.platform.fabric.ReentrancyGate;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser;
import dev.skyblock.platform.sdk.ChatInterceptResult;
import dev.skyblock.platform.sdk.CommandSuggestionEntry;
import dev.skyblock.platform.sdk.ContainerClickDecision;
import dev.skyblock.platform.sdk.EntityCustomNameUpdateEvent;
import dev.skyblock.platform.sdk.EntityDeathEvent;
import dev.skyblock.platform.sdk.EntityEquipmentUpdateEvent;
import dev.skyblock.platform.sdk.EntityLeaveWorldEvent;
import dev.skyblock.platform.sdk.EntityMoveEvent;
import dev.skyblock.platform.sdk.MapDataSnapshot;
import dev.skyblock.platform.sdk.ParticleEvent;
import dev.skyblock.platform.sdk.PlayerTeleportEvent;
import dev.skyblock.platform.sdk.SoundEvent;
import dev.skyblock.platform.sdk.SoundInterceptResult;
import dev.skyblock.platform.sdk.TabCompletionContext;
import dev.skyblock.platform.sdk.TabCompletionResult;
import dev.skyblock.platform.sdk.Vec3d;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundMapItemDataPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Host-owned Mixin exposing outgoing chat/command rewrite hooks, command suggestion rewrite hooks,
 * particle/sound packet intercepts, map updates, and entity/player world observations.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {

    @Shadow
    private ClientLevel level;

    @Shadow
    public abstract void sendChat(String content);

    @Shadow
    public abstract void sendCommand(String command);

    @Shadow
    public abstract void handleCommandSuggestions(ClientboundCommandSuggestionsPacket packet);

    @Shadow
    public abstract void handleSetEntityData(ClientboundSetEntityDataPacket packet);

    @Inject(method = "sendChat", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSendChat(String content, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasOutgoingChatHooks()) return;
        ReentrancyGate gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getOutgoingChatGate();
        if (gate.isActive()) return;
        ChatInterceptResult res = SkyblockPlatformMod.INSTANCE.dispatchOutgoingChat(content, false);
        if (res instanceof ChatInterceptResult.Cancel) {
            ci.cancel();
        } else if (res instanceof ChatInterceptResult.Rewrite rewrite) {
            ci.cancel();
            gate.enterSuppressed();
            try {
                this.sendChat(rewrite.getReplacementText());
            } finally {
                gate.exit();
            }
        }
    }

    @Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSendCommand(String command, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasOutgoingChatHooks() && !SkyblockPlatformMod.INSTANCE.hasClientCommands()) return;
        ReentrancyGate gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getOutgoingChatGate();
        if (gate.isActive()) return;
        ChatInterceptResult res = SkyblockPlatformMod.INSTANCE.dispatchOutgoingChat(command, true);
        if (res instanceof ChatInterceptResult.Cancel) {
            ci.cancel();
        } else if (res instanceof ChatInterceptResult.Rewrite rewrite) {
            ci.cancel();
            gate.enterSuppressed();
            try {
                String rewritten = rewrite.getReplacementText();
                if (rewritten.startsWith("/")) rewritten = rewritten.substring(1);
                this.sendCommand(rewritten);
            } finally {
                gate.exit();
            }
        }
    }

    @Inject(method = "handleCommandSuggestions", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onCommandSuggestions(ClientboundCommandSuggestionsPacket packet, CallbackInfo ci) {
        if (packet == null || !SkyblockPlatformMod.INSTANCE.hasTabCompletionHooks()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        ReentrancyGate gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getCommandSuggestionsGate();
        if (gate.isActive()) return;
        List<CommandSuggestionEntry> entries = new ArrayList<>(packet.suggestions().size());
        for (ClientboundCommandSuggestionsPacket.Entry e : packet.suggestions()) {
            entries.add(new CommandSuggestionEntry(e.text(), e.tooltip().map(Component::getString).orElse(null)));
        }
        TabCompletionResult result = SkyblockPlatformMod.INSTANCE.dispatchCommandSuggestions(
            new TabCompletionContext(null, packet.start(), packet.length(), entries)
        );
        if (result.getStart() == packet.start() && result.getLength() == packet.length() && result.getEntries().equals(entries)) {
            return;
        }
        List<ClientboundCommandSuggestionsPacket.Entry> updated = new ArrayList<>(result.getEntries().size());
        for (CommandSuggestionEntry entry : result.getEntries()) {
            Optional<Component> tip = entry.getTooltip() != null ? Optional.of(Component.literal(entry.getTooltip())) : Optional.empty();
            updated.add(new ClientboundCommandSuggestionsPacket.Entry(entry.getText(), tip));
        }
        ci.cancel();
        gate.enterSuppressed();
        try {
            this.handleCommandSuggestions(new ClientboundCommandSuggestionsPacket(packet.id(), result.getStart(), result.getLength(), updated));
        } finally {
            gate.exit();
        }
    }

    @Inject(method = "handleParticleEvent", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onParticle(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
        if (packet == null || !SkyblockPlatformMod.INSTANCE.hasParticleHooks()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        Identifier typeId = BuiltInRegistries.PARTICLE_TYPE.getKey(packet.particle().getType());
        ParticleEvent evt = new ParticleEvent(
            typeId != null ? typeId.toString() : "",
            new Vec3d(packet.x(), packet.y(), packet.z()),
            new Vec3d(packet.xDist(), packet.yDist(), packet.zDist()),
            packet.xMaxSpeed(),
            packet.count(),
            packet.overrideLimiter()
        );
        if (SkyblockPlatformMod.INSTANCE.dispatchParticle(evt) == ContainerClickDecision.CANCEL) {
            ci.cancel();
        }
    }

    @Inject(method = "handleMapItemData", at = @At("TAIL"))
    private void skyblockPlatform$onMapData(ClientboundMapItemDataPacket packet, CallbackInfo ci) {
        if (packet == null || this.level == null || !SkyblockPlatformMod.INSTANCE.hasMapDataListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        MapItemSavedData saved = this.level.getMapData(packet.mapId());
        if (saved == null) return;
        MapDataSnapshot snap = FabricSkyblockStateParser.INSTANCE.snapshotMapData(packet.mapId().id(), saved);
        SkyblockPlatformMod.INSTANCE.emitMapData(snap);
    }

    @Inject(method = "handleEntityEvent", at = @At("HEAD"))
    private void skyblockPlatform$onEntityEvent(ClientboundEntityEventPacket packet, CallbackInfo ci) {
        if (packet == null || this.level == null || packet.getEventId() != EntityEvent.DEATH) return;
        if (!SkyblockPlatformMod.INSTANCE.hasEntityDeathListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        Entity entity = packet.getEntity(this.level);
        if (entity == null) return;
        SkyblockPlatformMod.INSTANCE.emitEntityDeath(
            new EntityDeathEvent(FabricSkyblockStateParser.INSTANCE.parseEntity(entity))
        );
    }

    @Inject(method = "handleMovePlayer", at = @At("HEAD"))
    private void skyblockPlatform$onPlayerTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        if (packet == null || !SkyblockPlatformMod.INSTANCE.hasPlayerTeleportListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        Vec3 pos = packet.change().position();
        SkyblockPlatformMod.INSTANCE.emitPlayerTeleport(
            new PlayerTeleportEvent(new Vec3d(pos.x, pos.y, pos.z), packet.change().yRot(), packet.change().xRot())
        );
    }

    @Inject(method = "handleMoveEntity", at = @At("HEAD"))
    private void skyblockPlatform$onMoveEntity(ClientboundMoveEntityPacket packet, CallbackInfo ci) {
        if (packet == null || this.level == null || !packet.hasPosition()) return;
        if (!SkyblockPlatformMod.INSTANCE.hasEntityMoveListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        Entity entity = packet.getEntity(this.level);
        if (entity == null) return;
        VecDeltaCodec codec = entity.getPositionCodec();
        Vec3 oldBase = codec.getBase();
        Vec3 newPos = packet.getPositionDelta().decode(codec).endPosition();
        Vec3 delta = newPos.subtract(oldBase);
        SkyblockPlatformMod.INSTANCE.emitEntityMove(
            new EntityMoveEvent(entity.getId(), new Vec3d(newPos.x, newPos.y, newPos.z), new Vec3d(delta.x, delta.y, delta.z))
        );
    }

    @Inject(method = "handleTeleportEntity", at = @At("HEAD"))
    private void skyblockPlatform$onTeleportEntity(ClientboundTeleportEntityPacket packet, CallbackInfo ci) {
        if (packet == null || this.level == null || !SkyblockPlatformMod.INSTANCE.hasEntityMoveListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        Entity entity = this.level.getEntity(packet.id());
        if (entity == null) return;
        Vec3 newPos = packet.change().position();
        Vec3 delta = newPos.subtract(entity.position());
        SkyblockPlatformMod.INSTANCE.emitEntityMove(
            new EntityMoveEvent(packet.id(), new Vec3d(newPos.x, newPos.y, newPos.z), new Vec3d(delta.x, delta.y, delta.z))
        );
    }

    @Inject(method = "handleSoundEvent", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSoundPacket(ClientboundSoundPacket packet, CallbackInfo ci) {
        if (packet == null || !SkyblockPlatformMod.INSTANCE.hasSoundHooks()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        if (SkyblockPlatformMod.INSTANCE.getMixinBridge().getSoundGate().isActive()) return;
        String soundId = packet.getSound().unwrapKey().map(k -> k.identifier().toString()).orElse("");
        SoundEvent event = new SoundEvent(
            soundId,
            packet.getVolume(),
            packet.getPitch(),
            new Vec3d(packet.getX(), packet.getY(), packet.getZ())
        );
        SoundInterceptResult result = SkyblockPlatformMod.INSTANCE.dispatchSound(event);
        if (result instanceof SoundInterceptResult.Cancel) {
            ci.cancel();
        } else if (result instanceof SoundInterceptResult.Modify mod) {
            ci.cancel();
            var gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getSoundGate();
            gate.enterSuppressed();
            try {
                ClientboundSoundPacket modified = new ClientboundSoundPacket(
                    packet.getSound(),
                    packet.getSource(),
                    packet.getX(),
                    packet.getY(),
                    packet.getZ(),
                    mod.getVolume(),
                    mod.getPitch(),
                    packet.getSeed()
                );
                ((net.minecraft.client.multiplayer.ClientPacketListener) (Object) this).handleSoundEvent(modified);
            } finally {
                gate.exit();
            }
        }
    }

    @Inject(method = "handleSetEntityData", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onSetEntityData(ClientboundSetEntityDataPacket packet, CallbackInfo ci) {
        if (packet == null || !SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks()) return;
        var gate = SkyblockPlatformMod.INSTANCE.getMixinBridge().getEntityDataGate();
        if (gate.isActive()) return;
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.player == null || packet.id() != mc.player.getId()) return;
        if (!SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getFixDoubleSneak()) return;
        int poseDataId = EntityAccessor.skyblockPlatform$getDataPose().id();
        List<SynchedEntityData.DataValue<?>> items = packet.packedItems();
        boolean hasPose = false;
        for (SynchedEntityData.DataValue<?> v : items) {
            if (v.id() == poseDataId) {
                hasPose = true;
                break;
            }
        }
        if (!hasPose) return;
        List<SynchedEntityData.DataValue<?>> filtered = new ArrayList<>(items.size() - 1);
        for (SynchedEntityData.DataValue<?> v : items) {
            if (v.id() != poseDataId) filtered.add(v);
        }
        ci.cancel();
        if (!filtered.isEmpty()) {
            gate.enterSuppressed();
            try {
                this.handleSetEntityData(new ClientboundSetEntityDataPacket(packet.id(), filtered));
            } finally {
                gate.exit();
            }
        }
    }

    @Inject(method = "handleSetEntityData", at = @At("TAIL"))
    private void skyblockPlatform$onEntityCustomNameUpdate(ClientboundSetEntityDataPacket packet, CallbackInfo ci) {
        if (packet == null || this.level == null || !SkyblockPlatformMod.INSTANCE.hasEntityCustomNameListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        int customNameDataId = EntityAccessor.skyblockPlatform$getDataCustomName().id();
        boolean hasCustomName = false;
        for (SynchedEntityData.DataValue<?> v : packet.packedItems()) {
            if (v.id() == customNameDataId) {
                hasCustomName = true;
                break;
            }
        }
        if (!hasCustomName) return;
        Entity entity = this.level.getEntity(packet.id());
        if (entity == null) return;
        Component customNameComp = entity.getCustomName();
        String plain = customNameComp != null ? customNameComp.getString() : null;
        String formatted = customNameComp != null
            ? FabricSkyblockStateParser.INSTANCE.toLegacyFormattedString(customNameComp)
            : null;
        String entityType = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        SkyblockPlatformMod.INSTANCE.emitEntityCustomNameUpdate(
            new EntityCustomNameUpdateEvent(
                entity.getId(),
                entityType,
                new Vec3d(entity.getX(), entity.getY(), entity.getZ()),
                plain,
                formatted
            )
        );
    }

    @Inject(method = "handleSetEquipment", at = @At("TAIL"))
    private void skyblockPlatform$onSetEquipment(ClientboundSetEquipmentPacket packet, CallbackInfo ci) {
        if (packet == null || this.level == null || !SkyblockPlatformMod.INSTANCE.hasEntityEquipmentListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        Entity entity = this.level.getEntity(packet.getEntity());
        if (entity == null) return;
        String entityType = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        Vec3d pos = new Vec3d(entity.getX(), entity.getY(), entity.getZ());
        for (Pair<EquipmentSlot, ItemStack> pair : packet.getSlots()) {
            EquipmentSlot slot = pair.getFirst();
            ItemStack stack = pair.getSecond();
            SkyblockPlatformMod.INSTANCE.emitEntityEquipmentUpdate(
                new EntityEquipmentUpdateEvent(
                    entity.getId(),
                    entityType,
                    pos,
                    slot.getName(),
                    FabricSkyblockStateParser.INSTANCE.parseItemOrNull(stack)
                )
            );
        }
    }

    @Inject(method = "handleRemoveEntities", at = @At("HEAD"))
    private void skyblockPlatform$onRemoveEntities(ClientboundRemoveEntitiesPacket packet, CallbackInfo ci) {
        if (packet == null || this.level == null || !SkyblockPlatformMod.INSTANCE.hasEntityLeaveWorldListeners()) return;
        if (!Minecraft.getInstance().isSameThread()) return;
        for (int entityId : packet.entityIds()) {
            Entity entity = this.level.getEntity(entityId);
            if (entity == null) continue;
            String entityType = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            SkyblockPlatformMod.INSTANCE.emitEntityLeaveWorld(
                new EntityLeaveWorldEvent(
                    entityId,
                    entityType,
                    new Vec3d(entity.getX(), entity.getY(), entity.getZ())
                )
            );
        }
    }
}
