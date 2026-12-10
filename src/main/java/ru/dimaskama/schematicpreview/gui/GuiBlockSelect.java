package ru.dimaskama.schematicpreview.gui;

import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiTextFieldGeneric;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.util.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.sdl.SDLMouse;
import ru.dimaskama.schematicpreview.SchematicPreview;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public class GuiBlockSelect extends GuiBase {

    private static final Identifier UNKNOWN_SPRITE_ID = SchematicPreview.id("unknown");
    private static final int WIDTH = 200;
    private static final int HEIGHT = 200;
    private static final int ROWS = 7;
    private static final int COLUMNS = 10;
    private static final int ITEMS_START_Y = 38;
    private final Consumer<Block> blockConsumer;
    private final GuiTextFieldGeneric searchField;
    @Nullable
    private Block selectedBlock;
    protected int x = 0;
    protected int y = 0;
    private List<Block> blocks;
    private int rowIndex = 0;
    private int selectedBlockIndex;

    public GuiBlockSelect(@Nullable Screen parent, String title, @Nullable Block initialBlock, Consumer<Block> blockConsumer) {
        super();
        selectedBlock = initialBlock;
        this.blockConsumer = blockConsumer;
        this.title = title;
        setParent(parent);
        useTitleHierarchy = false;
        updateBlockList("");
        searchField = new GuiTextFieldGeneric(0, 0, WIDTH - 4, 20, font);
        searchField.setHint(Component.translatable("gui.schematicpreview.block_select.search").withStyle(s -> s.withColor(ChatFormatting.GRAY).withItalic(true)));
        searchField.setMaxLengthWrapper(50);
        searchField.setResponder(this::updateBlockList);
    }

    private void updateBlockList(String searchInput) {
        rowIndex = 0;
        boolean searchInputBlank = searchInput.isBlank();
        if (!searchInputBlank) {
            searchInput = searchInput.trim().toLowerCase(Locale.ROOT);
        }
        String finalSearchInput = searchInput;
        blocks = BuiltInRegistries.BLOCK
                .listElements()
                .filter(ref -> searchInputBlank
                                || ref.unwrapKey().get().toString().contains(finalSearchInput)
                                || StringUtils.translate(ref.value().getDescriptionId()).contains(finalSearchInput))
                .map(Holder.Reference::value)
                .sorted(Comparator.comparing(block -> StringUtils.translate(block.getDescriptionId())))
                .toList();
        selectedBlockIndex = blocks.indexOf(selectedBlock);
        movePageTo(selectedBlockIndex);
    }

    private void selectBlock(int index) {
        selectedBlockIndex = index;
        selectedBlock = blocks.get(index);
        movePageTo(index);
    }

    private void movePageTo(int index) {
        if (index != -1) {
            int newRowIndex = rowIndex;
            int itemsOnPage = ROWS * COLUMNS;
            while (index >= newRowIndex * COLUMNS + itemsOnPage) {
                ++newRowIndex;
            }
            while (index < newRowIndex * COLUMNS) {
                --newRowIndex;
            }
            rowIndex = newRowIndex;
        }
    }

    private int getBlockIndexAtUnchecked(double mouseX, double mouseY) {
        int column = Mth.floor((mouseX - x) / 20.0);
        int row = Mth.floor((mouseY - y - ITEMS_START_Y) / 20.0);
        return column >= 0 && column < COLUMNS && row >= 0 && row < ROWS ? (rowIndex + row) * COLUMNS + column :-1;
    }

    private int getBlockIndexAt(double mouseX, double mouseY) {
        int i = getBlockIndexAtUnchecked(mouseX, mouseY);
        return i < blocks.size() ? i : -1;
    }

    @Override
    public boolean onKeyTyped(KeyEvent input) {
        return searchField.isFocused() ? searchField.keyPressed(input) : super.onKeyTyped(input);
    }

    @Override
    public boolean onCharTyped(CharacterEvent input) {
        return searchField.isFocused() ? searchField.charTyped(input) : super.onCharTyped(input);
    }

    @Override
    public boolean onMouseClicked(MouseButtonEvent click, boolean doubleClick) {
        if (click.button() == SDLMouse.SDL_BUTTON_LEFT) {
            int hoveredBlockIndex = getBlockIndexAt(click.x(), click.y());
            if (hoveredBlockIndex != -1) {
                selectBlock(hoveredBlockIndex);
            }
        }
        return searchField.mouseClicked(click, doubleClick) || super.onMouseClicked(click, doubleClick);
    }

    @Override
    public boolean onMouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (getBlockIndexAtUnchecked(mouseX, mouseY) != -1) {
            int newRowIndex = rowIndex + (verticalAmount < 0.0 ? 1 : -1);
            if (newRowIndex >= 0 && newRowIndex * COLUMNS < blocks.size()) {
                rowIndex = newRowIndex;
            }
        }
        return super.onMouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void initGui() {
        super.initGui();
        x = (width - WIDTH) >> 1;
        y = (height - HEIGHT) >> 1;
        addButton(new ButtonGeneric(x + 2, y + HEIGHT - 22, 98, 20, CommonComponents.GUI_OK.getString()), (buttonBase, i) -> {
            if (selectedBlock != null) {
                closeGui(true);
                blockConsumer.accept(selectedBlock);
            }
            return true;
        });
        addButton(new ButtonGeneric(x + 101, y + HEIGHT - 22, 97, 20, CommonComponents.GUI_CANCEL.getString()), (buttonBase, i) -> {
            closeGui(true);
            return true;
        });
        searchField.setX(x + 2);
        searchField.setY(y + 15);
    }

    // Since malilib 0.31 buttons are drawn with the other widgets before drawContents,
    // so the parent screen and the dialog box have to be drawn in the background step
    @Override
    protected void drawScreenBackground(GuiContext drawContext) {
        if (getParent() != null) {
            getParent().extractRenderState(drawContext.getGuiGraphics());
        }

        drawContext.drawOutlinedBox(x, y, WIDTH, HEIGHT, 0xAA000000, 0xFFFFFFFF);
        String title = getTitleString();
        drawContext.drawStringWithShadow(title, x + ((WIDTH - font.width(title)) >> 1), y + 4, 0xFFFFFFFF);
    }

    @Override
    protected void drawTitle(GuiContext drawContext) {
        // The title is drawn inside the dialog box
    }

    @Override
    protected void drawContents(GuiContext drawContext) {
        int mouseX = drawContext.mouseX();
        int mouseY = drawContext.mouseY();
        int hoveredBlockIndex = getBlockIndexAt(mouseX, mouseY);

        int firstIndex = rowIndex * COLUMNS;
        int endIndex = firstIndex + ROWS * COLUMNS;
        for (int i = firstIndex; i < endIndex; i++) {
            if (i < blocks.size()) {
                int pageI = i - firstIndex;
                int itemX = x + (pageI % COLUMNS * 20) + 2;
                int itemY = y + ITEMS_START_Y + (pageI / COLUMNS * 20) + 2;
                drawContext.drawOutlinedBox(
                        itemX, itemY,
                        16, 16,
                        0x22FFFFFF,
                        i == selectedBlockIndex ? 0xFFFFFFFF : i == hoveredBlockIndex ? 0xAAFFFFFF : 0x22FFFFFF
                );
                Block block = blocks.get(i);
                Item item = block.asItem();
                if (item == Items.AIR && block != Blocks.AIR) {
                    drawContext.blitSprite(GuiPipeline.TEXTURED, UNKNOWN_SPRITE_ID, itemX, itemY, 16, 16);
                } else {
                    drawContext.renderItem(item.getDefaultInstance(), itemX, itemY);
                }
            }
        }

        searchField.extractRenderState(drawContext);

        if (hoveredBlockIndex != -1) {
            Block hoveredBlock = blocks.get(hoveredBlockIndex);
            drawContext.drawHoverText(mouseX, mouseY, List.of(
                    StringUtils.translate(hoveredBlock.getDescriptionId()),
                    ChatFormatting.DARK_GRAY + BuiltInRegistries.BLOCK.getKey(hoveredBlock).toString()
            ));
        }
    }

}
