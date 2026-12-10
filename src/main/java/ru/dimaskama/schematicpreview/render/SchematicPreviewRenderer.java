package ru.dimaskama.schematicpreview.render;

import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import ru.dimaskama.schematicpreview.SchematicPreview;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.Optional;
import java.util.OptionalDouble;

public class SchematicPreviewRenderer implements AutoCloseable {

    private static final int SECTION_SIZE = 16;

    private final WorldSchematicWrapper world;
    private final ModelManager modelManager;
    private final BlockColors blockColors;
    private final BlockEntityRenderDispatcher blockEntityRenderManager;
    private final SubmitNodeStorage submitNodeStorage;
    private final FeatureRenderDispatcher renderDispatcher;
    private final List<SectionEntry> sections = new ArrayList<>();
    private final Vector3f pos = new Vector3f(Float.MIN_VALUE, Float.MIN_VALUE, Float.MIN_VALUE);
    private SectionPos sectionPos = SectionPos.of(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
    private CameraRenderState cameraRenderState;
    private boolean updated;
    private volatile boolean canceled;
    private RenderTarget target;
    private GpuSampler textureSampler;

    public SchematicPreviewRenderer(Minecraft mc) {
        world = new WorldSchematicWrapper(mc);
        modelManager = mc.getModelManager();
        blockColors = mc.getBlockColors();
        blockEntityRenderManager = mc.getBlockEntityRenderDispatcher();
        submitNodeStorage = new SubmitNodeStorage();
        renderDispatcher = mc.gameRenderer.featureRenderDispatcher();
    }

    public void setup(LitematicaSchematic schematic) {
        close();
        world.setSchematic(schematic);

        int height = world.getSize().getY();
        int sectionsX = world.getSize().getX() >>> 4;
        int sectionsY = (height - 1) >> 4;
        int sectionsZ = world.getSize().getZ() >>> 4;

        // Since 26.4 terrain vertices are stored per face with a position packed relative to the section,
        // so the geometry has to be split into 16x16x16 sections like vanilla does
        for (int sectionX = 0; sectionX <= sectionsX; sectionX++) {
            for (int sectionY = 0; sectionY <= sectionsY; sectionY++) {
                for (int sectionZ = 0; sectionZ <= sectionsZ; sectionZ++) {
                    SectionPos sectionPos = SectionPos.of(sectionX, sectionY, sectionZ);
                    sections.add(new SectionEntry(sectionPos, CompletableFuture.supplyAsync(() -> buildSection(sectionPos, height))));
                }
            }
        }
    }

    @Nullable
    private BuiltSection buildSection(SectionPos sectionPos, int height) {
        BuiltSection section = new BuiltSection();
        BlockModelLighter.enableCaching();
        try {
            ModelBlockRenderer blockRenderer = new ModelBlockRenderer(true, true, blockColors);
            FluidRenderer fluidRenderer = new FluidRenderer(modelManager.getFluidStateModelSet());
            BlockPos.MutableBlockPos worldPos = new BlockPos.MutableBlockPos();
            int startX = sectionPos.minBlockX();
            int startY = sectionPos.minBlockY();
            int startZ = sectionPos.minBlockZ();
            int endX = startX + SECTION_SIZE;
            int endY = Math.min(startY + SECTION_SIZE, height);
            int endZ = startZ + SECTION_SIZE;

            BlockQuadOutput blockOutput = (bx, by, bz, quad, inst) ->
                    section.getBuilderByLayer(quad.materialInfo().layer()).addQuad(bx, by, bz, quad, inst);
            FluidRenderer.Output fluidOutput = (layer, fx, fy, fz, quad, tintColor, brightness, lightCoords) ->
                    section.getBuilderByLayer(layer).addFluidQuad(fx, fy, fz, quad, tintColor, brightness, lightCoords);

            for (int y = startY; y < endY; y++) {
                for (int z = startZ; z < endZ; z++) {
                    for (int x = startX; x < endX; x++) {
                        if (canceled) {
                            section.close();
                            return null;
                        }
                        worldPos.set(x, y, z);
                        BlockState state = world.getBlockState(worldPos);
                        FluidState fluid = state.getFluidState();
                        boolean renderFluid = !fluid.isEmpty();
                        boolean renderBlock = state.getRenderShape() == RenderShape.MODEL;

                        try {
                            if (renderFluid) {
                                // FluidRenderer positions the quads relative to the section by itself
                                fluidRenderer.tesselate(world, worldPos, fluidOutput, state, fluid);
                            }
                            if (renderBlock) {
                                BlockStateModel model = modelManager.getBlockStateModelSet().get(state);
                                blockRenderer.tesselateBlock(
                                        blockOutput,
                                        SectionPos.sectionRelative(x),
                                        SectionPos.sectionRelative(y),
                                        SectionPos.sectionRelative(z),
                                        world,
                                        worldPos,
                                        state,
                                        model,
                                        state.getSeed(worldPos)
                                );
                            }
                        } catch (Exception e) {
                            SchematicPreview.LOGGER.debug("Exception while tesselating preview block {} at {}", state, worldPos, e);
                        }
                    }
                }
            }
            return section;
        } catch (Throwable t) {
            SchematicPreview.LOGGER.error("Failed to build preview section {}", sectionPos, t);
            section.close();
            return null;
        } finally {
            BlockModelLighter.clearCache();
        }
    }

    public void prepareRender(CameraRenderState cameraRenderState, RenderTarget target) {
        this.cameraRenderState = cameraRenderState;
        this.target = target;
        updated = !pos.equals((float) cameraRenderState.pos.x, (float) cameraRenderState.pos.y, (float) cameraRenderState.pos.z);
        if (updated) {
            pos.set(cameraRenderState.pos.x, cameraRenderState.pos.y, cameraRenderState.pos.z);
            SectionPos newSectionPos = SectionPos.of(
                    Mth.floor(cameraRenderState.pos.x) >> 4,
                    Mth.floor(cameraRenderState.pos.y) >> 4,
                    Mth.floor(cameraRenderState.pos.z) >> 4
            );
            if (!this.sectionPos.equals(newSectionPos)) {
                this.sectionPos = newSectionPos;
                sections.sort(Comparator.comparingInt(section -> -(
                        Math.abs(section.pos().x() - newSectionPos.x())
                                + Math.abs(section.pos().y() - newSectionPos.y())
                                + Math.abs(section.pos().z() - newSectionPos.z())
                )));
            }
        }
    }

    private ChunkSectionsToRender prepareSections(GpuTextureView blockAtlas) {
        EnumMap<ChunkSectionLayer, List<ChunkSectionsToRender.DrawSeparateDrawGroup>> drawGroupsPerLayer = new EnumMap<>(ChunkSectionLayer.class);
        int maxIndices = 0;
        int texelSize = BindGroupLayouts.TERRAIN_VERTEX_TEXEL_FORMAT.blockSize();

        for (ChunkSectionLayer chunkSectionLayer : ChunkSectionLayer.values()) {
            drawGroupsPerLayer.put(chunkSectionLayer, new ArrayList<>());
        }

        List<DynamicGpuData.ChunkSectionInfo> chunkSectionInfos = new ArrayList<>();

        for (SectionEntry section : sections) {
            BuiltSection built = getIfBuilt(section);
            if (built == null) {
                continue;
            }
            int minX = section.pos().minBlockX();
            int minY = section.pos().minBlockY();
            int minZ = section.pos().minBlockZ();
            VertexSorting vertexSorter = VertexSorting.byDistance(pos.x - minX, pos.y - minY, pos.z - minZ);

            for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
                built.uploadBuffer(layer, vertexSorter);
                if (updated) {
                    built.resortTransparent(layer, vertexSorter);
                }
                SectionBuffers sectionBuffers = built.buffers.get(layer);
                if (sectionBuffers == null) {
                    continue;
                }

                // The vertex buffer contains the per-face data first and the baked quads right after it,
                // the shader needs to know where the baked quads start (in texels), see LevelRenderer#extractSectionDrawGroups
                long faceCount = Long.divideUnsigned(sectionBuffers.indexCount(), 6L);
                int bakedFaceStartIndex = (int) Long.divideUnsigned(faceCount * layer.vertexBufferFaceSize(), texelSize);
                int uniformIndex = chunkSectionInfos.size();
                chunkSectionInfos.add(new DynamicGpuData.ChunkSectionInfo(
                        minX,
                        minY,
                        minZ,
                        1.0F,
                        0,
                        bakedFaceStartIndex
                ));

                IndexType indexType;
                if (sectionBuffers.indexBuffer() == null) {
                    if (sectionBuffers.indexCount() > maxIndices) {
                        maxIndices = sectionBuffers.indexCount();
                    }
                    indexType = null;
                } else {
                    indexType = sectionBuffers.indexType();
                }

                drawGroupsPerLayer.get(layer).add(new ChunkSectionsToRender.DrawSeparateDrawGroup(
                        sectionBuffers.vertexBuffer().slice(),
                        sectionBuffers.indexBuffer() != null ? sectionBuffers.indexBuffer().slice() : null,
                        indexType,
                        List.of(new RenderPass.Draw<>(
                                0,
                                sectionBuffers.indexCount(),
                                0,
                                (gpuBufferSlices, uniformUploader) -> uniformUploader.setUniform("ChunkSection", gpuBufferSlices[uniformIndex])
                        ))
                ));
            }
        }

        // Translucent chunks are sorted back to front, so the furthest one has to be drawn first
        drawGroupsPerLayer.computeIfPresent(ChunkSectionLayer.TRANSLUCENT, (layer, drawGroups) -> drawGroups.reversed());

        GpuBufferSlice terrainTransform = RenderSystem.getDynamicUniforms().writeTerrainTransform(
                RenderSystem.getModelViewMatrixCopy(),
                blockAtlas.getWidth(0),
                blockAtlas.getHeight(0)
        );
        GpuBufferSlice[] gpuBufferSlices = RenderSystem.getDynamicUniforms().writeChunkSections(
                chunkSectionInfos.toArray(new DynamicGpuData.ChunkSectionInfo[0])
        );
        if (maxIndices != 0) {
            // ChunkSectionsToRender only reads the already-sized buffer, and the shared one is not
            // resized again between the level pass and the GUI pass, so grow it here
            RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(maxIndices);
        }
        return new ChunkSectionsToRender.DrawSeparate(terrainTransform, drawGroupsPerLayer, maxIndices, gpuBufferSlices);
    }

    public void renderBlocks() {
        if (target == null) {
            return;
        }
        if (textureSampler == null) {
            textureSampler = RenderSystem.getDevice()
                    .createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, 1, OptionalDouble.empty());
        }
        GpuTextureView blockAtlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
        ChunkSectionsToRender chunkSectionsToRender = prepareSections(blockAtlas);
        renderChunkSectionsLayer(chunkSectionsToRender, blockAtlas, ChunkSectionLayerGroup.OPAQUE);
        renderChunkSectionsLayer(chunkSectionsToRender, blockAtlas, ChunkSectionLayerGroup.TRANSLUCENT);
    }

    private void renderChunkSectionsLayer(ChunkSectionsToRender chunks, GpuTextureView blockAtlas, ChunkSectionLayerGroup group) {
        try (RenderPass renderPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "SchematicPreview " + group.label(),
                RenderPassLayouts.COLOR_DEPTH,
                target.getColorTextureView(),
                Optional.empty(),
                target.getDepthTextureView(),
                OptionalDouble.empty()
        )) {
            RenderSystem.bindDefaultUniforms(renderPass);
            // No improved fog, no wireframe and no water mask in previews
            chunks.renderGroup(group, renderPass, textureSampler, blockAtlas, null, false, false);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public void renderBlockEntities(PoseStack stack, float tickDelta) {
        if (target == null || getBuiltChunksCount() != sections.size()) {
            return;
        }
        world.getBlockEntities().forEach((pos, blockEntitySupplier) -> {
            BlockEntity blockEntity = blockEntitySupplier.get();
            if (blockEntity != null) {
                BlockEntityRenderer renderer = blockEntityRenderManager.getRenderer(blockEntity);
                if (renderer != null) {
                    BlockEntityRenderState renderState = renderer.createRenderState();
                    stack.pushPose();
                    stack.translate(pos.getX() - this.pos.x, pos.getY() - this.pos.y, pos.getZ() - this.pos.z);
                    try {
                        renderer.extractRenderState(blockEntity, renderState, tickDelta, cameraRenderState.pos, null);
                        renderer.submit(renderState, stack, submitNodeStorage, cameraRenderState);
                    } catch (Exception e) {
                        SchematicPreview.LOGGER.debug("Exception while rendering preview block entity", e);
                    }
                    stack.popPose();
                }
            }
        });
        try (
                FeatureRenderDispatcher.PreparedFrame frame = renderDispatcher.prepareFrame(submitNodeStorage);
                RenderPass renderPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                        () -> "SchematicPreview block entities",
                        RenderPassLayouts.COLOR_DEPTH,
                        target.getColorTextureView(),
                        Optional.empty(),
                        target.getDepthTextureView(),
                        OptionalDouble.empty()
                )
        ) {
            RenderSystem.bindDefaultUniforms(renderPass);
            FeatureRenderDispatcher.renderAllFeatures(renderPass, frame);
        }
    }

    public int getBuiltChunksCount() {
        return (int) sections.stream().map(SectionEntry::future).filter(CompletableFuture::isDone).count();
    }

    public boolean isBuildingTerrain() {
        return !sections.isEmpty() && sections.stream().map(SectionEntry::future).noneMatch(CompletableFuture::isDone);
    }

    @Nullable
    private static BuiltSection getIfBuilt(SectionEntry section) {
        CompletableFuture<BuiltSection> future = section.future();
        if (!future.isDone() || future.isCompletedExceptionally()) {
            return null;
        }
        return future.join();
    }

    @Override
    public void close() {
        canceled = true;
        sections.stream()
                .map(SectionEntry::future)
                .map(future -> future.exceptionally(t -> null).join())
                .filter(Objects::nonNull)
                .forEach(BuiltSection::close);
        canceled = false;
        sections.clear();
        pos.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
        sectionPos = SectionPos.of(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
        if (textureSampler != null) {
            textureSampler.close();
            textureSampler = null;
        }
    }

    private record SectionEntry(SectionPos pos, CompletableFuture<@Nullable BuiltSection> future) {}

    private record SectionBuffers(
            GpuBuffer vertexBuffer,
            @Nullable GpuBuffer indexBuffer,
            int indexCount,
            IndexType indexType
    ) implements AutoCloseable {

        @Override
        public void close() {
            vertexBuffer.close();
            if (indexBuffer != null) {
                indexBuffer.close();
            }
        }
    }

    private record BuiltSection(
            Map<ChunkSectionLayer, SectionBufferBuilder> builderCache,
            Map<ChunkSectionLayer, ByteBufferBuilder> allocatorCache,
            Map<ChunkSectionLayer, MeshData.SortState> sortStates,
            Map<ChunkSectionLayer, SectionBuffers> buffers
    ) implements AutoCloseable {

        private BuiltSection() {
            this(new EnumMap<>(ChunkSectionLayer.class), new EnumMap<>(ChunkSectionLayer.class), new EnumMap<>(ChunkSectionLayer.class), new EnumMap<>(ChunkSectionLayer.class));
        }

        private void uploadBuffer(ChunkSectionLayer layer, VertexSorting vertexSorter) {
            if (buffers.containsKey(layer)) {
                return;
            }
            SectionBufferBuilder builder = builderCache.remove(layer);
            if (builder == null) {
                return;
            }
            // The mesh is only needed until it is uploaded: translucent resorting uses the SortState,
            // which keeps its own copy of the quad centroids
            try (MeshData built = builder.build()) {
                if (built == null) {
                    return;
                }
                if (layer == ChunkSectionLayer.TRANSLUCENT) {
                    MeshData.SortState sortState = built.sortQuads(getAllocatorByLayer(layer), vertexSorter, layer);
                    if (sortState != null) {
                        sortStates.put(layer, sortState);
                    }
                }
                // Terrain vertices are read by the shader from a texel buffer since 26.4
                GpuBuffer vertexBuffer = RenderSystem.getDevice().createBuffer(
                        () -> "SchematicPreview vertex buffer",
                        GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST,
                        built.vertexBuffer()
                );
                GpuBuffer indexBuffer = built.indexBuffer() != null
                        ? RenderSystem.getDevice().createBuffer(
                        () -> "SchematicPreview index buffer",
                        GpuBuffer.USAGE_INDEX | GpuBuffer.USAGE_COPY_DST,
                        built.indexBuffer()
                )
                        : null;
                buffers.put(layer, new SectionBuffers(vertexBuffer, indexBuffer, built.drawState().indexCount(), built.drawState().indexType()));
            }
        }

        private void resortTransparent(ChunkSectionLayer layer, VertexSorting vertexSorter) {
            MeshData.SortState sortState = sortStates.get(layer);
            if (sortState == null) {
                return;
            }
            SectionBuffers sectionBuffers = buffers.get(layer);
            if (sectionBuffers == null || sectionBuffers.indexBuffer() == null || sectionBuffers.indexBuffer().isClosed()) {
                return;
            }
            ByteBufferBuilder allocator = getAllocatorByLayer(layer);
            try (ByteBufferBuilder.Result result = sortState.buildSortedIndexBuffer(allocator, vertexSorter)) {
                if (result != null) {
                    RenderSystem.getDevice().createCommandEncoder()
                            .writeToBuffer(sectionBuffers.indexBuffer().slice(), result.byteBuffer());
                }
            }
        }

        private SectionBufferBuilder getBuilderByLayer(ChunkSectionLayer layer) {
            return builderCache.computeIfAbsent(layer, ignored -> new SectionBufferBuilder(
                    getAllocatorByLayer(layer),
                    PrimitiveTopology.QUADS,
                    layer
            ));
        }

        private ByteBufferBuilder getAllocatorByLayer(ChunkSectionLayer layer) {
            return allocatorCache.computeIfAbsent(layer, ignored -> new ByteBufferBuilder(1536));
        }

        @Override
        public void close() {
            allocatorCache.values().forEach(ByteBufferBuilder::close);
            buffers.values().forEach(SectionBuffers::close);
        }
    }

}
