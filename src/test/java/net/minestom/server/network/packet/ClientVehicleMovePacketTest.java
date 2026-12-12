package net.minestom.server.network.packet;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.packet.client.play.ClientVehicleMovePacket;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClientVehicleMovePacketTest {

    @ParameterizedTest
    @ValueSource(floats = {Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY})
    void rejectsNonFiniteRotation(float angle) {
        var parser = PacketVanilla.CLIENT_PACKET_PARSER;
        int id = parser.play().packetInfo(ClientVehicleMovePacket.class).id();
        for (var input : new NetworkBuffer[]{position(angle, 30f), position(25f, angle)}) {
            assertThrows(IllegalArgumentException.class, () -> input.read(ClientVehicleMovePacket.SERIALIZER));
            input.readIndex(0);
            assertThrows(IllegalArgumentException.class, () -> parser.parse(ConnectionState.PLAY, id, input));
        }
    }

    @Test
    void roundTripsFiniteRotation() {
        var expected = new ClientVehicleMovePacket(new Pos(1, 2, 3, 25f, 30f), true);
        var raw = position(25f, 30f);
        assertEquals(expected, raw.read(ClientVehicleMovePacket.SERIALIZER));
        assertEquals(0, raw.readableBytes());

        byte[] encoded = NetworkBuffer.makeArray(ClientVehicleMovePacket.SERIALIZER, expected);
        var parser = PacketVanilla.CLIENT_PACKET_PARSER;
        int id = parser.play().packetInfo(ClientVehicleMovePacket.class).id();
        assertEquals(expected, parser.parse(ConnectionState.PLAY, id, NetworkBuffer.wrap(encoded, 0, encoded.length)));
    }

    private static NetworkBuffer position(float yaw, float pitch) {
        var buffer = NetworkBuffer.staticBuffer(33);
        buffer.write(NetworkBuffer.DOUBLE, 1d);
        buffer.write(NetworkBuffer.DOUBLE, 2d);
        buffer.write(NetworkBuffer.DOUBLE, 3d);
        buffer.write(NetworkBuffer.FLOAT, yaw);
        buffer.write(NetworkBuffer.FLOAT, pitch);
        buffer.write(NetworkBuffer.BOOLEAN, true);
        return buffer;
    }
}
