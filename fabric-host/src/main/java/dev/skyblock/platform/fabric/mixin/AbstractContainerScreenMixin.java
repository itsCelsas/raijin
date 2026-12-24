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
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Host-owned production Mixin exposing typed container tooltip, slot overlay,
 * and legit click-validation hooks to sandboxed modules.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin<T extends AbstractContainerMenu> extends Screen {

    @Shadow
    @Final
    protected T menu;

    protected AbstractContainerScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "getTooltipFromContainerItem", at = @At("RETURN"))
    private void skyblockPlatform$appendTooltip(ItemStack stack, CallbackInfoReturnable<List<Component>> cir) {
        if (stack == null || stack.isEmpty()) return;
        List<Component> list = cir.getReturnValue();
        SkyblockItem sbItem = FabricSkyblockStateParser.INSTANCE.parseItem(stack);
        List<String> existing = list.stream().map(Component::getString).toList();
        List<String> extra = SkyblockPlatformMod.INSTANCE.dispatchContainerTooltip(sbItem, existing);
        for (String line : extra) {
            list.add(Component.literal(line));
        }
    }

    @Inject(method = "extractSlot", at = @At("HEAD"))
    private void skyblockPlatform$slotOverlayBefore(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        ContainerSnapshot snap = FabricSkyblockStateParser.INSTANCE.parseContainer(this.title.getString(), this.menu);
        ContainerSlot sdkSlot = new ContainerSlot(slot.index, FabricSkyblockStateParser.INSTANCE.parseItemOrNull(slot.getItem()));
        ContainerSlotOverlay overlay = SkyblockPlatformMod.INSTANCE.dispatchContainerSlotOverlay(snap, sdkSlot);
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

    @Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$validateClick(Slot slot, int slotId, int button, ContainerInput input, CallbackInfo ci) {
        if (slot == null) return;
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
