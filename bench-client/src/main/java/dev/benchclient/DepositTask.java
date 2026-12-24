package dev.benchclient;

import com.google.gson.JsonObject;
import dev.benchclient.core.Deposit;
import dev.benchclient.core.Task;
import dev.benchclient.core.Transfer;
import dev.benchclient.core.Worker;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Ir al depósito, traspasar y terminar; volver al trabajo lo hace la excavación. Del sitio solo sabe dónde está el
 * cofre y dónde pararse: cómo se llega es cosa de `Travel`.
 */
final class DepositTask implements Task, Transfer.Chest {
	/** Con estas casillas libres o menos se va sin esperar al final del sector. */
	private static final int FULL = 3;
	/** Casillas de un cofre doble; las del jugador van detrás. */
	private static final int CHEST_SLOTS = 54;

	record Depot(BlockPos chest, double x, double y, double z) {}

	private final Minecraft mc;
	/** La excavación en curso, o null: acota el último paso del camino. */
	private LaneController lanes;
	private final Depot depot;
	/** Lo entregado en cada viaje, por nombre de objeto. */
	private Consumer<Map<String, Integer>> onDelivered = items -> {};
	private Map<String, Integer> before;
	/** Motivo del depósito pendiente, o null. */
	private String reason;
	private Travel travel;
	private Transfer transfer;
	/** El viaje pendiente ya se anotó en los ticks. */
	private boolean announced;
	/** Anotación para el tick en curso, o null. */
	private JsonObject note;

	DepositTask(Minecraft mc, LaneController lanes, Depot depot) {
		this.mc = mc;
		this.lanes = lanes;
		this.depot = depot;
	}

	void lanes(LaneController lanes) {
		this.lanes = lanes;
	}

	void onDelivered(Consumer<Map<String, Integer>> action) {
		onDelivered = action;
	}

	/** Pide un depósito; si ya hay uno pendiente, vale ese. */
	void request(String why) {
		if (reason == null) reason = why;
	}

	/** Motivo del depósito pendiente, o null. */
	String pending() {
		return reason;
	}

	/** Lo que hay que anotar en el tick, una sola vez. */
	JsonObject takeNote() {
		JsonObject taken = note;
		note = null;
		return taken;
	}

	@Override
	public Priority priority() {
		return Priority.INVENTORY;
	}

	@Override
	public boolean wants() {
		return reason != null;
	}

	@Override
	public boolean canYield() {
		return mc.player.onGround();
	}

	@Override
	public Worker.State state() {
		if (reason == null) return Worker.State.WAITING;
		return transfer != null ? Worker.State.DEPOSITING : Worker.State.NAVIGATING;
	}

	@Override
	public void observe() {
		if (travel != null || transfer != null) return;
		boolean deliverable = !Deposit.toDeliver(carried()).isEmpty();
		if (reason == null && deliverable && free() <= FULL) request("lleno");
		else if (reason != null && !deliverable) reason = null;
	}

	@Override
	public void take() {
		Walker.stop(mc);
		travel = new Travel(depot.x, depot.y, depot.z);
		transfer = null;
		if (announced) return;
		announced = true;
		note = new JsonObject();
		note.addProperty("reason", reason);
		note.addProperty("free", free());
	}

	@Override
	public void tick() {
		if (travel != null) {
			if (!travel.tick(mc, lanes)) return;
			travel = null;
			transfer = new Transfer(this);
			before = counts();
			return;
		}
		Walker.stop(mc);
		try {
			if (!transfer.tick()) return;
		} catch (IllegalStateException error) {
			throw new IllegalStateException(error.getMessage() + " | depósito en " + depot.chest.toShortString() + ", jugador en "
				+ mc.player.position() + ", inventario " + inventoryText(), error);
		}
		note = new JsonObject();
		note.addProperty("stacks", transfer.delivered());
		Map<String, Integer> delivered = new LinkedHashMap<>(before);
		counts().forEach((item, count) -> delivered.merge(item, -count, Integer::sum));
		delivered.values().removeIf(count -> count <= 0);
		onDelivered.accept(delivered);
		transfer = null;
		reason = null;
		announced = false;
	}

	@Override
	public void release() {
		Walker.stop(mc);
		if (transfer != null) close();
		travel = null;
		transfer = null;
	}

	@Override
	public boolean released() {
		return Travel.halt(mc);
	}

	@Override
	public void open() {
		BlockHitResult hit = Miner.aim(mc.player, depot.chest);
		if (hit == null) throw new IllegalStateException("El cofre no está a la vista o al alcance");
		Miner.look(mc.player, hit.getLocation());
		mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
		mc.player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
	}

	@Override
	public boolean isOpen() {
		return mc.player.containerMenu instanceof ChestMenu menu && menu.getRowCount() * 9 == CHEST_SLOTS;
	}

	@Override
	public List<Deposit.Stack> inventory() {
		List<Deposit.Stack> stacks = new ArrayList<>();
		for (int slot = CHEST_SLOTS; slot < mc.player.containerMenu.slots.size(); slot++) {
			add(stacks, slot, mc.player.containerMenu.getSlot(slot).getItem());
		}
		return stacks;
	}

	@Override
	public void click(int slot) {
		mc.gameMode.handleContainerInput(mc.player.containerMenu.containerId, slot, 0, ContainerInput.QUICK_MOVE, mc.player);
	}

	@Override
	public void close() {
		if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
	}

	/** El inventario sin ventana abierta. */
	private List<Deposit.Stack> carried() {
		List<Deposit.Stack> stacks = new ArrayList<>();
		var items = mc.player.getInventory().getNonEquipmentItems();
		for (int slot = 0; slot < items.size(); slot++) add(stacks, slot, items.get(slot));
		return stacks;
	}

	private Map<String, Integer> counts() {
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (ItemStack item : mc.player.getInventory().getNonEquipmentItems()) {
			if (!item.isEmpty()) counts.merge(item.typeHolder().getRegisteredName(), item.getCount(), Integer::sum);
		}
		return counts;
	}

	private int free() {
		return (int) mc.player.getInventory().getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count();
	}

	private String inventoryText() {
		return mc.player.getInventory().getNonEquipmentItems().stream().filter(item -> !item.isEmpty())
			.map(item -> item.typeHolder().getRegisteredName() + " x" + item.getCount()).toList().toString();
	}

	private static void add(List<Deposit.Stack> stacks, int slot, ItemStack item) {
		if (item.isEmpty()) return;
		Deposit.Kind kind = item.has(DataComponents.TOOL) || item.has(DataComponents.FOOD) || item.has(DataComponents.POTION_CONTENTS)
			? Deposit.Kind.KEEP
			: item.typeHolder().getRegisteredName().equals("minecraft:cobblestone") ? Deposit.Kind.STONE : Deposit.Kind.OTHER;
		stacks.add(new Deposit.Stack(slot, kind, item.getCount()));
	}
}
