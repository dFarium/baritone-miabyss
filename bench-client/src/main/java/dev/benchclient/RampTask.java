package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Decisions;
import dev.benchclient.core.Task;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * La rampa al fondo (docs/08): de pie en un peldaño se despeja el siguiente de arriba abajo, se le asegura el apoyo
 * y se baja a él. Lo que ya está hecho se salta mirando el mundo. En el repaso solo se recorre y se mira.
 */
final class RampTask implements Task {
	/** Casillas despejadas en cada peldaño: pies, cabeza y una más para bajar a él. */
	private static final int HEIGHT = 3;
	/** Como en la pared: lo que tarda en caer la grava, asomar un fluido y llegar un rechazo. */
	private final int AFTER_BREAK_TICKS;
	private final int AFTER_PLACE_TICKS;
	/** Un rechazo del servidor llega un viaje de red después: se vigila lo roto durante este tiempo. */
	private final int WATCH_TICKS;
	private final double ARRIVED;
	/** Sin poder hacer lo que toca durante este tiempo, se avisa al operador (y se sigue intentando). */
	private final int STUCK_TICKS;
	/** Veces que se admite volver a encontrar ocupada la misma casilla. */
	private final int STRIKES;
	/** Hasta dónde asomarse, agachado, para ver la cara donde apoyar la piedra: del centro hacia el siguiente. */
	private final double LEAN;

	private final Game mc;
	/** Dónde van los pies en cada peldaño, de arriba abajo. */
	private final List<BlockPos> steps;
	/** Desde dónde se empieza el primero. */
	private final BlockPos head;
	private final boolean inspect;
	private final BooleanSupplier pace;
	/** Área vacía: solo se rompe lo que recibe permiso casilla a casilla. */
	private final Miner miner = new Miner(new Area(0, 0, 0, -1, -1, -1));
	/** Lo roto hace poco, con el tick en que se rompió. */
	private final Map<BlockPos, Integer> recent = new HashMap<>();
	private final Map<BlockPos, Integer> strikes = new HashMap<>();
	/** El peldaño que se está preparando; −1 hasta mirar el mundo. */
	private int next = -1;
	private Travel travel;
	private int ticks;
	private int wait;
	private int stuck;
	/** Ticks andando hacia el peldaño sin llegar. */
	private int walking;
	private boolean waiting;
	private boolean finished;
	private boolean clean = true;
	/** Para la traza: ya trabajó en la rampa, así que cualquier camino hasta ella es una vuelta. */
	private boolean arrived;
	/** Casilla de la barra que tenía el pico, o −1 si no se ha cambiado. */
	private int tool = -1;

	RampTask(Game mc, List<BlockPos> steps, BlockPos head, boolean inspect, BooleanSupplier pace) {
		Params params = mc.params();
		AFTER_BREAK_TICKS = params.integer("RampTask.AFTER_BREAK_TICKS");
		AFTER_PLACE_TICKS = params.integer("RampTask.AFTER_PLACE_TICKS");
		WATCH_TICKS = params.integer("RampTask.WATCH_TICKS");
		ARRIVED = params.real("RampTask.ARRIVED");
		STUCK_TICKS = params.integer("RampTask.STUCK_TICKS");
		STRIKES = params.integer("RampTask.STRIKES");
		LEAN = params.real("RampTask.LEAN");
		this.mc = mc;
		this.steps = List.copyOf(steps);
		this.head = head;
		this.inspect = inspect;
		this.pace = pace;
	}

	boolean finished() {
		return finished;
	}

	/** En el repaso: todo despejado y con apoyo. */
	boolean clean() {
		return clean;
	}

	/** Bloques que quedan en las casillas del trazado. */
	int remaining() {
		int left = 0;
		for (BlockPos step : steps) {
			for (int up = 0; up < HEIGHT; up++) if (solid(step.above(up))) left++;
		}
		return left;
	}

	void wantsStone(BooleanSupplier wanted) {
		miner.wantsStone(wanted);
	}

	@Override
	public Priority priority() {
		return Priority.MINING;
	}

	@Override
	public boolean wants() {
		return !finished;
	}

	@Override
	public boolean canYield() {
		return mc.player().onGround() && !miner.busy();
	}

	@Override
	public Worker.State state() {
		if (waiting || !inspect && Miner.exhausted(mc.player())) return Worker.State.WAITING_FOR_OPERATOR;
		return travel != null ? Worker.State.NAVIGATING : Worker.State.MINING;
	}

	@Override
	public void take() {
		Walker.stop(mc);
		next = -1;
		travel = null;
	}

	@Override
	public void release() {
		Walker.stop(mc);
		lean(false);
		miner.stop(mc);
		restore();
		travel = null;
	}

	@Override
	public boolean released() {
		return Travel.halt(mc);
	}

	String activity() {
		return travel != null ? "regresa" : waiting ? "rampa-espera" : "rampa";
	}

	@Override
	public void tick() {
		Game.Body player = mc.player();
		ticks++;
		recent.values().removeIf(at -> ticks - at > WATCH_TICKS);
		lean(false);
		Trace.state(baseState());
		if (travel != null) {
			Trace.state(arrived ? Trace.Do.MUEVE_VUELTA : Trace.Do.MUEVE_SECTOR);
			if (!travel.tick(mc, null)) return;
			travel = null;
			Trace.state(baseState());
		}
		Walker.stop(mc);
		if (miner.busy()) {
			if (miner.resume(mc)) wait = AFTER_BREAK_TICKS;
			return;
		}
		// Sin pico servible no se sigue: ni se pica ni cuenta como atasco.
		if (!inspect && Miner.exhausted(player)) {
			Trace.state(Trace.Do.ESPERA_OTRO);
			return;
		}
		if (wait > 0) {
			wait--;
			return;
		}
		if (next < 0) {
			resume();
			return;
		}
		// Algo roto hace poco que vuelve a estar, por encima de donde se está: el servidor lo rechazó.
		for (BlockPos broken : recent.keySet()) {
			if (solid(broken) && next < steps.size() && index(broken) >= 0 && index(broken) < next - 1) {
				next = -1;
				return;
			}
		}
		if (next == steps.size()) {
			finish();
			return;
		}
		work(player);
		if (waiting) Trace.state(Trace.Do.ESPERA_OTRO);
	}

	/** Para la traza: en qué está el tick si nada más concreto lo apunta después. */
	private Trace.Do baseState() {
		return inspect ? Trace.Do.REPASO_MIRA : recent.isEmpty() ? Trace.Do.MINA_BUSCA : Trace.Do.MINA_SERVIDOR;
	}

	/** El primer peldaño por hacer, y el camino hasta el anterior. El repaso empieza siempre por arriba. */
	private void resume() {
		next = 0;
		if (!inspect) while (next < steps.size() && done(next)) next++;
		if (next == steps.size() && !inspect) return;
		BlockPos from = next == 0 ? head : steps.get(next - 1);
		if (mc.player().blockPosition().equals(from)) return;
		travel = new Travel(from.getX() + 0.5, from.getY(), from.getZ() + 0.5);
	}

	/** Para la grabación: el peldaño actual y el siguiente, de arriba abajo. */
	private void note(Game.Body player, List<BlockPos> cells, BlockPos chosen) {
		Decisions.Builder decision = Decisions.of("bloque", "peldano-de-arriba-abajo@1").slot("rampa")
			.from(player.getX(), player.getY(), player.getZ()).en("para", "rampa").en("peldano", next);
		for (int i = 0; i < cells.size(); i++) {
			BlockPos pos = cells.get(i);
			Decisions.Candidate candidate = decision.candidate().id("p", new int[] {pos.getX(), pos.getY(), pos.getZ()}).score(i);
			if (pos.equals(chosen)) decision.chose(candidate).ref(Choices.ref(pos));
			else if (!solid(pos)) candidate.discard("ya despejado");
		}
		if (chosen == null) decision.none("antes se tapa, o no queda");
		decision.commit();
	}

	private void work(Game.Body player) {
		arrived = true;
		BlockPos target = steps.get(next);
		List<BlockPos> cells = new ArrayList<>();
		// El peldaño donde se está (puede caerle grava) y el siguiente, cada uno de arriba abajo.
		if (next > 0) for (int up = HEIGHT - 1; up >= 0; up--) cells.add(steps.get(next - 1).above(up));
		for (int up = HEIGHT - 1; up >= 0; up--) cells.add(target.above(up));
		BlockPos support = target.below();

		BlockPos fluid = fluid(cells);
		BlockPos block = cells.stream().filter(this::solid).findFirst().orElse(null);
		boolean unsupported = !solid(support);
		if (inspect && (fluid != null || block != null || unsupported)) {
			// Se deja como está: el sector vuelve a excavarse.
			clean = false;
			finished = true;
			return;
		}
		BlockPos source = source(player, cells);
		if (Decisions.on()) note(player, cells, source == null && (fluid == null || !open(cells)) ? block : null);
		if (source != null) place(player, source);
		// Encerrado en la roca no se puede tapar todavía: se abre y, al quedar a la vista, es lo primero.
		else if (block != null && (fluid == null || !open(cells))) {
			// Con un fluido detrás no se abre sin tener con qué taparlo.
			if (fluid != null && WallRepair.stoneSlot(player) < 0) waiting = true;
			else strike(player, block);
		} else if (fluid != null) place(player, fluid);
		else if (unsupported) place(player, support);
		else walk(player, target);
	}

	/** Una fuente pegada a las casillas que ya se puede tapar desde aquí, o null. Va antes que lo que haya corrido: sin ella se seca solo. */
	private BlockPos source(Game.Body player, List<BlockPos> cells) {
		for (BlockPos cell : cells) {
			for (Direction side : Direction.values()) {
				BlockPos neighbor = cell.relative(side);
				if (mc.level().getFluidState(neighbor).isSource() && !cells.contains(neighbor)
					&& WallRepair.against(mc, player.getEyePosition(), neighbor) != null) return neighbor;
			}
		}
		return null;
	}

	/** Hay fluido dentro de las casillas. */
	private boolean open(List<BlockPos> cells) {
		return cells.stream().anyMatch(cell -> mc.level().getBlockState(cell).liquid());
	}

	/** Un fluido en las casillas o pegado a ellas, o null. */
	private BlockPos fluid(List<BlockPos> cells) {
		for (BlockPos cell : cells) {
			if (mc.level().getBlockState(cell).liquid()) return cell;
			for (Direction side : Direction.values()) {
				BlockPos neighbor = cell.relative(side);
				if (mc.level().getBlockState(neighbor).liquid()) return neighbor;
			}
		}
		return null;
	}

	private void strike(Game.Body player, BlockPos pos) {
		// Con la piedra en la mano se picaría a mano.
		if (restore()) return;
		Trace.block(pos.getX(), pos.getY(), pos.getZ());
		BlockHitResult hit = Miner.aim(player, pos);
		if (hit == null) {
			edge(player);
			return;
		}
		if (!pace.getAsBoolean()) {
			Trace.state(Trace.Do.MINA_RITMO);
			return;
		}
		if (strikes.merge(pos, 1, Integer::sum) > STRIKES) {
			waiting = true;
			return;
		}
		waiting = false;
		stuck = 0;
		miner.permit(pos);
		recent.put(pos, ticks);
		if (miner.start(mc, hit)) wait = AFTER_BREAK_TICKS;
	}

	private void place(Game.Body player, BlockPos pos) {
		int slot = WallRepair.stoneSlot(player);
		if (slot < 0) {
			waiting = true;
			return;
		}
		Trace.state(Trace.Do.PARED_PARCHA);
		Trace.block(pos.getX(), pos.getY(), pos.getZ());
		Inventory inventory = player.getInventory();
		if (!Inventory.isHotbarSlot(slot)) {
			int free = WallRepair.spare(inventory);
			if (free < 0) waiting = true;
			else mc.gameMode().handleContainerInput(player.inventoryId(), slot, free, ContainerInput.SWAP, player);
			return;
		}
		if (inventory.getSelectedSlot() != slot) {
			if (tool < 0) tool = inventory.getSelectedSlot();
			inventory.setSelectedSlot(slot);
			return;
		}
		BlockHitResult hit = WallRepair.against(mc, player.getEyePosition(), pos);
		if (hit == null) {
			edge(player);
			return;
		}
		waiting = false;
		stuck = 0;
		Miner.look(player, hit.getLocation());
		mc.gameMode().useItemOn(player, InteractionHand.MAIN_HAND, hit);
		player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
		wait = AFTER_PLACE_TICKS;
	}

	/** No se ve desde aquí: agachado, para no caer, se asoma hacia el siguiente peldaño. */
	private void edge(Game.Body player) {
		if (++stuck > STUCK_TICKS) waiting = true;
		if (next == 0) return;
		BlockPos here = steps.get(next - 1);
		BlockPos target = steps.get(next);
		Vec3 point = new Vec3(here.getX() + 0.5 + LEAN * (target.getX() - here.getX()), 0,
			here.getZ() + 0.5 + LEAN * (target.getZ() - here.getZ()));
		lean(true);
		if (!inspect) Trace.state(Trace.Do.MUEVE_BAJA);
		if (Math.hypot(point.x - player.getX(), point.z - player.getZ()) > 0.1) Walker.towards(mc, point.x, point.z);
	}

	private void walk(Game.Body player, BlockPos target) {
		if (restore()) return;
		waiting = false;
		if (!inspect) Trace.state(Trace.Do.MUEVE_BAJA);
		double x = target.getX() + 0.5;
		double z = target.getZ() + 0.5;
		if (player.onGround() && Math.abs(player.getY() - target.getY()) < 0.1 && Math.hypot(x - player.getX(), z - player.getZ()) < ARRIVED) {
			next++;
			walking = 0;
			stuck = 0;
			return;
		}
		if (++walking > STUCK_TICKS) {
			walking = 0;
			travel = new Travel(x, target.getY(), z);
			return;
		}
		Walker.towards(mc, x, z);
	}

	/** Al llegar abajo todavía puede llegar un rechazo: se mira todo el trazado. */
	private void finish() {
		if (!inspect) {
			if (!recent.isEmpty()) return;
			for (int i = 0; i < steps.size(); i++) {
				if (!done(i)) {
					next = -1;
					return;
				}
			}
		}
		finished = true;
	}

	/** Despejado, sin fluido a la vista y con apoyo. */
	private boolean done(int i) {
		BlockPos step = steps.get(i);
		List<BlockPos> cells = new ArrayList<>();
		for (int up = 0; up < HEIGHT; up++) cells.add(step.above(up));
		return solid(step.below()) && cells.stream().noneMatch(this::solid) && fluid(cells) == null;
	}

	/** A qué peldaño pertenece una casilla despejada, o −1. */
	private int index(BlockPos cell) {
		for (int up = 0; up < HEIGHT; up++) {
			int i = steps.indexOf(cell.below(up));
			if (i >= 0) return i;
		}
		return -1;
	}

	private boolean solid(BlockPos pos) {
		return !mc.level().getBlockState(pos).getCollisionShape(mc.level().blocks(), pos).isEmpty();
	}

	private void lean(boolean down) {
		mc.options().keyShift().setDown(down);
	}

	/** Vuelve al pico; true si este tick se gastó en eso. */
	private boolean restore() {
		if (tool < 0 || mc.player() == null) return false;
		mc.player().getInventory().setSelectedSlot(tool);
		tool = -1;
		return true;
	}
}
