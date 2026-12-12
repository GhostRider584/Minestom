package net.minestom.server.network.packet.client.play;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.NetworkBufferTemplate;
import net.minestom.server.network.packet.client.ClientPacket;

import static net.minestom.server.network.NetworkBuffer.BOOLEAN;
import static net.minestom.server.network.NetworkBuffer.DOUBLE;
import static net.minestom.server.network.NetworkBuffer.FLOAT;

public record ClientVehicleMovePacket(Pos position, boolean onGround) implements ClientPacket.Play {
    // Validate the wire pitch before Pos normalizes it into the legal range.
    private static final NetworkBuffer.Type<Pos> VEHICLE_POSITION = NetworkBufferTemplate.template(
            DOUBLE, Pos::x, DOUBLE, Pos::y, DOUBLE, Pos::z, FLOAT, Pos::yaw, FLOAT, Pos::pitch,
            (x, y, z, yaw, pitch) -> {
                if (!Float.isFinite(yaw) || !Float.isFinite(pitch))
                    throw new IllegalArgumentException("Non-finite vehicle rotation");
                return new Pos(x, y, z, yaw, pitch);
            });

    public static final NetworkBuffer.Type<ClientVehicleMovePacket> SERIALIZER = NetworkBufferTemplate.template(
            VEHICLE_POSITION, ClientVehicleMovePacket::position,
            BOOLEAN, ClientVehicleMovePacket::onGround,
            ClientVehicleMovePacket::new);
}
