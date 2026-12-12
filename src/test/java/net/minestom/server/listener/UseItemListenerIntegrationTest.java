package net.minestom.server.listener;

import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.inventory.InventoryItemChangeEvent;
import net.minestom.server.event.item.EntityEquipEvent;
import net.minestom.server.event.player.PlayerHandAnimationEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.Equippable;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnvTest
public class UseItemListenerIntegrationTest {

    @Test
    void useItemNonSpecial(Env env) {
        // Any random item should not trigger any hand updates
        var instance = env.createFlatInstance();
        var player = env.createPlayer(instance, new Pos(0, 41, 0));

        var useItemCollector = env.trackEvent(PlayerUseItemEvent.class, EventFilter.PLAYER, player);

        var itemStack = ItemStack.of(Material.DIAMOND);
        player.setItemInMainHand(itemStack);
        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 0f, 0f), player);

        useItemCollector.assertSingle(event -> {
            assertEquals(PlayerHand.MAIN, event.getHand());
            assertEquals(itemStack, event.getItemStack());
            assertEquals(0, event.getItemUseTime());
        });
    }

    @Test
    void testEquipArmorToAir(Env env) {
        var instance = env.createFlatInstance();
        var player = env.createPlayer(instance, new Pos(0, 41, 0));

        var boots = ItemStack.of(Material.DIAMOND_BOOTS);
        player.setItemInMainHand(boots);
        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 0f, 0f), player);

        assertEquals(ItemStack.AIR, player.getItemInMainHand());
        assertEquals(boots, player.getEquipment(EquipmentSlot.BOOTS));
    }

    @ParameterizedTest
    @EnumSource(PlayerHand.class)
    void testEquipArmorSwap(PlayerHand hand, Env env) {
        var instance = env.createFlatInstance();
        var player = env.createPlayer(instance, new Pos(0, 41, 0));

        var oldBoots = ItemStack.of(Material.GOLDEN_BOOTS);
        player.setEquipment(EquipmentSlot.BOOTS, oldBoots);

        var boots = ItemStack.of(Material.DIAMOND_BOOTS);
        player.setItemInHand(hand, boots);
        var changes = env.trackEvent(InventoryItemChangeEvent.class, EventFilter.INVENTORY, player.getInventory());
        var swings = env.trackEvent(PlayerHandAnimationEvent.class, EventFilter.PLAYER, player);
        UseItemListener.useItemListener(new ClientUseItemPacket(hand, 42, 0f, 0f), player);

        assertEquals(oldBoots, player.getItemInHand(hand));
        assertEquals(boots, player.getEquipment(EquipmentSlot.BOOTS));
        assertEquals(3, player.getAttributeValue(Attribute.ARMOR));
        changes.assertCount(2);
        swings.assertSingle();
    }

    @ParameterizedTest
    @CsvSource({"MAIN,BOOTS", "MAIN,MAIN_HAND", "OFF,BOOTS", "OFF,OFF_HAND"})
    void rejectedSwapKeepsBothStacks(PlayerHand hand, EquipmentSlot rejected, Env env) {
        var player = env.createPlayer(env.createFlatInstance(), new Pos(0, 41, 0));
        var gold = ItemStack.of(Material.GOLDEN_BOOTS);
        var diamond = ItemStack.of(Material.DIAMOND_BOOTS);
        player.setBoots(gold);
        player.setItemInHand(hand, diamond);
        env.listen(EntityEquipEvent.class).followup(event -> {
            if (event.getSlot() == rejected)
                event.setEquippedItem(rejected == EquipmentSlot.BOOTS ? gold : diamond);
        });
        var swings = env.trackEvent(PlayerHandAnimationEvent.class, EventFilter.PLAYER, player);

        player.addPacketToQueue(new ClientUseItemPacket(hand, 42, 0, 0));
        player.interpretPacketQueue();

        assertEquals(gold, player.getBoots());
        assertEquals(diamond, player.getItemInHand(hand));
        assertEquals(1, player.getAttributeValue(Attribute.ARMOR));
        swings.assertEmpty();
    }

    @Test
    void useCallbackChangingHeldSlotDoesNotSwapFromTheNewSlot(Env env) {
        var player = env.createPlayer(env.createFlatInstance(), new Pos(0, 41, 0));
        var diamond = ItemStack.of(Material.DIAMOND_BOOTS);
        var apple = ItemStack.of(Material.APPLE);
        player.setItemInMainHand(diamond);
        player.getInventory().setItemStack(1, apple);
        env.listen(PlayerUseItemEvent.class).followup(_ -> player.setHeldItemSlot((byte) 1));

        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 0, 0), player);

        assertEquals(apple, player.getItemInMainHand());
        assertEquals(ItemStack.AIR, player.getBoots());
        assertEquals(diamond, player.getInventory().getItemStack(0));
    }

    @Test
    void equipCallbackReplacingHandAbortsSwap(Env env) {
        var player = env.createPlayer(env.createFlatInstance(), new Pos(0, 41, 0));
        var apple = ItemStack.of(Material.APPLE);
        player.setItemInMainHand(ItemStack.of(Material.DIAMOND_BOOTS));
        env.listen(EntityEquipEvent.class).followup(event -> {
            if (event.getSlot() == EquipmentSlot.BOOTS) player.setItemInMainHand(apple);
        });

        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 0, 0), player);

        assertEquals(apple, player.getItemInMainHand());
        assertEquals(ItemStack.AIR, player.getBoots());
    }

    @Test
    void armorChangeListenerCanReplaceHandWithoutAStaleSlotUpdate(Env env) {
        var connection = env.createConnection();
        var player = connection.connect(env.createFlatInstance(), new Pos(0, 41, 0));
        var apple = ItemStack.of(Material.APPLE);
        player.setBoots(ItemStack.of(Material.GOLDEN_BOOTS));
        player.setItemInMainHand(ItemStack.of(Material.DIAMOND_BOOTS));
        env.listen(InventoryItemChangeEvent.class).followup(event -> {
            if (event.getSlot() == PlayerInventoryUtils.BOOTS_SLOT) player.setItemInMainHand(apple);
        });
        var slots = connection.trackIncoming(SetPlayerInventorySlotPacket.class);

        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 0, 0), player);

        assertEquals(apple, player.getItemInMainHand());
        assertEquals(apple, slots.collect().stream().filter(packet -> packet.slot() == 0).toList().getLast().itemStack());
    }

    @Test
    void testDoNotEquipNonEquippableArmor(Env env) {
        var instance = env.createFlatInstance();
        var player = env.createPlayer(instance, new Pos(0, 41, 0));

        var badBoots = ItemStack.of(Material.GOLDEN_BOOTS).without(DataComponents.EQUIPPABLE);
        player.setItemInMainHand(badBoots);
        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 0f, 0f), player);

        assertEquals(badBoots, player.getItemInMainHand());
        assertEquals(ItemStack.AIR, player.getEquipment(EquipmentSlot.BOOTS));
    }

    @Test
    void testDoNotSwapNonSwappableArmor(Env env) {
        var instance = env.createFlatInstance();
        var player = env.createPlayer(instance, new Pos(0, 41, 0));

        var oldBoots = ItemStack.of(Material.GOLDEN_BOOTS);
        player.setEquipment(EquipmentSlot.BOOTS, oldBoots);

        var boots = ItemStack.of(Material.DIAMOND_BOOTS).with(DataComponents.EQUIPPABLE,
                (UnaryOperator<Equippable>) (eq) -> eq.withSwappable(false));
        player.setItemInMainHand(boots);
        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 0f, 0f), player);

        assertEquals(boots, player.getItemInMainHand());
        assertEquals(oldBoots, player.getEquipment(EquipmentSlot.BOOTS));
    }

    @Test
    void testRotation(Env env) {
        var instance = env.createFlatInstance();
        var player = env.createPlayer(instance, new Pos(0, 41, 0));
        player.refreshReceivedTeleportId(player.getLastSentTeleportId());

        assertEquals(new Pos(0, 41, 0), player.getPosition());
        UseItemListener.useItemListener(new ClientUseItemPacket(PlayerHand.MAIN, 42, 5f, 10f), player);
        assertEquals(new Pos(0, 41, 0, 5f, 10f), player.getPosition());
    }
}
