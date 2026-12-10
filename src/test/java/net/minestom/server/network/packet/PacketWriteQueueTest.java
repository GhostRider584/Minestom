package net.minestom.server.network.packet;

import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.packet.server.common.PluginMessagePacket;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.utils.collection.ConcurrentMessageQueues;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PacketWriteQueueTest {
    @Test
    public void oversizedPacketAtHeadOfQueue() {
        int limit = ServerProperties.MAX_PACKET_SIZE.get();
        var oversized = new PluginMessagePacket("minestom:test", new byte[limit]);
        var queue = ConcurrentMessageQueues.<PluginMessagePacket>mpscUnboundedArrayQueue(16);
        queue.offer(oversized);
        queue.offer(new PluginMessagePacket("minestom:test", new byte[]{1}));
        var buffer = NetworkBuffer.staticBuffer(limit);

        try {
            var exception = assertThrows(IllegalStateException.class,
                    () -> PacketWriting.writeQueue(buffer, queue, 1, PacketWriteQueueTest::write));
            assertTrue(exception.getMessage().contains(PluginMessagePacket.class.getName()));
            assertTrue(exception.getMessage().contains("more than " + limit + " bytes"));
            assertTrue(exception.getMessage().contains("max packet size: " + limit + " bytes"));
        } finally {
            assertSame(oversized, queue.peek());
            assertEquals(2, queue.size());
            assertEquals(0, buffer.writeIndex());
        }
    }

    @Test
    public void flushPacketsBeforeOversizedPacket() {
        int limit = ServerProperties.MAX_PACKET_SIZE.get();
        var first = new PluginMessagePacket("minestom:test", new byte[]{1});
        var oversized = new PluginMessagePacket("minestom:test", new byte[limit]);
        var queue = ConcurrentMessageQueues.<PluginMessagePacket>mpscUnboundedArrayQueue(16);
        queue.offer(first);
        queue.offer(oversized);
        var buffer = NetworkBuffer.staticBuffer(limit);

        PacketWriting.writeQueue(buffer, queue, 2, PacketWriteQueueTest::write);
        var expected = NetworkBuffer.staticBuffer(32);
        write(expected, first);
        assertArrayEquals(expected.read(NetworkBuffer.RAW_BYTES), buffer.read(NetworkBuffer.RAW_BYTES));
        assertSame(oversized, queue.peek());

        buffer.clear();
        assertThrows(IllegalStateException.class,
                () -> PacketWriting.writeQueue(buffer, queue, 2, PacketWriteQueueTest::write));
    }

    private static boolean write(NetworkBuffer buffer, PluginMessagePacket packet) {
        PacketWriting.writeFramedPacket(buffer, PluginMessagePacket.SERIALIZER, 1, packet, 0);
        return true;
    }
}
