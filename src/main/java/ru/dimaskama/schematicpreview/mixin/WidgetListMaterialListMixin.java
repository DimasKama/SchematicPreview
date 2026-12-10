package ru.dimaskama.schematicpreview.mixin;

import com.google.common.collect.ImmutableList;
import fi.dy.masa.litematica.gui.GuiMaterialList;
import fi.dy.masa.litematica.gui.widgets.WidgetListMaterialList;
import fi.dy.masa.litematica.gui.widgets.WidgetMaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListPlacement;
import fi.dy.masa.litematica.materials.MaterialListSchematic;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.malilib.gui.Message;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.util.InfoUtils;
import fi.dy.masa.malilib.util.StringUtils;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.dimaskama.schematicpreview.BlockReplacer;
import ru.dimaskama.schematicpreview.ReplacementStore;
import ru.dimaskama.schematicpreview.gui.GuiBlockSelect;

import java.util.Collection;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;

@Mixin(WidgetListMaterialList.class)
abstract class WidgetListMaterialListMixin {

    @Shadow(remap = false) @Final private GuiMaterialList gui;

    @Inject(
            method = "createListEntryWidget(IIIZLfi/dy/masa/litematica/materials/MaterialListEntry;)Lfi/dy/masa/litematica/gui/widgets/WidgetMaterialListEntry;",
            at = @At("TAIL"),
            remap = false
    )
    private void modifyEntry(int x, int y, int listIndex, boolean isOdd, MaterialListEntry e, CallbackInfoReturnable<WidgetMaterialListEntry> cir) {
        if (gui.getMaterialList() instanceof MaterialListSchematic || gui.getMaterialList() instanceof MaterialListPlacement) {
            WidgetMaterialListEntry entry = cir.getReturnValue();
            String text = StringUtils.translate("gui.schematicpreview.replace_block");
            int w = Minecraft.getInstance().font.width(text);
            ButtonGeneric button = new ButtonGeneric(entry.getX() + entry.getWidth() - w - 53, entry.getY() + ((entry.getHeight() - 20) >> 1), w + 8, 20, text);
            button.setActionListener((b, mouseButton) -> {
                if (e.getStack().getItem() instanceof BlockItem blockItem) {
                    Block oldBlock = blockItem.getBlock();
                    Minecraft.getInstance().gui.setScreen(new GuiBlockSelect(
                            Minecraft.getInstance().gui.screen(),
                            StringUtils.translate("gui.schematicpreview.replace_block.title", StringUtils.translate(oldBlock.getDescriptionId())),
                            oldBlock,
                            newBlock -> {
                                int c = schematicpreview_replaceBlocks(oldBlock, newBlock, gui.getMaterialList());
                                if (c > 0) {
                                    gui.getMaterialList().reCreateMaterialList();
                                }
                                InfoUtils.showInGameMessage(Message.MessageType.INFO, 5000L, "gui.schematicpreview.replace_block.result", c, StringUtils.translate(newBlock.getDescriptionId()));
                            }
                    ));
                }
            });
            ((WidgetContainerInvoker) entry).schematicpreview_addWidget(button);
        }
    }

    @Unique
    private int schematicpreview_replaceBlocks(Block oldBlock, Block newBlock, MaterialListBase materialList) {
        return switch (materialList) {
            case MaterialListSchematic materialListSchematic -> {
                LitematicaSchematic schematic = ((MaterialListSchematicAccessor) materialListSchematic).schematicpreview_schematic();
                ImmutableList<String> regions = ((MaterialListSchematicAccessor) materialListSchematic).schematicpreview_regions();
                yield schematicpreview_replaceBlocks(oldBlock, newBlock, schematic, regions);
            }
            case MaterialListPlacement materialListPlacement -> {
                LitematicaSchematic schematic = ((MaterialListPlacementAccessor) materialListPlacement).schematicpreview_placement().getSchematic();
                yield schematicpreview_replaceBlocks(oldBlock, newBlock, schematic, schematic.getAreas().keySet());
            }
            case null, default -> 0;
        };
    }

    @Unique
    private int schematicpreview_replaceBlocks(Block oldBlock, Block newBlock, LitematicaSchematic schematic, Collection<String> regions) {
        int count = BlockReplacer.replace(schematic, regions, oldBlock, newBlock, true);
        if (count > 0) {
            ReplacementStore.record(schematic, regions, oldBlock, newBlock);
        }
        return count;
    }

}
