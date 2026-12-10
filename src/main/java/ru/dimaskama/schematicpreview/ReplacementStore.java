package ru.dimaskama.schematicpreview;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Block replacements made with the Replace button, remembered per schematic file in config/schematicpreview_replacements.json.
 * Litematica reloads a schematic from disk on a dimension change (and on any other reload), which throws away the in-memory edit;
 * every load re-applies this list in order, so the replaced materials stay replaced. The file on disk is never touched.
 */
public final class ReplacementStore {

    /** One replacement. {@code regions == null} means every region of the schematic. */
    public static final class Entry {
        public String from;
        public String to;
        public List<String> regions;

        Entry(String from, String to, List<String> regions) {
            this.from = from;
            this.to = to;
            this.regions = regions;
        }
    }

    private static final class Data {
        Map<String, List<Entry>> schematics = new LinkedHashMap<>();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve(SchematicPreview.MOD_ID + "_replacements.json");
    private static Data data;

    private ReplacementStore() {}

    private static synchronized Data data() {
        if (data == null) {
            Data loaded = null;
            try {
                if (Files.exists(PATH)) {
                    loaded = GSON.fromJson(Files.readString(PATH), Data.class);
                }
            } catch (IOException | RuntimeException e) {
                SchematicPreview.LOGGER.error("Could not read {}; starting empty (the file is left alone until the next change)", PATH, e);
            }
            data = loaded != null && loaded.schematics != null ? loaded : new Data();
        }
        return data;
    }

    private static String key(Path file) {
        return file.toAbsolutePath().normalize().toString();
    }

    private static Identifier idOf(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block);
    }

    /** Remembers a replacement the user just made. In-memory schematics (no file) cannot be remembered. */
    public static synchronized void record(LitematicaSchematic schematic, Collection<String> regions, Block from, Block to) {
        Path file = schematic.getFile();
        if (file == null || from == to) {
            return;
        }
        boolean all = regions.containsAll(schematic.getAreas().keySet());
        data().schematics.computeIfAbsent(key(file), k -> new ArrayList<>())
                .add(new Entry(idOf(from).toString(), idOf(to).toString(), all ? null : new ArrayList<>(regions)));
        save();
    }

    /** Re-applies the remembered replacements to a schematic that was just read from its file. */
    public static synchronized void reapply(LitematicaSchematic schematic) {
        Path file = schematic.getFile();
        if (file == null) {
            return;
        }
        List<Entry> list = data().schematics.get(key(file));
        if (list == null || list.isEmpty()) {
            return;
        }
        int total = 0;
        for (Entry e : list) {
            Identifier from = Identifier.tryParse(e.from);
            Identifier to = Identifier.tryParse(e.to);
            if (from == null || to == null || !BuiltInRegistries.BLOCK.containsKey(from) || !BuiltInRegistries.BLOCK.containsKey(to)) {
                continue; // a mod that was removed
            }
            Collection<String> regions = e.regions != null ? e.regions : schematic.getAreas().keySet();
            total += BlockReplacer.replace(schematic, regions, BuiltInRegistries.BLOCK.getValue(from), BuiltInRegistries.BLOCK.getValue(to), false);
        }
        SchematicPreview.LOGGER.info("Re-applied {} saved replacements ({} blocks) to {}", list.size(), total, file.getFileName());
    }

    /** All remembered replacements, flattened as "file: from -> to" lines in order, for the list command. */
    public static synchronized List<String> lines() {
        List<String> out = new ArrayList<>();
        data().schematics.forEach((file, list) -> list.forEach(e -> out.add(Path.of(file).getFileName() + ": " + e.from + " -> " + e.to
                + (e.regions == null ? "" : " " + e.regions))));
        return out;
    }

    /** Removes the n-th line of {@link #lines()} (1-based). */
    public static synchronized boolean remove(int number) {
        int i = 0;
        for (var it = data().schematics.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            for (int j = 0; j < e.getValue().size(); j++) {
                if (++i == number) {
                    e.getValue().remove(j);
                    if (e.getValue().isEmpty()) {
                        it.remove();
                    }
                    save();
                    return true;
                }
            }
        }
        return false;
    }

    /** Forgets every replacement of one file name (matched by the file name), or of everything when {@code name} is null. */
    public static synchronized int clear(String name) {
        int n = 0;
        for (var it = data().schematics.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (name == null || Path.of(e.getKey()).getFileName().toString().equals(name)) {
                n += e.getValue().size();
                it.remove();
            }
        }
        if (n > 0) {
            save();
        }
        return n;
    }

    private static void save() {
        try {
            Path tmp = PATH.resolveSibling(PATH.getFileName() + ".tmp");
            Files.createDirectories(PATH.getParent());
            Files.writeString(tmp, GSON.toJson(data()));
            Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            SchematicPreview.LOGGER.error("Could not save {}", PATH, e);
        }
    }
}
