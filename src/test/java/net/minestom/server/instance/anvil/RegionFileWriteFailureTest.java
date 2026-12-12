package net.minestom.server.instance.anvil;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RegionFileWriteFailureTest {

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedReplacementPreservesCommittedChunk(boolean failHeader, @TempDir Path directory) throws IOException {
        var path = directory.resolve("r.0.0.mca");
        var committed = CompoundBinaryTag.builder().putString("value", "committed").build();
        var replacement = CompoundBinaryTag.builder().putString("value", "replacement").build();
        var armed = new AtomicBoolean();
        var fault = new IOException("injected write failure");
        var file = new RandomAccessFile(path.toFile(), "rw") {
            @Override
            public void write(byte[] bytes) throws IOException {
                long offset = getFilePointer();
                if ((failHeader ? offset == 0 : offset % 4096 == 5) && armed.compareAndSet(true, false)) {
                    throw fault;
                }
                super.write(bytes);
            }
        };

        try (var region = new RegionFile(file)) {
            region.writeChunkData(0, 0, committed);
            armed.set(true);
            assertSame(fault, assertThrows(IOException.class, () -> region.writeChunkData(0, 0, replacement)));
            assertAll(
                    () -> assertSame(fault, assertThrows(IOException.class,
                            () -> region.writeChunkData(1, 0, replacement)).getCause()),
                    () -> assertEquals(committed, region.readChunkData(0, 0))
            );
        }
        try (var reopened = new RegionFile(path)) {
            assertEquals(committed, reopened.readChunkData(0, 0));
            assertFalse(reopened.hasChunkData(1, 0));
            reopened.writeChunkData(1, 0, replacement);
            assertEquals(replacement, reopened.readChunkData(1, 0));
        }
    }
}
