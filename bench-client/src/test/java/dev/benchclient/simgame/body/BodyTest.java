package dev.benchclient.simgame.body;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.sim.Box;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BodyTest {
	@BeforeAll
	static void game() {
		// Cuando exista en este árbol, sirve `simgame.VanillaData.start()`.
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup()).forEach(pending -> pending.apply());
	}

	@Test
	void hungerSpendsSaturationFirstAndRegenerates() {
		Hunger hunger = new Hunger(20, 1, 4.1F, Hunger.Difficulty.EASY);
		hunger.tick(20, 20);
		assertEquals(0, hunger.saturation());
		hunger.exhaust(4);
		hunger.tick(20, 20);
		assertEquals(19, hunger.food());
		hunger.moved(10, 0, true, false);
		hunger.moved(10, 0, false, true);
		float before = hunger.exhaustion();
		hunger.moved(10, 0, true, true);
		assertEquals(1, hunger.exhaustion() - before, 1e-4);
		int ticks = 0;
		while (hunger.tick(10, 20).heal() == 0) ticks++;
		assertEquals(79, ticks);
	}

	@Test
	void curseAddsAndEffectsExpire() {
		Effects effects = new Effects();
		Curse curse = new Curse(Curse.LAYER_1);
		curse.moved(25, effects);
		assertEquals(200, effects.get(Effects.HUNGER).ticks());
		effects.apply(Effects.HASTE, 1, 2);
		effects.tick();
		effects.tick();
		assertNull(effects.get(Effects.HASTE));
	}

	@Test
	void useNeedsToBeHeld() {
		ItemUse use = new ItemUse(5);
		use.start(0, 3, 32);
		use.release(31);
		assertEquals(ItemUse.Event.CANCELLED, use.tick(32));
		use.start(100, 3, 32);
		use.select(132, 0);
		assertFalse(use.using());
		assertEquals(ItemUse.Event.NONE, use.tick(136));
		assertEquals(ItemUse.Event.COMPLETED, use.tick(137));
	}

	@Test
	void breadAndPotion() {
		Hunger hunger = new Hunger(6, 0, 0, Hunger.Difficulty.EASY);
		ItemStack bread = new ItemStack(Items.BREAD, 2);
		assertEquals(32, Consumption.useTicks(bread, hunger));
		assertEquals(1, Consumption.finish(bread, hunger, new Effects()).getCount());
		assertEquals(11, hunger.food());
		assertEquals(6, hunger.saturation());
	}

	@Test
	void unbreakingAndSeed() {
		Durability a = new Durability(7), b = new Durability(7);
		List<Integer> first = new ArrayList<>(), second = new ArrayList<>();
		for (int i = 0; i < 4000; i++) first.add(a.damage(3, 1.5F));
		for (int i = 0; i < 4000; i++) second.add(b.damage(3, 1.5F));
		assertEquals(first, second);
		int total = first.stream().mapToInt(Integer::intValue).sum();
		assertTrue(total > 850 && total < 1150, "≈ 1 de 4: " + total);
		ItemStack pick = new ItemStack(Items.NETHERITE_PICKAXE);
		a.mined(pick, 0, 1.5F);
		assertEquals(1, pick.getDamageValue());
	}

	@Test
	void placementRejections() {
		var air = Blocks.AIR.defaultBlockState();
		var stone = Blocks.STONE.defaultBlockState();
		List<Box> player = List.of(new Box(0.2, 0, 0.2, 0.8, 1.8, 0.8));
		assertEquals(Placement.Result.OBSTRUCTED, Placement.check(true, stone, false, air, 0, 1, 0, 0.5, 1.62, 0.5, 4.5, player));
		assertEquals(Placement.Result.PLACED, Placement.check(true, stone, false, air, 2, 0, 0, 0.5, 1.62, 0.5, 4.5, player));
		assertEquals(Placement.Result.OUT_OF_REACH, Placement.check(true, stone, false, air, 6, 0, 0, 0.5, 1.62, 0.5, 4.5, player));
		assertEquals(Placement.Result.NOT_REPLACEABLE, Placement.check(true, stone, false, stone, 2, 0, 0, 0.5, 1.62, 0.5, 4.5, player));
		assertEquals(Placement.Result.OPENS, Placement.check(true, stone, true, air, 2, 0, 0, 0.5, 1.62, 0.5, 4.5, player));
		Predictions<String> predictions = new Predictions<>(5);
		List<String> answered = new ArrayList<>();
		predictions.add(10, "parche");
		predictions.answer(14, answered::add);
		assertTrue(answered.isEmpty());
		predictions.answer(15, answered::add);
		assertEquals(List.of("parche"), answered);
	}

	@Test
	void doorToggles() {
		var door = Blocks.OAK_DOOR.defaultBlockState();
		Doors.Toggle opened = Doors.use(door);
		assertTrue(opened.clicked().getValue(DoorBlock.OPEN) && opened.other().getValue(DoorBlock.OPEN));
		assertEquals(1, opened.dy());
		assertEquals(door, Doors.use(opened.clicked()).clicked());
		assertNull(Doors.use(Blocks.IRON_DOOR.defaultBlockState()));
	}

	@Test
	void fallDeathAndRespawn() {
		Hunger hunger = new Hunger(10, 0, 0, Hunger.Difficulty.EASY);
		Health health = new Health(20);
		health.moved(-3, false, false, hunger);
		assertEquals(0, health.moved(0, true, false, hunger));
		health.moved(-10, false, false, hunger);
		assertEquals(7, health.moved(0, true, false, hunger));
		assertEquals(0, health.hurt(4, 0.1F, "lava", hunger));
		health.kill("kill");
		assertTrue(health.dead());
		assertEquals("kill", health.died());
		health.respawn(hunger, new Effects());
		assertEquals(20, health.health());
		assertEquals(20, hunger.food());
	}

	@Test
	void lavaThrowAndScare() {
		Lava.Burning item = new Lava.Burning();
		assertFalse(item.touch());
		assertTrue(item.touch());
		var a = new Thrown(1).toss(0, 38, 0, 180, 0);
		var b = new Thrown(1).toss(0, 38, 0, 180, 0);
		assertArrayEquals(new double[] {a.vx(), a.vy(), a.vz()}, new double[] {b.vx(), b.vy(), b.vz()});
		assertEquals(39.32, a.y(), 1e-6);
		assertEquals(-0.3, a.vz(), 0.021);
		Scare scare = new Scare();
		scare.show(10, 20, "silkfang", 1, 2, 3);
		assertTrue(scare.at(9).isEmpty());
		assertEquals("modelengine:silkfang/body", scare.at(10).getFirst().model());
		assertTrue(scare.at(20).isEmpty());
	}
}
