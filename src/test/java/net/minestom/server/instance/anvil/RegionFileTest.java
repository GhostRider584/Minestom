package net.minestom.server.instance.anvil;

import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.Map;
import java.util.Random;
import java.util.zip.DeflaterOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class RegionFileTest {
    private static final int SECTOR_SIZE = 4096;

    @Test
    public void writeChunkLength(@TempDir Path directory) throws IOException {
        // The length field itself pushes this incompressible record into a second sector.
        byte[] blocks = new byte[4064];
        new Random(0).nextBytes(blocks);
        var chunk = CompoundBinaryTag.builder().putByteArray("blocks", blocks).build();
        var expected = new ByteArrayOutputStream();
        try (var deflater = new DeflaterOutputStream(expected)) {
            BinaryTagIO.writer().writeNamed(Map.entry("", chunk), deflater, BinaryTagIO.Compression.NONE);
        }
        assertEquals(SECTOR_SIZE + 1, Integer.BYTES + 1 + expected.size());

        Path path = directory.resolve("r.0.0.mca");
        try (var region = new RegionFile(path)) {
            region.writeChunkData(0, 0, chunk);
        }
        try (var file = new RandomAccessFile(path.toFile(), "r")) {
            int location = file.readInt();
            assertEquals(2, location & 0xff);
            file.seek((long) (location >>> 8) * SECTOR_SIZE);
            assertEquals(1 + expected.size(), file.readInt());
            assertEquals(2, file.readUnsignedByte());
            byte[] payload = new byte[expected.size()];
            file.readFully(payload);
            assertArrayEquals(expected.toByteArray(), payload);
        }
        // The existing reader also handles the corrected length.
        try (var region = new RegionFile(path)) {
            assertEquals(chunk, region.readChunkData(0, 0));
        }
    }

    @Test
    public void readLegacyChunkLength(@TempDir Path directory) throws IOException {
        var chunk = CompoundBinaryTag.builder().putInt("xPos", 0).putInt("zPos", 0).build();
        Path path = directory.resolve("r.0.0.mca");
        try (var region = new RegionFile(path)) {
            region.writeChunkData(0, 0, chunk);
        }
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            long offset = (long) (file.readInt() >>> 8) * SECTOR_SIZE;
            file.seek(offset);
            int length = file.readInt();
            file.seek(offset);
            file.writeInt(length + Integer.BYTES);
        }
        try (var region = new RegionFile(path)) {
            assertEquals(chunk, region.readChunkData(0, 0));
        }
    }
}
