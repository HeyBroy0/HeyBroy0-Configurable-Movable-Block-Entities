package com.heybroy0.movableblockentities.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeConfigCacheTest {
    @TempDir
    Path tempDir;

    @AfterEach
    void clearRuntimeSnapshot() throws IOException {
        RuntimeConfigCache.load(tempDir.resolve("missing-after-test.properties"));
    }

    @Test
    void writeThenLoadRestoresSettingsAndPrecomputesMaximumNonVanillaCost() throws IOException {
        String movableId = "minecraft:chest";
        String vanillaId = "minecraft:stone";
        RuntimeConfigCache.BlockSettings movable = settings(
                movableId, "MOVABLE", 7, Map.of("FRONT", true, "UP", false)
        );
        RuntimeConfigCache.BlockSettings vanilla = settings(
                vanillaId, "VANILLA", 99, Map.of()
        );
        Path file = tempDir.resolve("runtime.properties");

        RuntimeConfigCache.write(file, Map.of(movableId, movable, vanillaId, vanilla));
        RuntimeConfigCache.load(tempDir.resolve("clear-before-reload.properties"));
        RuntimeConfigCache.load(file);

        assertEquals(movable, RuntimeConfigCache.get(movableId));
        assertEquals(vanilla, RuntimeConfigCache.get(vanillaId));
        assertEquals(7, RuntimeConfigCache.maximumConfiguredPushCost());
        assertEquals(2, RuntimeConfigCache.snapshot().size());
    }

    @Test
    void missingFileClearsBothSettingsAndCachedResolverLimit() throws IOException {
        RuntimeConfigCache.write(
                tempDir.resolve("runtime.properties"),
                Map.of("minecraft:chest", settings("minecraft:chest", "MOVABLE", 20, Map.of()))
        );

        RuntimeConfigCache.load(tempDir.resolve("not-created.properties"));

        assertTrue(RuntimeConfigCache.snapshot().isEmpty());
        assertNull(RuntimeConfigCache.find("minecraft:chest"));
        assertEquals(1, RuntimeConfigCache.maximumConfiguredPushCost());
    }

    @Test
    void malformedAndOutOfRangeNumbersUseSafeDefaultsAndBounds() throws IOException {
        String blockId = "minecraft:chest";
        String prefix = "block." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(blockId.getBytes(StandardCharsets.UTF_8)) + ".";
        Properties properties = new Properties();
        properties.setProperty("format.version", Integer.toString(RuntimeConfigCache.FORMAT_VERSION));
        properties.setProperty(prefix + "id", blockId);
        properties.setProperty(prefix + "movement", "MOVABLE");
        properties.setProperty(prefix + "pushCost", "not-a-number");
        properties.setProperty(prefix + "minimumSquare", "100");
        properties.setProperty(prefix + "depth", "0");
        properties.setProperty(prefix + "face.UP", "true");

        Path file = tempDir.resolve("malformed.properties");
        try (OutputStream output = Files.newOutputStream(file)) {
            properties.store(output, "test data");
        }

        RuntimeConfigCache.load(file);
        RuntimeConfigCache.BlockSettings loaded = RuntimeConfigCache.get(blockId);

        assertEquals(1, loaded.pushCost());
        assertEquals(16, loaded.minimumSquare());
        assertEquals(1, loaded.depth());
        assertEquals(Boolean.TRUE, loaded.faces().get("UP"));
        assertEquals(1, RuntimeConfigCache.maximumConfiguredPushCost());
    }

    @Test
    void futureFormatDoesNotReplaceTheLastGoodSnapshot() throws IOException {
        String blockId = "minecraft:chest";
        RuntimeConfigCache.BlockSettings original = settings(
                blockId, "MOVABLE", 9, Map.of("BACK", true)
        );
        RuntimeConfigCache.write(
                tempDir.resolve("valid.properties"),
                Map.of(blockId, original)
        );

        Path futureFile = tempDir.resolve("future.properties");
        Files.writeString(futureFile, "format.version=999\n", StandardCharsets.ISO_8859_1);

        assertThrows(IOException.class, () -> RuntimeConfigCache.load(futureFile));
        assertEquals(original, RuntimeConfigCache.get(blockId));
        assertEquals(9, RuntimeConfigCache.maximumConfiguredPushCost());
    }

    @Test
    void snapshotsAndNestedFaceSettingsAreImmutable() throws IOException {
        String blockId = "minecraft:chest";
        RuntimeConfigCache.write(
                tempDir.resolve("runtime.properties"),
                Map.of(blockId, settings(blockId, "MOVABLE", 3, Map.of("LEFT", true)))
        );

        assertThrows(UnsupportedOperationException.class,
                () -> RuntimeConfigCache.snapshot().put("minecraft:stone",
                        RuntimeConfigCache.BlockSettings.defaults("minecraft:stone")));
        assertThrows(UnsupportedOperationException.class,
                () -> RuntimeConfigCache.get(blockId).faces().put("RIGHT", true));
        assertFalse(RuntimeConfigCache.snapshot().isEmpty());
    }

    @Test
    void unknownBlocksReceiveVanillaDefaultsWithoutBecomingConfiguredEntries() {
        assertEquals(RuntimeConfigCache.BlockSettings.defaults("minecraft:stone"),
                RuntimeConfigCache.get("minecraft:stone"));
        assertEquals(RuntimeConfigCache.BlockSettings.defaults(""),
                RuntimeConfigCache.get(null));
        assertNull(RuntimeConfigCache.find("minecraft:stone"));
    }

    @Test
    void mismatchedMapKeysAreDiscardedOnWrite() throws IOException {
        RuntimeConfigCache.BlockSettings wrongKey = settings(
                "minecraft:stone", "MOVABLE", 4, Map.of()
        );

        RuntimeConfigCache.write(
                tempDir.resolve("runtime.properties"),
                Map.of("minecraft:dirt", wrongKey)
        );

        assertTrue(RuntimeConfigCache.snapshot().isEmpty());
        assertEquals(1, RuntimeConfigCache.maximumConfiguredPushCost());
    }

    private static RuntimeConfigCache.BlockSettings settings(
            String id, String movement, int pushCost, Map<String, Boolean> faces
    ) {
        return new RuntimeConfigCache.BlockSettings(
                id, movement, "VANILLA", pushCost, "VANILLA",
                "OUTLINE", 3, 2, "AUTO", "AUTO", faces, null
        );
    }
}
