package ru.dimaskama.schematicpreview;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

import java.util.List;

/** /schematicpreview replacements [list | remove &lt;n&gt; | clear]: look at and undo the saved replacements. */
public final class ReplacementCommand {

    private ReplacementCommand() {}

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
                ClientCommands.literal(SchematicPreview.MOD_ID)
                        .then(ClientCommands.literal("replacements")
                                .executes(ctx -> list(ctx.getSource()))
                                .then(ClientCommands.literal("list").executes(ctx -> list(ctx.getSource())))
                                .then(ClientCommands.literal("remove")
                                        .then(ClientCommands.argument("number", IntegerArgumentType.integer(1))
                                                .executes(ctx -> {
                                                    int n = IntegerArgumentType.getInteger(ctx, "number");
                                                    boolean ok = ReplacementStore.remove(n);
                                                    ctx.getSource().sendFeedback(Component.translatable(ok
                                                            ? "schematicpreview.replacements.removed" : "schematicpreview.replacements.none", n));
                                                    return ok ? 1 : 0;
                                                })))
                                .then(ClientCommands.literal("clear").executes(ctx -> {
                                    int n = ReplacementStore.clear(null);
                                    ctx.getSource().sendFeedback(Component.translatable("schematicpreview.replacements.cleared", n));
                                    return n;
                                })))));
    }

    private static int list(FabricClientCommandSource source) {
        List<String> lines = ReplacementStore.lines();
        if (lines.isEmpty()) {
            source.sendFeedback(Component.translatable("schematicpreview.replacements.empty"));
            return 0;
        }
        source.sendFeedback(Component.translatable("schematicpreview.replacements.header", lines.size()));
        for (int i = 0; i < lines.size(); i++) {
            source.sendFeedback(Component.literal("#" + (i + 1) + " " + lines.get(i)));
        }
        return lines.size();
    }
}
