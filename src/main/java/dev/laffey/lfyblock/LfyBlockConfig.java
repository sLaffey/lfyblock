package dev.laffey.lfyblock;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.level.dimension.DimensionDefaults;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/**
 * Loads, sanitizes and persists {@code config/lfyblock.json}.
 *
 * <p>Published snapshots are treated as immutable: {@link #update(Consumer)}
 * copies the current snapshot, applies the mutator, sanitizes the copy and
 * publishes it before writing it to disk.</p>
 */
public final class LfyBlockConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("lfyblock.json");
    private static final Path TEMP_PATH = PATH.resolveSibling("lfyblock.json.tmp");
    private static final Path BROKEN_PATH = PATH.resolveSibling("lfyblock.json.broken");

    public static final int DEFAULT_PLATFORM_RADIUS = 10;
    public static final int MIN_PLATFORM_RADIUS = 1;
    public static final int MAX_PLATFORM_RADIUS = 256;
    public static final int DEFAULT_NETHER_LAVA_DEPTH = 5;
    public static final int MAX_NETHER_LAVA_DEPTH = DimensionDefaults.NETHER_LEVEL_HEIGHT;
    public static final int DEFAULT_END_KEEP_RADIUS = 48;
    public static final int MIN_END_KEEP_RADIUS = 0;
    public static final int MAX_END_KEEP_RADIUS = 1024;
    public static final int DEFAULT_MASON_FRAME_COST = 6;
    public static final int DEFAULT_MASON_FRAME_COUNT = 12;
    public static final int DEFAULT_MASON_MAX_TRADES = 12;
    public static final int MIN_MASON_VALUE = 1;
    public static final int MAX_MASON_VALUE = 64;

    private static volatile Data data = new Data();

    private LfyBlockConfig() {
    }

    /**
     * Reloads the config file, keeping the current snapshot if the file is broken.
     *
     * @return {@code true} when the config was loaded (or created), {@code false}
     *         when the file was unreadable and the current config was kept
     */
    public static synchronized boolean reload() {
        if (!Files.isRegularFile(PATH)) {
            data = new Data();
            save();
            return true;
        }

        Data loaded;
        try (Reader reader = Files.newBufferedReader(PATH)) {
            JsonElement tree = JsonParser.parseReader(reader);
            if (tree == null || !tree.isJsonObject() || !hasValidFieldTypes(tree.getAsJsonObject())) {
                backupBroken(null);
                return false;
            }
            loaded = GSON.fromJson(tree, Data.class);
        } catch (IOException | JsonParseException | IllegalArgumentException exception) {
            backupBroken(exception);
            return false;
        }

        if (loaded == null) {
            backupBroken(null);
            return false;
        }

        Data before = copy(loaded);
        sanitize(loaded);
        data = loaded;
        if (!sameValues(before, loaded)) {
            save();
        }
        return true;
    }

    /** Rejects JSON values whose type does not match the config field. */
    private static boolean hasValidFieldTypes(JsonObject object) {
        for (String field : new String[]{"endKeepIronBars", "masonTradeEnabled"}) {
            JsonElement element = object.get(field);
            if (element != null && !(element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean())) {
                return false;
            }
        }
        for (String field : new String[]{
                "platformRadius", "netherLavaDepth", "endKeepRadius",
                "masonFrameCost", "masonFrameCount", "masonMaxTrades"
        }) {
            JsonElement element = object.get(field);
            if (element != null && !(element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Moves a broken config aside without overwriting it, keeps the current
     * snapshot, and writes that current snapshot back to the live path so a
     * later reload or restart does not silently fall back to defaults.
     */
    private static void backupBroken(Throwable cause) {
        try {
            Files.move(PATH, BROKEN_PATH, StandardCopyOption.REPLACE_EXISTING);
            if (cause != null) {
                LfyBlock.LOGGER.warn("Failed to read {}, keeping current config; backed up broken file to {}",
                        PATH, BROKEN_PATH, cause);
            } else {
                LfyBlock.LOGGER.warn("Failed to read {}, keeping current config; backed up broken file to {}",
                        PATH, BROKEN_PATH);
            }
        } catch (IOException | RuntimeException exception) {
            LfyBlock.LOGGER.warn("Failed to read {}, keeping current config; could not back up broken file to {}",
                    PATH, BROKEN_PATH, exception);
        }
        save();
    }

    /** Sanitizes values into valid ranges; also used by {@code /lfyblock set} and reload. */
    public static void sanitize(Data config) {
        if (config.platformRadius < MIN_PLATFORM_RADIUS || config.platformRadius > MAX_PLATFORM_RADIUS) {
            config.platformRadius = DEFAULT_PLATFORM_RADIUS;
        }
        if (config.netherLavaDepth < 1 || config.netherLavaDepth > MAX_NETHER_LAVA_DEPTH) {
            config.netherLavaDepth = DEFAULT_NETHER_LAVA_DEPTH;
        }
        if (config.endKeepRadius < MIN_END_KEEP_RADIUS || config.endKeepRadius > MAX_END_KEEP_RADIUS) {
            config.endKeepRadius = DEFAULT_END_KEEP_RADIUS;
        }
        config.masonFrameCost = Math.clamp(config.masonFrameCost, MIN_MASON_VALUE, MAX_MASON_VALUE);
        config.masonFrameCount = Math.clamp(config.masonFrameCount, MIN_MASON_VALUE, MAX_MASON_VALUE);
        config.masonMaxTrades = Math.clamp(config.masonMaxTrades, MIN_MASON_VALUE, MAX_MASON_VALUE);
    }

    /** Writes the current snapshot atomically, never truncating the live file on failure. */
    public static synchronized void save() {
        try {
            Files.createDirectories(PATH.getParent());
            Data snapshot = data;
            try (Writer writer = Files.newBufferedWriter(TEMP_PATH)) {
                GSON.toJson(snapshot, writer);
            }
            try {
                Files.move(TEMP_PATH, PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(TEMP_PATH, PATH, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException exception) {
            try {
                Files.deleteIfExists(TEMP_PATH);
            } catch (IOException deleteException) {
                exception.addSuppressed(deleteException);
            }
            LfyBlock.LOGGER.warn("Failed to write {}", PATH, exception);
        }
    }

    /** Returns the current snapshot; callers must not mutate it. */
    public static Data get() {
        return data;
    }

    /**
     * Copies the current snapshot, applies the mutator, sanitizes the copy and
     * publishes it before saving.
     */
    public static synchronized void update(Consumer<Data> mutator) {
        Data next = copy(data);
        mutator.accept(next);
        sanitize(next);
        data = next;
        save();
    }

    /** Creates an independent copy of the given config snapshot. */
    public static Data copy(Data source) {
        Data copy = new Data();
        copy.platformRadius = source.platformRadius;
        copy.netherLavaDepth = source.netherLavaDepth;
        copy.endKeepRadius = source.endKeepRadius;
        copy.endKeepIronBars = source.endKeepIronBars;
        copy.masonTradeEnabled = source.masonTradeEnabled;
        copy.masonFrameCost = source.masonFrameCost;
        copy.masonFrameCount = source.masonFrameCount;
        copy.masonMaxTrades = source.masonMaxTrades;
        return copy;
    }

    private static boolean sameValues(Data left, Data right) {
        return left.platformRadius == right.platformRadius
                && left.netherLavaDepth == right.netherLavaDepth
                && left.endKeepRadius == right.endKeepRadius
                && left.endKeepIronBars == right.endKeepIronBars
                && left.masonTradeEnabled == right.masonTradeEnabled
                && left.masonFrameCost == right.masonFrameCost
                && left.masonFrameCount == right.masonFrameCount
                && left.masonMaxTrades == right.masonMaxTrades;
    }

    public static final class Data {
        /** Overworld platform radius in blocks (1..256). */
        public int platformRadius = DEFAULT_PLATFORM_RADIUS;
        /** Number of lava source layers at the bottom of the nether. */
        public int netherLavaDepth = DEFAULT_NETHER_LAVA_DEPTH;
        /** Horizontal radius around world origin in which end obsidian/bedrock is kept. */
        public int endKeepRadius = DEFAULT_END_KEEP_RADIUS;
        /** Whether iron bars in the kept end area survive stripping. */
        public boolean endKeepIronBars = false;
        /** Whether the mason master trade is offered. */
        public boolean masonTradeEnabled = true;
        /** Eye of ender cost of the mason trade. */
        public int masonFrameCost = DEFAULT_MASON_FRAME_COST;
        /** End portal frames given by the mason trade. */
        public int masonFrameCount = DEFAULT_MASON_FRAME_COUNT;
        /** Maximum number of mason trade uses per restock. */
        public int masonMaxTrades = DEFAULT_MASON_MAX_TRADES;
    }
}
