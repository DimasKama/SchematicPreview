package ru.dimaskama.schematicpreview.gui.widget;

import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.render.GuiContext;
import net.minecraft.resources.Identifier;

public class SpriteButton extends ButtonGeneric {

    private final Identifier sprite;

    public SpriteButton(int x, int y, int width, int height, Identifier sprite) {
        super(x, y, width, height, "");
        this.sprite = sprite;
        renderDefaultBackground = true;
    }

    @Override
    public void render(GuiContext drawContext, boolean selected) {
        super.render(drawContext, selected);
        if (hovered) {
            drawContext.drawOutline(x - 1, y - 1, width + 2, height + 2, 0xFFFFFFFF);
        }
    }

    @Override
    protected Identifier getTexture(boolean isMouseOver) {
        return sprite;
    }

}
