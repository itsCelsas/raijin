package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.ReentrancyGate;
import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.sdk.ChatInterceptResult;
import dev.skyblock.platform.sdk.CommandSuggestionEntry;
import dev.skyblock.platform.sdk.TabCompletionContext;
import dev.skyblock.platform.sdk.TabCompletionResult;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Host-owned Mixin exposing outgoing chat/command rewrite hooks (with destructive command protection)
 * and command suggestion rewrite hooks.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {

    @Shadow
    public abstract void sendChat(String content);

    @Shadow
    public abstract void sendCommand(String command);

    @Shadow
    public abstract void handleCommandSuggestions(ClientboundCommandSuggestionsPacket packet);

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
}
