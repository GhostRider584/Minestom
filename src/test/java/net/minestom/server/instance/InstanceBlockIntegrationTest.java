package net.minestom.server.instance;

import net.kyori.adventure.key.Key;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.instance.block.SuspiciousGravelBlockHandler;
import net.minestom.server.instance.block.rule.BlockPlacementRule;
import net.minestom.server.tag.Tag;
import net.minestom.server.world.DimensionType;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnvTest
public class InstanceBlockIntegrationTest {

    @Test
    public void basic(Env env) {
        var instance = env.createFlatInstance();
        assertThrows(NullPointerException.class, () -> instance.getBlock(0, 0, 0),
                "No exception throw when getting a block in an unloaded chunk");

        instance.loadChunk(0, 0).join();
        assertEquals(Block.AIR, instance.getBlock(0, 50, 0));

        instance.setBlock(0, 50, 0, Block.GRASS_BLOCK);
        assertEquals(Block.GRASS_BLOCK, instance.getBlock(0, 50, 0));

        instance.setBlock(0, 50, 0, Block.STONE);
        assertEquals(Block.STONE, instance.getBlock(0, 50, 0));

        assertThrows(NullPointerException.class, () -> instance.getBlock(16, 0, 0),
                "No exception throw when getting a block in an unloaded chunk");
        instance.loadChunk(1, 0).join();
        assertEquals(Block.AIR, instance.getBlock(16, 50, 0));
    }

    @Test
    public void unloadCache(Env env) {
        var instance = env.createFlatInstance();
        instance.loadChunk(0, 0).join();

        instance.setBlock(0, 50, 0, Block.GRASS_BLOCK);
        assertEquals(Block.GRASS_BLOCK, instance.getBlock(0, 50, 0));

        instance.unloadChunk(0, 0);
        assertThrows(NullPointerException.class, () -> instance.getBlock(0, 0, 0),
                "No exception throw when getting a block in an unloaded chunk");

        instance.loadChunk(0, 0).join();
        assertEquals(Block.AIR, instance.getBlock(0, 50, 0));
    }

    @Test
    public void blockNbt(Env env) {
        var instance = env.createFlatInstance();
        assertThrows(NullPointerException.class, () -> instance.getBlock(0, 0, 0),
                "No exception throw when getting a block in an unloaded chunk");

        instance.loadChunk(0, 0).join();

        var tag = Tag.Integer("key");
        var block = Block.STONE.withTag(tag, 5);
        var point = new Vec(0, 50, 0);
        // Initial placement
        instance.setBlock(point, block);
        assertEquals(5, instance.getBlock(point).getTag(tag));

        // Override
        instance.setBlock(point, block.withTag(tag, 7));
        assertEquals(7, instance.getBlock(point).getTag(tag));

        // Different block type
        instance.setBlock(point, Block.GRASS_BLOCK.withTag(tag, 8));
        assertEquals(8, instance.getBlock(point).getTag(tag));
    }

    @ParameterizedTest
    @ValueSource(ints = {270, 319})
    public void updateNeighborAboveDimensionHeight(int y, Env env) {
        var dimension = env.process().dimensionType().register(Key.key("test:elevated"),
                DimensionType.builder().minY(64).height(256).logicalHeight(256).build());
        var instance = env.process().instance().createInstanceContainer(dimension);
        var support = new Vec(15, y, 0);
        var neighbor = support.relative(BlockFace.EAST);
        var torch = Block.WALL_TORCH.withProperty("facing", "east");
        instance.setBlock(support, Block.STONE, false);
        instance.setBlock(neighbor, torch, false);
        env.process().block().registerBlockPlacementRule(new BlockPlacementRule(Block.WALL_TORCH) {
            @Override
            public Block blockPlace(PlacementState state) {
                return state.block();
            }

            @Override
            public Block blockUpdate(UpdateState state) {
                return state.instance().getBlock(state.blockPosition().relative(BlockFace.WEST)).air()
                        ? Block.AIR : state.currentBlock();
            }
        });

        instance.setBlock(support, Block.AIR);

        assertEquals(Block.AIR, instance.getBlock(neighbor));
    }

    @Test
    public void handlerPresentInPlacementRuleUpdate(Env env) {

        AtomicReference<Block> currentBlock = new AtomicReference<>();
        env.process().block().registerHandler(SuspiciousGravelBlockHandler.INSTANCE.getKey(), () -> SuspiciousGravelBlockHandler.INSTANCE);
        env.process().block().registerBlockPlacementRule(new BlockPlacementRule(Block.SUSPICIOUS_GRAVEL) {
            @Override
            public @Nullable Block blockPlace(PlacementState placementState) {
                return block;
            }

            @Override
            public Block blockUpdate(UpdateState updateState) {
                currentBlock.set(updateState.currentBlock());
                return super.blockUpdate(updateState);
            }
        });

        var instance = env.createFlatInstance();
        var theBlock = Block.SUSPICIOUS_GRAVEL.withHandler(SuspiciousGravelBlockHandler.INSTANCE);
        instance.setBlock(0, 50, 0, theBlock);
        instance.setBlock(1, 50, 0, theBlock);

        assertEquals(theBlock, currentBlock.get());
    }
}
