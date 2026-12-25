package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.ContainerInputDispatchBridge;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser;
import dev.skyblock.platform.sdk.ClickAction;
import dev.skyblock.platform.sdk.ContainerClickDecision;
import dev.skyblock.platform.sdk.ContainerClickEvent;
import dev.skyblock.platform.sdk.ContainerInputResult;
import dev.skyblock.platform.sdk.ContainerScreenRenderResult;
import dev.skyblock.platform.sdk.ContainerSlot;
import dev.skyblock.platform.sdk.ContainerSlotOverlay;
import dev.skyblock.platform.sdk.ContainerSnapshot;
import dev.skyblock.platform.sdk.GuiKeyScrollEvent;
import dev.skyblock.platform.sdk.SkyblockItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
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

import java.util.ArrayList;
import java.util.List;

/**
 * Host-owned production Mixin exposing typed container lifecycle, tooltip rewrite/append,
 * pre/post-item slot overlays, custom container pre-render, legit input forwarding, and click validation.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin<T extends AbstractContainerMenu> extends Screen implements ContainerInputDispatchBridge {

    @Shadow
    @Final
    protected T menu;

    @Shadow
    @Nullable
    protected Slot hoveredSlot;

    @Shadow
    protected int leftPos;

    @Shadow
    protected int topPos;

    @Shadow
    @Final
    protected int imageWidth;

    @Shadow
    @Final
    protected int imageHeight;

    @Unique
    @Nullable
    private ContainerSnapshot skyblockPlatform$frameContainerSnapshot;

    protected AbstractContainerScreenMixin(Component title) {
        super(title);
    }

    @Unique
    private ContainerSnapshot skyblockPlatform$snapshot() {
        Integer hovered = this.hoveredSlot != null ? this.hoveredSlot.index : null;
        return FabricSkyblockStateParser.INSTANCE.parseContainer(
            this.title.getString(),
            this.menu,
            hovered,
            this.leftPos,
            this.topPos,
            this.imageWidth,
            this.imageHeight
        );
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void skyblockPlatform$onOpen(CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerLifecycleHooks()) return;
        SkyblockPlatformMod.INSTANCE.dispatchContainerOpen(skyblockPlatform$snapshot());
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void skyblockPlatform$onClose(CallbackInfo ci) {
        this.skyblockPlatform$frameContainerSnapshot = null;
        if (!SkyblockPlatformMod.INSTANCE.hasContainerLifecycleHooks()) return;
        SkyblockPlatformMod.INSTANCE.dispatchContainerClose(this.title.getString());
    }

    @Inject(method = "getTooltipFromContainerItem", at = @At("RETURN"), cancellable = true)
    private void skyblockPlatform$transformTooltip(ItemStack stack, CallbackInfoReturnable<List<Component>> cir) {
        if (stack == null || stack.isEmpty()) return;
        boolean hasRewrite = SkyblockPlatformMod.INSTANCE.hasContainerTooltipRewriteHooks();
        boolean hasAppend = SkyblockPlatformMod.INSTANCE.hasContainerTooltipAppendHooks();
        if (!hasRewrite && !hasAppend) return;
        List<Component> origList = cir.getReturnValue();
        if (origList == null) return;

        SkyblockItem sbItem = FabricSkyblockStateParser.INSTANCE.parseItem(stack);
        List<String> existing = origList.stream().map(Component::getString).toList();
        List<String> current = existing;
        List<Component> working = null;

        if (hasRewrite) {
            Integer slotIdx = this.hoveredSlot != null ? this.hoveredSlot.index : null;
            List<String> rewritten = SkyblockPlatformMod.INSTANCE.dispatchContainerTooltipRewrite(
                this.title.getString(),
                slotIdx,
                sbItem,
                existing
            );
            if (!rewritten.equals(existing)) {
                working = new ArrayList<>(rewritten.size());
                // Preserve rich Component styles for unchanged lines by index
                for (int i = 0; i < rewritten.size(); i++) {
                    String newLine = rewritten.get(i);
                    if (i < origList.size() && newLine.equals(existing.get(i))) {
                        working.add(origList.get(i));
                    } else {
                        working.add(Component.literal(newLine));
                    }
                }
                current = rewritten;
            }
        }

        if (hasAppend) {
            List<String> extra = SkyblockPlatformMod.INSTANCE.dispatchContainerTooltip(sbItem, current);
            if (!extra.isEmpty()) {
                if (working == null) {
                    working = new ArrayList<>(origList);
                }
                for (String line : extra) {
                    working.add(Component.literal(line));
                }
            }
        }

        if (working != null) {
            cir.setReturnValue(working);
        }
    }

    @Inject(method = "extractSlots", at = @At("HEAD"))
    private void skyblockPlatform$beginSlotsRender(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (SkyblockPlatformMod.INSTANCE.hasContainerSlotOverlayHooks()) {
            this.skyblockPlatform$frameContainerSnapshot = skyblockPlatform$snapshot();
        } else {
            this.skyblockPlatform$frameContainerSnapshot = null;
        }
    }

    @Inject(method = "extractSlots", at = @At("TAIL"))
    private void skyblockPlatform$endSlotsRender(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        this.skyblockPlatform$frameContainerSnapshot = null;
    }

    @Inject(method = "extractSlot", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$slotOverlayBefore(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        boolean cancel = skyblockPlatform$renderSlotOverlay(graphics, slot, false);
        if (cancel) {
            ci.cancel();
        }
    }

    @Inject(method = "extractSlot", at = @At("TAIL"))
    private void skyblockPlatform$slotOverlayAfter(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
        skyblockPlatform$renderSlotOverlay(graphics, slot, true);
    }

    @Unique
    private boolean skyblockPlatform$renderSlotOverlay(GuiGraphicsExtractor graphics, Slot slot, boolean afterItem) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerSlotOverlayHooks()) return false;
        ContainerSnapshot snap = this.skyblockPlatform$frameContainerSnapshot;
        if (snap == null) {
            snap = skyblockPlatform$snapshot();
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
        if (overlay == null) return false;
        if (overlay.getBackgroundColor() != null) {
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, overlay.getBackgroundColor());
        }
        if (overlay.getOverlayItem() != null) {
            ItemStack overlayStack = dev.skyblock.platform.fabric.adapter.FabricHudRenderContext2D.resolveCachedItemStack(
                overlay.getOverlayItem().getMinecraftId(),
                overlay.getOverlayItem().getCount()
            );
            if (!overlayStack.isEmpty()) {
                graphics.item(overlayStack, slot.x, slot.y);
            }
        }
        if (overlay.getBorderColor() != null) {
            graphics.outline(slot.x, slot.y, 16, 16, overlay.getBorderColor());
        }
        if (overlay.getBadgeText() != null) {
            graphics.text(Minecraft.getInstance().font, overlay.getBadgeText(), slot.x + 1, slot.y + 1, overlay.getBadgeColor(), true);
        }
        return !afterItem && overlay.getCancelSlotRender();
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onContainerPreRender(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerPreRenderHooks()) return;
        ContainerScreenRenderResult res = SkyblockPlatformMod.INSTANCE.dispatchContainerPreRender(
            skyblockPlatform$snapshot(),
            mouseX,
            mouseY,
            graphics
        );
        if (res.getCancelVanillaRender()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void skyblockPlatform$onScreenRender(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasScreenRenderHooks()) return;
        SkyblockPlatformMod.INSTANCE.dispatchScreenRender(this.title.getString(), mouseX, mouseY, graphics);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onMouseClicked(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerInputHooks() && !SkyblockPlatformMod.INSTANCE.hasGuiInputHooks()) return;
        Minecraft mc = Minecraft.getInstance();
        GuiKeyScrollEvent sdkEvent = new GuiKeyScrollEvent(
            this.title.getString(),
            null,
            0.0,
            null,
            event.button(),
            event.x(),
            event.y(),
            mc.hasControlDown(),
            event.hasShiftDown()
        );
        if (skyblockPlatform$handleInputHooks(sdkEvent)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerInputHooks() && !SkyblockPlatformMod.INSTANCE.hasGuiInputHooks()) return;
        Minecraft mc = Minecraft.getInstance();
        GuiKeyScrollEvent sdkEvent = new GuiKeyScrollEvent(
            this.title.getString(),
            event.key(),
            0.0,
            null,
            null,
            0.0,
            0.0,
            mc.hasControlDown(),
            event.hasShiftDown()
        );
        if (skyblockPlatform$handleInputHooks(sdkEvent)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onMouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY, CallbackInfoReturnable<Boolean> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasContainerInputHooks() && !SkyblockPlatformMod.INSTANCE.hasGuiInputHooks()) return;
        Minecraft mc = Minecraft.getInstance();
        GuiKeyScrollEvent sdkEvent = new GuiKeyScrollEvent(
            this.title.getString(),
            null,
            scrollY,
            null,
            null,
            mouseX,
            mouseY,
            mc.hasControlDown(),
            false
        );
        if (skyblockPlatform$handleInputHooks(sdkEvent)) {
            cir.setReturnValue(true);
        }
    }

    @Override
    public boolean skyblockPlatform$dispatchContainerInput(GuiKeyScrollEvent sdkEvent) {
        return skyblockPlatform$handleInputHooks(sdkEvent);
    }

    @Unique
    private boolean skyblockPlatform$handleInputHooks(GuiKeyScrollEvent sdkEvent) {
        if (SkyblockPlatformMod.INSTANCE.hasContainerInputHooks()) {
            ContainerInputResult res = SkyblockPlatformMod.INSTANCE.dispatchContainerInput(skyblockPlatform$snapshot(), sdkEvent);
            if (res instanceof ContainerInputResult.Cancel) {
                return true;
            }
            if (res instanceof ContainerInputResult.ForwardSlotClick fwd) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.gameMode != null && mc.player != null) {
                    ContainerInput input = switch (fwd.getAction()) {
                        case SHIFT_LEFT, SHIFT_RIGHT -> ContainerInput.QUICK_MOVE;
                        case NUMBER_KEY -> ContainerInput.SWAP;
                        case MIDDLE -> ContainerInput.CLONE;
                        case DROP -> ContainerInput.THROW;
                        case LEFT, RIGHT -> ContainerInput.PICKUP;
                    };
                    int button = switch (fwd.getAction()) {
                        case RIGHT, SHIFT_RIGHT -> 1;
                        case NUMBER_KEY -> fwd.getHotbarButton();
                        case MIDDLE -> 2;
                        default -> 0;
                    };
                    mc.gameMode.handleContainerInput(this.menu.containerId, fwd.getSlotIndex(), button, input, mc.player);
                    if (fwd.getCloseAfter()) {
                        mc.player.closeContainer();
                    }
                }
                return true;
            }
        }
        return SkyblockPlatformMod.INSTANCE.hasGuiInputHooks() && SkyblockPlatformMod.INSTANCE.dispatchGuiInput(sdkEvent);
    }

    @Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$validateClick(Slot slot, int slotId, int button, ContainerInput input, CallbackInfo ci) {
        if (slot == null || !SkyblockPlatformMod.INSTANCE.hasContainerClickHooks()) return;
        ContainerSnapshot snap = skyblockPlatform$snapshot();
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
