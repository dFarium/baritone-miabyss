package dev.benchclient.simgame.container;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.core.Compact;
import dev.benchclient.core.Deposit;
import dev.benchclient.core.Transfer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ContainerTest {
	private static final BlockPos CHEST = new BlockPos(0, 0, 0);
	private static final BlockPos TABLE = new BlockPos(1, 0, 0);

	@BeforeAll
	static void start() {
		dev.benchclient.simgame.VanillaData.start();
	}

	/** Un jugador con sus dos lados. */
	private record Side(ContainerServer.User user, Inventory inventory, ContainerClient client) {
		Side(ContainerServer server, String name) {
			this(server.join(name, 2, 3), new Inventory(null, new EntityEquipment()));
		}

		private Side(ContainerServer.User user, Inventory inventory) {
			this(user, inventory, new ContainerClient(user, inventory));
		}

		void give(int slot, ItemStack item) {
			user.inventory().setItem(slot, item);
			inventory.setItem(slot, item.copy());
		}

		void click(int slot, int button, ContainerInput input) {
			client.handleContainerInput(client.containerMenu().containerId, slot, button, input);
		}
	}

	private long tick;

	private void run(ContainerServer server, int ticks, Side... sides) {
		for (int i = 0; i < ticks; i++) {
			tick++;
			server.tick(tick);
			for (Side side : sides) side.client.tick(tick);
		}
	}

	private static ItemStack stone(int count) {
		return Items.stack("minecraft:stone", count);
	}

	@Test
	void abrirTardaUnaIdaYVueltaYElClicSeVeAntesDeLlegarAlServidor() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		var chest = server.chest(CHEST, 54);
		a.give(9, stone(64));
		a.client.use(CHEST);
		run(server, 4, a);
		assertEquals(a.client.inventoryMenu(), a.client.containerMenu());
		run(server, 1, a);
		assertTrue(a.client.containerMenu() instanceof ChestMenu);
		a.click(54, 0, ContainerInput.QUICK_MOVE);
		assertTrue(a.inventory.getItem(9).isEmpty());
		assertTrue(chest.getItem(0).isEmpty());
		run(server, 2, a);
		assertEquals(64, chest.getItem(0).getCount());
	}

	@Test
	void dosEnElMismoCofreElSegundoVeLoDelPrimeroYSuClicSeCorrige() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		var b = new Side(server, "B");
		var chest = server.chest(CHEST, 27);
		chest.setItem(0, stone(64));
		a.client.use(CHEST);
		b.client.use(CHEST);
		run(server, 5, a, b);
		// Los dos toman el mismo montón antes de saber del otro.
		a.click(0, 0, ContainerInput.QUICK_MOVE);
		b.click(0, 0, ContainerInput.QUICK_MOVE);
		run(server, 10, a, b);
		assertEquals(64, count(a.inventory) + count(b.inventory));
		assertEquals(64, count(a.user.inventory()) + count(b.user.inventory()));
		assertEquals(0, count(b.inventory));
	}

	private static int count(Inventory inventory) {
		return inventory.getNonEquipmentItems().stream().mapToInt(ItemStack::getCount).sum();
	}

	@Test
	void recogerMetePrimeroEnLosMontonesIgualesYDejaLoQueNoCabe() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		for (int i = 0; i < 36; i++) a.give(i, Items.stack("minecraft:dirt", 64));
		a.give(20, stone(60));
		ItemStack floor = stone(10);
		assertEquals(4, server.pickUp(a.user, floor));
		assertEquals(6, floor.getCount());
		run(server, 6, a);
		assertEquals(64, a.inventory.getItem(20).getCount());
	}

	@Test
	void unaMochilaIgualAUnaAbiertaPorOtroNoSeAbre() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		var b = new Side(server, "B");
		a.give(27, Items.pack("mochila"));
		b.give(27, Items.pack("mochila"));
		a.click(27, 1, ContainerInput.PICKUP);
		// El cliente cree haber cogido la caja hasta que el servidor lo corrige.
		assertTrue(a.inventory.getItem(27).isEmpty());
		run(server, 6, a, b);
		assertTrue(a.client.containerMenu() instanceof ShulkerBoxMenu);
		assertFalse(a.inventory.getItem(27).isEmpty());
		assertTrue(a.client.containerMenu().getCarried().isEmpty());
		b.click(27, 1, ContainerInput.PICKUP);
		run(server, 8, a, b);
		assertEquals(b.client.inventoryMenu(), b.client.containerMenu());
		assertFalse(b.inventory.getItem(27).isEmpty());
	}

	@Test
	void loGuardadoEnLaMochilaViajaEnElObjeto() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		a.give(9, stone(64));
		a.give(27, Items.pack("A-1"));
		a.click(27, 1, ContainerInput.PICKUP);
		run(server, 6, a);
		a.click(27, 0, ContainerInput.QUICK_MOVE);
		a.client.closeContainer();
		run(server, 8, a);
		var content = a.inventory.getItem(27).get(DataComponents.CONTAINER).nonEmptyItemCopyStream().toList();
		assertEquals(64, content.getFirst().getCount());
		assertTrue(a.inventory.getItem(9).isEmpty());
	}

	@Test
	void sinNueveLaRecetaNoColocaNada() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		server.table(TABLE);
		a.give(9, Items.stack("minecraft:coal", 8));
		run(server, 4, a);
		a.client.use(TABLE);
		run(server, 5, a);
		assertTrue(a.client.placeRecipe("minecraft:coal_block", 9));
		run(server, 5, a);
		assertTrue(a.client.containerMenu().getSlot(CraftingMenu.RESULT_SLOT).getItem().isEmpty());
		assertEquals(8, count(a.inventory));
		// Sin haber tenido el material, el libro no la conoce.
		assertFalse(a.client.placeRecipe("minecraft:diamond_block", 9));
	}

	@Test
	void compactElDelWorkerCompactaContraEstaMesa() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		server.table(TABLE);
		a.give(9, Items.stack("minecraft:coal", 64));
		a.give(10, Items.stack("minecraft:coal", 10));
		var compact = new Compact(new Compact.Table() {
			public boolean open() {
				a.client.use(TABLE);
				return true;
			}

			public boolean isOpen() {
				return a.client.containerMenu() instanceof CraftingMenu;
			}

			public int count(String material) {
				return a.inventory.getNonEquipmentItems().stream().filter(item -> item.typeHolder().getRegisteredName().equals(material))
					.mapToInt(ItemStack::getCount).sum();
			}

			public boolean place(String material) {
				return a.client.placeRecipe(Compact.BLOCKS.get(material), 9);
			}

			public boolean result(String block) {
				ItemStack item = a.client.containerMenu().getSlot(0).getItem();
				return !item.isEmpty() && item.typeHolder().getRegisteredName().equals(block);
			}

			public void take() {
				a.click(0, 0, ContainerInput.QUICK_MOVE);
			}

			public void close() {
				a.client.closeContainer();
			}
		});
		for (int i = 0; i < 200; i++) {
			run(server, 1, a);
			if (compact.tick()) break;
		}
		assertEquals(null, compact.failure());
		assertEquals(72, compact.compacted());
		// 8 bloques y los 2 carbones sueltos.
		assertEquals(10, count(a.user.inventory()));
	}

	@Test
	void transferElDelWorkerDejaLoQueNoCabe() {
		var server = new ContainerServer();
		var a = new Side(server, "A");
		var chest = server.chest(CHEST, 54);
		for (int i = 0; i < 53; i++) chest.setItem(i, Items.stack("minecraft:dirt", 64));
		a.give(9, stone(64));
		a.give(10, stone(64));
		var transfer = new Transfer(new Transfer.Chest() {
			public void open() {
				a.client.use(CHEST);
			}

			public boolean isOpen() {
				return a.client.containerMenu() instanceof ChestMenu;
			}

			public List<Deposit.Stack> inventory() {
				List<Deposit.Stack> stacks = new ArrayList<>();
				var menu = a.client.containerMenu();
				for (int i = 54; i < menu.slots.size(); i++) {
					ItemStack item = menu.getSlot(i).getItem();
					if (!item.isEmpty()) stacks.add(new Deposit.Stack(i, Deposit.Kind.OTHER, item.getCount()));
				}
				return stacks;
			}

			public void click(int slot) {
				a.click(slot, 0, ContainerInput.QUICK_MOVE);
			}

			public boolean fits(int slot) {
				var menu = a.client.containerMenu();
				for (int i = 0; i < 54; i++) if (menu.getSlot(i).getItem().isEmpty()) return true;
				return false;
			}

			public void close() {
				a.client.closeContainer();
			}
		});
		for (int i = 0; i < 300; i++) {
			run(server, 1, a);
			if (transfer.tick()) break;
		}
		assertTrue(transfer.full());
		assertEquals(1, transfer.delivered());
		assertEquals(64, count(a.user.inventory()));
	}
}
