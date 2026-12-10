package ru.dimaskama.schematicpreview.mixin;

import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.dimaskama.schematicpreview.ReplacementStore;

/** Every read of a schematic file (dimension change, reload, browser) gets its saved replacements applied. */
@Mixin(LitematicaSchematic.class)
abstract class LitematicaSchematicMixin {

    @Inject(method = "readFromFile(Lfi/dy/masa/litematica/util/FileType;)Z", at = @At("RETURN"), remap = false)
    private void schematicpreview_reapplyReplacements(@SuppressWarnings("unused") fi.dy.masa.litematica.util.FileType type, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) {
            ReplacementStore.reapply((LitematicaSchematic) (Object) this);
        }
    }
}
