package ru.dimaskama.schematicpreview;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.SchematicMetadata;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.Collection;

/** The block swap itself, shared by the Replace button and by the re-apply that runs whenever a schematic file is loaded. */
public final class BlockReplacer {

    private BlockReplacer() {}

    /**
     * Replaces every {@code oldBlock} with {@code newBlock} (keeping the properties both have) in the given regions.
     *
     * @param userAction true for the button (marks the schematic modified and rebuilds placements); false when re-applying a saved
     *                   replacement while the schematic is being loaded
     * @return how many blocks changed
     */
    public static int replace(LitematicaSchematic schematic, Collection<String> regions, Block oldBlock, Block newBlock, boolean userAction) {
        if (oldBlock == newBlock) {
            return 0;
        }
        int count = 0;
        BlockState newBlockState = newBlock.defaultBlockState();
        Property<?>[] props = oldBlock.defaultBlockState().getProperties().stream().filter(newBlockState::hasProperty).toArray(Property<?>[]::new);
        for (String regionName : regions) {
            LitematicaBlockStateContainer container = schematic.getSubRegionContainer(regionName);
            if (container == null) {
                continue;
            }
            Vec3i size = container.getSize();
            for (int y = 0; y < size.getY(); y++) {
                for (int z = 0; z < size.getZ(); z++) {
                    for (int x = 0; x < size.getX(); x++) {
                        BlockState oldState = container.get(x, y, z);
                        if (oldState.getBlock() == oldBlock) {
                            for (Property<?> prop : props) {
                                newBlockState = copyProp(newBlockState, prop, oldState.getValue(prop));
                            }
                            container.set(x, y, z, newBlockState);
                            ++count;
                        }
                    }
                }
            }
        }
        if (count > 0) {
            SchematicMetadata metadata = schematic.getMetadata();
            boolean oldAir = oldBlock.defaultBlockState().isAir();
            boolean newAir = newBlock.defaultBlockState().isAir();
            if (oldAir != newAir) {
                metadata.setTotalBlocks(metadata.getTotalBlocks() + count * (newAir ? -1 : 1));
            }
            if (userAction) {
                metadata.setTimeModifiedToNow();
                metadata.setModifiedSinceSaved();
                DataManager.getSchematicPlacementManager().markAllPlacementsOfSchematicForRebuild(schematic);
            }
        }
        return count;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> BlockState copyProp(BlockState state, Property<?> prop, Object value) {
        return state.setValue((Property<T>) prop, (T) value);
    }
}
