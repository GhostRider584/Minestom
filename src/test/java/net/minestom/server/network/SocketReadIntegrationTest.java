package net.minestom.server.network;

import net.minestom.server.network.packet.PacketReading;
import net.minestom.server.network.packet.PacketVanilla;
import net.minestom.server.network.packet.PacketWriting;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.common.ClientPluginMessagePacket;
import net.minestom.server.network.packet.client.login.ClientLoginAcknowledgedPacket;
import net.minestom.server.network.packet.server.common.PluginMessagePacket;
import net.minestom.server.property.ServerProperties;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
public class SocketReadIntegrationTest {

    @Test
    public void trimmedFrameContainsCompleteDeflateStream(Env env) throws DataFormatException {
        byte[] data = new byte[128 * 1024];
        new Random(918).nextBytes(data);
        var packet = new PluginMessagePacket("a", data);
        var scratch = NetworkBuffer.staticBuffer(6 + 1 + 2 + data.length, env.process());
        var frame = PacketWriting.allocateTrimmedPacket(scratch, PacketVanilla.SERVER_PACKET_PARSER,
                ConnectionState.PLAY, packet, 1);

        int framedLength = frame.read(NetworkBuffer.VAR_INT);
        assertEquals(frame.readableBytes(), framedLength);
        int plainLength = frame.read(NetworkBuffer.VAR_INT);
        assertEquals(data.length + 3, plainLength);
        var inflater = new Inflater();
        try {
            inflater.setInput(frame.read(NetworkBuffer.RAW_BYTES));
            byte[] plain = new byte[plainLength];
            assertEquals(plainLength, inflater.inflate(plain));
            assertTrue(inflater.finished());
            assertEquals(0, inflater.getRemaining());
            assertArrayEquals(data, Arrays.copyOfRange(plain, 3, plain.length));
        } finally {
            inflater.end();
        }
    }

    @Test
    public void expandedFrameMustFitPacketLimit(Env env) {
        int limit = ServerProperties.MAX_PACKET_SIZE.get();
        byte[] data = new byte[limit - 20];
        new Random(772).nextBytes(data);
        var packet = new PluginMessagePacket("a", data);
        for (int capacity : new int[]{limit, limit + 1024}) {
            var scratch = NetworkBuffer.staticBuffer(capacity, env.process());
            assertThrows(IllegalStateException.class, () -> PacketWriting.allocateTrimmedPacket(
                    scratch, PacketVanilla.SERVER_PACKET_PARSER, ConnectionState.PLAY, packet, 1));
            assertEquals(0, scratch.writeIndex());
            var small = new PluginMessagePacket("a", new byte[16]);
            var result = PacketWriting.allocateTrimmedPacket(scratch, PacketVanilla.SERVER_PACKET_PARSER,
                    ConnectionState.PLAY, small, 1);
            int length = result.read(NetworkBuffer.VAR_INT);
            assertEquals(length, result.readableBytes());
        }
    }

    @BeforeAll
    public static void setup(Env env) { // PACKET_POOL
        Assertions.assertNotNull(env.process().registries());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void complete(boolean compressed) throws DataFormatException {
        var packet = new ClientPluginMessagePacket("channel", new byte[2000]);

        var buffer = PacketVanilla.PACKET_POOL.get();
        PacketWriting.writeFramedPacket(buffer, ConnectionState.PLAY, packet, compressed ? 256 : 0);

        var readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Success<ClientPacket>(
                List<PacketReading.ParsedPacket<ClientPacket>> packets1
        ))) {
            throw new AssertionError("Expected a success result, got " + readResult);
        }
        List<ClientPacket> packets = packets1.stream().map(PacketReading.ParsedPacket::packet).toList();
        assertEquals(List.of(packet), packets);
    }

    @Test
    public void loginFramesAreUncompressed() throws DataFormatException {
        var acknowledged = new ClientLoginAcknowledgedPacket();
        var packet = new ClientPluginMessagePacket("channel", new byte[2000]);

        var buffer = PacketVanilla.PACKET_POOL.get();
        PacketWriting.writeFramedPacket(buffer, ConnectionState.LOGIN, acknowledged, 0);
        PacketWriting.writeFramedPacket(buffer, ConnectionState.CONFIGURATION, packet, 256);

        var readResult = PacketReading.readClients(buffer, ConnectionState.LOGIN, true);
        if (!(readResult instanceof PacketReading.Result.Success<ClientPacket>(
                List<PacketReading.ParsedPacket<ClientPacket>> parsed
        ))) {
            throw new AssertionError("Expected a success result, got " + readResult);
        }
        assertEquals(List.of(acknowledged, packet), parsed.stream().map(PacketReading.ParsedPacket::packet).toList());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void completeTwo(boolean compressed) throws DataFormatException {
        var packet = new ClientPluginMessagePacket("channel", new byte[2000]);

        var buffer = PacketVanilla.PACKET_POOL.get();
        PacketWriting.writeFramedPacket(buffer, ConnectionState.PLAY, packet, compressed ? 256 : 0);
        PacketWriting.writeFramedPacket(buffer, ConnectionState.PLAY, packet, compressed ? 256 : 0);

        var readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Success<ClientPacket>(
                List<PacketReading.ParsedPacket<ClientPacket>> packets1
        ))) {
            throw new AssertionError("Expected a success result, got " + readResult);
        }
        List<ClientPacket> packets = packets1.stream().map(PacketReading.ParsedPacket::packet).toList();
        assertEquals(List.of(packet, packet), packets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void insufficientLength(boolean compressed) throws DataFormatException {
        // Write a complete packet then the next packet length without any payload

        var packet = new ClientPluginMessagePacket("channel", new byte[2000]);

        var buffer = PacketVanilla.PACKET_POOL.get();
        PacketWriting.writeFramedPacket(buffer, ConnectionState.PLAY, packet, compressed ? 256 : 0);
        buffer.write(NetworkBuffer.VAR_INT, 200); // incomplete 200 bytes packet

        var readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Success<ClientPacket>(
                List<PacketReading.ParsedPacket<ClientPacket>> packets1
        ))) {
            throw new AssertionError("Expected a success result, got " + readResult);
        }
        List<ClientPacket> packets = packets1.stream().map(PacketReading.ParsedPacket::packet).toList();
        assertEquals(List.of(packet), packets);

        readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Empty<ClientPacket>)) {
            throw new AssertionError("Expected an empty result, got " + readResult);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void incomplete(boolean compressed) throws DataFormatException {
        // Write a complete packet and incomplete var-int length for the next packet

        var packet = new ClientPluginMessagePacket("channel", new byte[2000]);

        var buffer = PacketVanilla.PACKET_POOL.get();
        PacketWriting.writeFramedPacket(buffer, ConnectionState.PLAY, packet, compressed ? 256 : 0);
        buffer.write(NetworkBuffer.BYTE, (byte) -85); // incomplete var-int length

        var readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Success<ClientPacket>(
                List<PacketReading.ParsedPacket<ClientPacket>> packets1
        ))) {
            throw new AssertionError("Expected a success result, got " + readResult);
        }
        List<ClientPacket> packets = packets1.stream().map(PacketReading.ParsedPacket::packet).toList();
        assertEquals(1, buffer.readableBytes());

        assertEquals(List.of(packet), packets);

        // Try to read the next packet
        readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Empty<ClientPacket>)) {
            throw new AssertionError("Expected an empty result, got " + readResult);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void resize(boolean compressed) throws DataFormatException {
        // Write a complete packet that is larger than the buffer capacity

        var packet = new ClientPluginMessagePacket("channel", new byte[2000]);

        var buffer = PacketVanilla.PACKET_POOL.get();
        PacketWriting.writeFramedPacket(buffer, ConnectionState.PLAY, packet, compressed ? 256 : 0);
        final long packetLength = buffer.writeIndex();
        buffer = buffer.copy(0, packetLength / 2).index(0, packetLength / 2);

        var readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Failure<ClientPacket>(long requiredCapacity))) {
            throw new AssertionError("Expected a failure result, got " + readResult);
        }
        assertEquals(packetLength, requiredCapacity);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void resizeHeader(boolean compressed) throws DataFormatException {
        // Write a buffer where you cannot read the packet length

        var buffer = NetworkBuffer.staticBuffer(1);
        buffer.write(NetworkBuffer.BYTE, (byte) -85); // incomplete var-int length

        var readResult = PacketReading.readClients(buffer, ConnectionState.PLAY, compressed);
        if (!(readResult instanceof PacketReading.Result.Failure<ClientPacket>(long requiredCapacity))) {
            throw new AssertionError("Expected a failure result, got " + readResult);
        }
        // 5 = max var-int size
        assertEquals(5, requiredCapacity);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void malformedLength(boolean compressed) {
        var buffer = NetworkBuffer.staticBuffer(5);
        for (int i = 0; i < 5; i++) buffer.write(NetworkBuffer.BYTE, (byte) 0x80);

        assertThrows(DataFormatException.class, () -> PacketReading.readClients(buffer, ConnectionState.PLAY, compressed));
    }

}
