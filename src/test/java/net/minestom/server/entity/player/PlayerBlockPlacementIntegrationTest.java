package net.minestom.server.entity.player;

import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.instance.WorldBorder;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.instance.block.BlockKeys;
import net.minestom.server.instance.block.predicate.BlockPredicate;
import net.minestom.server.instance.block.predicate.PropertiesPredicate;
import net.minestom.server.instance.block.rule.BlockPlacementRule;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.BlockPredicates;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SwingAnimationPacket;
import net.minestom.server.registry.HolderSet;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnvTest
public class PlayerBlockPlacementIntegrationTest {

    @ParameterizedTest
    @MethodSource("placeBlockFromAdventureModeParams")
    public void placeBlockFromAdventureMode(Block baseBlock, BlockPredicates canPlaceOn, Env env) {
        var instance = env.createFlatInstance();
        var connection = env.createConnection();
        var player = connection.connect(instance, new Pos(0, 42, 0));

        instance.setBlock(2, 41, 0, baseBlock);

        player.setGameMode(GameMode.ADVENTURE);
        player.setItemInMainHand(ItemStack.builder(Material.WHITE_WOOL).set(DataComponents.CAN_PLACE_ON, canPlaceOn).build());

        var packet = new ClientPlayerBlockPlacementPacket(
                PlayerHand.MAIN, new Pos(2, 41, 0), BlockFace.WEST,
                1f, 1f, 1f,
                false, false, 0
        );
        player.addPacketToQueue(packet);
        player.interpretPacketQueue();

        var placedBlock = instance.getBlock(1, 41, 0);
        assertEquals("minecraft:white_wool", placedBlock.name());
    }

    @Test
    public void vetoedPlacementKeepsTerrainAndHeldStack(Env env) {
        var instance = env.createFlatInstance();
        var connection = env.createConnection();
        var player = connection.connect(instance, new Pos(0, 42, 0));
        var viewer = env.createConnection();
        viewer.connect(instance, new Pos(0, 42, 2));
        var target = new Pos(2, 40, 0);
        var stack = ItemStack.of(Material.RED_BED, 2);
        instance.setBlock(target, Block.SHORT_GRASS);
        player.setGameMode(GameMode.SURVIVAL);
        player.setItemInMainHand(stack);
        var calls = new AtomicInteger();
        env.process().block().registerBlockPlacementRule(new BlockPlacementRule(Block.RED_BED) {
            @Override
            public @Nullable Block blockPlace(PlacementState state) {
                calls.incrementAndGet();
                return null;
            }
        });

        for (int sequence : new int[]{8, 9}) {
            var updates = connection.trackIncoming(BlockChangePacket.class);
            var slots = connection.trackIncoming(SetPlayerInventorySlotPacket.class);
            var confirmations = connection.trackIncoming(AcknowledgeBlockChangePacket.class);
            var swings = viewer.trackIncoming(SwingAnimationPacket.class);
            player.addPacketToQueue(new ClientPlayerBlockPlacementPacket(PlayerHand.MAIN,
                    target.relative(BlockFace.BOTTOM), BlockFace.TOP, .5f, .5f, .5f, false, false, sequence));
            player.interpretPacketQueue();

            assertEquals(Block.SHORT_GRASS, instance.getBlock(target));
            assertEquals(stack, player.getItemInMainHand());
            updates.assertSingle(packet -> {
                assertEquals(target.asBlockVec(), packet.blockPosition().asBlockVec());
                assertEquals(Block.SHORT_GRASS.stateId(), packet.blockStateId());
            });
            slots.assertSingle(packet -> assertEquals(stack, packet.itemStack()));
            confirmations.assertSingle(packet -> assertEquals(sequence, packet.sequence()));
            swings.assertEmpty();
        }
        assertEquals(2, calls.get());
    }

    @Test
    public void placeAgainstBlockOutsideWorldBorderIsDenied(Env env) {
        var instance = env.createFlatInstance();
        var connection = env.createConnection();
        var player = connection.connect(instance, new Pos(0, 42, 0));
        // The border spans [-1.5, 1.5), so the clicked block at x=2 is outside it.
        instance.setWorldBorder(new WorldBorder(3, 0, 0, 0, 0));
        instance.setBlock(2, 41, 0, Block.STONE);
        player.setItemInMainHand(ItemStack.of(Material.WHITE_WOOL));

        var interactions = env.trackEvent(PlayerBlockInteractEvent.class, EventFilter.PLAYER, player);
        var blockChanges = connection.trackIncoming(BlockChangePacket.class);
        var acks = connection.trackIncoming(AcknowledgeBlockChangePacket.class);
        var packet = new ClientPlayerBlockPlacementPacket(
                PlayerHand.MAIN, new Pos(2, 41, 0), BlockFace.WEST,
                1f, 1f, 1f,
                false, false, 0);
        player.addPacketToQueue(packet);
        player.interpretPacketQueue();

        assertTrue(instance.getBlock(1, 41, 0).air());
        // The denial happens before interaction handling and resyncs both predicted positions.
        interactions.assertCount(0);
        blockChanges.assertCount(2);
        acks.assertCount(1);
    }

    @Test
    public void placeIntoUnloadedChunkIsIgnored(Env env) {
        var instance = env.createFlatInstance();
        var connection = env.createConnection();
        var player = connection.connect(instance, new Pos(8, 42, 8));
        // Chunk (100, 0) is loaded explicitly, its east neighbor is not.
        instance.loadChunk(100, 0).join();
        instance.setBlock(1615, 41, 5, Block.STONE);
        player.setItemInMainHand(ItemStack.of(Material.WHITE_WOOL));

        var acks = connection.trackIncoming(AcknowledgeBlockChangePacket.class);
        var packet = new ClientPlayerBlockPlacementPacket(
                PlayerHand.MAIN, new Pos(1615, 41, 5), BlockFace.EAST,
                1f, 1f, 1f,
                false, false, 0);
        player.addPacketToQueue(packet);
        player.interpretPacketQueue();

        // The placement lands in the unloaded chunk and is ignored, but the sequence is still acked.
        acks.assertCount(1);
    }

    @Test
    public void placeOutwardAcrossWorldBorderIsAllowed(Env env) {
        var instance = env.createFlatInstance();
        var connection = env.createConnection();
        var player = connection.connect(instance, new Pos(0, 42, 0));
        // The border spans [-1.5, 1.5), so the clicked block at x=1 is inside it and the placement at x=2 is not.
        instance.setWorldBorder(new WorldBorder(3, 0, 0, 0, 0));
        instance.setBlock(1, 41, 0, Block.STONE);
        player.setItemInMainHand(ItemStack.of(Material.WHITE_WOOL));

        var packet = new ClientPlayerBlockPlacementPacket(
                PlayerHand.MAIN, new Pos(1, 41, 0), BlockFace.EAST,
                1f, 1f, 1f,
                false, false, 0);
        player.addPacketToQueue(packet);
        player.interpretPacketQueue();

        assertEquals("minecraft:white_wool", instance.getBlock(2, 41, 0).name());
    }

    private static Stream<Arguments> placeBlockFromAdventureModeParams() {
        return Stream.of(
                Arguments.of(Block.ACACIA_STAIRS.withProperty("facing", "south"), new BlockPredicates(new BlockPredicate(Block.ACACIA_STAIRS))),
                Arguments.of(Block.ACACIA_STAIRS.withProperty("facing", "south"),
                        new BlockPredicates(new BlockPredicate(HolderSet.direct(BlockKeys.ACACIA_STAIRS),
                                PropertiesPredicate.exact("facing", "south"), null))),
                Arguments.of(Block.AMETHYST_BLOCK, new BlockPredicates(new BlockPredicate(Block.AMETHYST_BLOCK)))
        );
    }

}
