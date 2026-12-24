package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser;
import dev.skyblock.platform.sdk.ClickAction;
import dev.skyblock.platform.sdk.ContainerClickDecision;
import dev.skyblock.platform.sdk.ContainerClickEvent;
import dev.skyblock.platform.sdk.ContainerSlot;
import dev.skyblock.platform.sdk.ContainerSlotOverlay;
import dev.skyblock.platform.sdk.ContainerSnapshot;
import dev.skyblock.platform.sdk.SkyblockItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Host-owned production Mixin exposing typed container lifecycle, tooltip rewrite/append,
 * pre/post-item slot overlays, screen render overlays, and legit click-validation hooks.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin<T extends AbstractContainerMenu> extends Screen {

    @Shadow
    @Final
    protected T menu;

    @Shadow
    @Nullable
    protected Slot hoveredSlot;

    @Unique
    @Nullable
    private ContainerSnapshot skyblockPlatform$frameContainerSnapshot;

    protected AbstractContainerScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void skyblockPlatform$onOpen(CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerLifecycleHooks()) return;
        ContainerSnapshot snap = FabricSkyblockStateParser.INSTANCE.parseContainer(this.title.getString(), this.menu);
        SkyblockPlatformMod.INSTANCE.dispatchContainerOpen(snap);
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void skyblockPlatform$onClose(CallbackInfo ci) {
        this.skyblockPlatform$frameContainerSnapshot = null;
        if (!SkyblockPlatformMod.INSTANCE.hasContainerLifecycleHooks()) return;
        SkyblockPlatformMod.INSTANCE.dispatchContainerClose(this.title.getString());
    }

    @Inject(method = "getTooltipFromContainerItem", at = @At("RETURN"))
    private void skyblockPlatform$transformTooltip(ItemStack stack, CallbackInfoReturnable<List<Component>> cir) {
        if (stack == null || stack.isEmpty()) return;
        boolean hasRewrite = SkyblockPlatformMod.INSTANCE.hasContainerTooltipRewriteHooks();
        boolean hasAppend = SkyblockPlatformMod.INSTANCE.hasContainerTooltipAppendHooks();
        if (!hasRewrite && !hasAppend) return;
        List<Component> list = cir.getReturnValue();
        if (list == null) return;

        SkyblockItem sbItem = FabricSkyblockStateParser.INSTANCE.parseItem(stack);
        List<String> existing = list.stream().map(Component::getString).toList();
        List<String> current = existing;

        if (hasRewrite) {
            Integer slotIdx = this.hoveredSlot != null ? this.hoveredSlot.index : null;
            List<String> rewritten = SkyblockPlatformMod.INSTANCE.dispatchContainerTooltipRewrite(
                this.title.getString(),
                slotIdx,
                sbItem,
                existing
            );
            if (!rewritten.equals(existing)) {
                list.clear();
                for (String line : rewritten) {
                    list.add(Component.literal(line));
                }
                current = rewritten;
            }
        }

        if (hasAppend) {
            List<String> extra = SkyblockPlatformMod.INSTANCE.dispatchContainerTooltip(sbItem, current);
            for (String line : extra) {
                list.add(Component.literal(line));
            }
        }
    }

    @Inject(method = "extractSlots", at = @At("HEAD"))
    private void skyblockPlatform$beginSlotsRender(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (SkyblockPlatformMod.INSTANCE.hasContainerSlotOverlayHooks()) {
            this.skyblockPlatform$frameContainerSnapshot =
                FabricSkyblockStateParser.INSTANCE.parseContainer(this.title.getString(), this.menu);
        } else {
            this.skyblockPlatform$frameContainerSnapshot = null;
        }
    }

    @Inject(method = "extractSlots", at = @At("TAIL"))
    private void skyblockPlatform$endSlotsRender(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        this.skyblockPlatform$frameContainerSnapshot = null;
    }

    @Inject(method = "extractSlot", at = @At("HEAD"))
    private void skyblockPlatform$slotOverlayBefore(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        skyblockPlatform$renderSlotOverlay(graphics, slot, false);
    }

    @Inject(method = "extractSlot", at = @At("TAIL"))
    private void skyblockPlatform$slotOverlayAfter(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        skyblockPlatform$renderSlotOverlay(graphics, slot, true);
    }

    @Unique
    private void skyblockPlatform$renderSlotOverlay(GuiGraphicsExtractor graphics, Slot slot, boolean afterItem) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerSlotOverlayHooks()) return;
        ContainerSnapshot snap = this.skyblockPlatform$frameContainerSnapshot;
        if (snap == null) {
            snap = FabricSkyblockStateParser.INSTANCE.parseContainer(this.title.getString(), this.menu);
        }
        ContainerSlot sdkSlot = null;
        List<ContainerSlot> snapSlots = snap.getSlots();
        if (slot.index >= 0 && slot.index < snapSlots.size()) {
            ContainerSlot candidate = snapSlots.get(slot.index);
            if (candidate.getIndex() == slot.index) {
                sdkSlot = candidate;
            }
        }
        if (sdkSlot == null) {
            sdkSlot = new ContainerSlot(slot.index, FabricSkyblockStateParser.INSTANCE.parseItemOrNull(slot.getItem()));
        }
        ContainerSlotOverlay overlay = SkyblockPlatformMod.INSTANCE.dispatchContainerSlotOverlay(snap, sdkSlot, afterItem);
        if (overlay == null) return;
        if (overlay.getBackgroundColor() != null) {
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, overlay.getBackgroundColor());
        }
        if (overlay.getBorderColor() != null) {
            graphics.outline(slot.x, slot.y, 16, 16, overlay.getBorderColor());
        }
        if (overlay.getBadgeText() != null) {
            graphics.text(Minecraft.getInstance().font, overlay.getBadgeText(), slot.x + 1, slot.y + 1, overlay.getBadgeColor(), true);
        }
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void skyblockPlatform$onScreenRender(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasScreenRenderHooks()) return;
        SkyblockPlatformMod.INSTANCE.dispatchScreenRender(this.title.getString(), mouseX, mouseY, graphics);
    }

    @Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$validateClick(Slot slot, int slotId, int button, ContainerInput input, CallbackInfo ci) {
        if (slot == null || !SkyblockPlatformMod.INSTANCE.hasContainerClickHooks()) return;
        ContainerSnapshot snap = FabricSkyblockStateParser.INSTANCE.parseContainer(this.title.getString(), this.menu);
        ContainerSlot sdkSlot = new ContainerSlot(slot.index, FabricSkyblockStateParser.INSTANCE.parseItemOrNull(slot.getItem()));
        ClickAction action = switch (input) {
            case QUICK_MOVE -> button == 1 ? ClickAction.SHIFT_RIGHT : ClickAction.SHIFT_LEFT;
            case SWAP -> ClickAction.NUMBER_KEY;
            case THROW -> ClickAction.DROP;
            case CLONE -> ClickAction.MIDDLE;
            default -> button == 1 ? ClickAction.RIGHT : ClickAction.LEFT;
        };
        ContainerClickDecision decision = SkyblockPlatformMod.INSTANCE.dispatchContainerClick(
            new ContainerClickEvent(snap, sdkSlot, action)
        );
        if (decision == ContainerClickDecision.CANCEL) {
            ci.cancel();
        }
    }
}
