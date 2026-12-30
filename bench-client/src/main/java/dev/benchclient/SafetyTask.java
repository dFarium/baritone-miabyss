package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Decisions;
import com.google.gson.JsonObject;
import dev.benchclient.core.Task;
import dev.benchclient.core.Threats;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * La retirada al cuarto seguro ante una amenaza, la espera ahí sin trabajo y la vuelta tras morir
 * (docs/16-seguridad.md). Tiene prioridad de emergencia: no espera a que la otra tarea pueda soltarse.
 */
final class SafetyTask implements Task {
	/** Sin asignación o con el proyecto en pausa más de esto, se va a esperar al cuarto. */
	private final int STANDBY_TICKS;
	/** El camino al cuarto se mira como mucho una vez por segundo. */
	private final int CHECK_TICKS;
	/** Si Baritone no encontró camino, no se insiste enseguida: cada intento quitaría el control a la excavación. */
	private final int RETRY_TICKS;
	/** El sitio al que lleva el viaje en marcha. */
	private DepositTask.Depot heading;
	/** Tras reaparecer, los trozos del mundo tardan en llegar. */
	private final int STRANDED_TICKS;
	private final double THERE;
	/** Cada cuánto se mira si quedó abierta la puerta del cuarto. */
	private final int DOOR_TICKS;

	/** Lo que necesita saber de quien la usa. `spot` es el sitio propio en el cuarto, o null sin cuarto declarado. */
	record Context(Supplier<DepositTask.Depot> spot, Predicate<DepositTask.Depot> onFoot, BooleanSupplier dead,
		BooleanSupplier idle, BooleanSupplier paused, BooleanSupplier others, BooleanSupplier hungry, BooleanSupplier working, Consumer<String> alert) {}

	private final Game mc;
	private final Context context;
	private final ThreatMonitor monitor;
	private final Threats.Alarm alarm = new Threats.Alarm();
	private Travel travel;
	private long ticks;
	private long checked;
	private long blockedUntil;
	private boolean reachable;
	/** Hay una amenaza en este tick. */
	private boolean threatened;
	/** Cuándo se puede volver a tocar la puerta. */
	private long doorAt;
	private int idleTicks;
	private int deadTicks;
	private boolean strandedSaid;
	private JsonObject note;

	SafetyTask(Game mc, Context context) {
		Params params = mc.params();
		STANDBY_TICKS = params.integer("SafetyTask.STANDBY_TICKS");
		CHECK_TICKS = params.integer("SafetyTask.CHECK_TICKS");
		checked = -CHECK_TICKS;
		RETRY_TICKS = params.integer("SafetyTask.RETRY_TICKS");
		STRANDED_TICKS = params.integer("SafetyTask.STRANDED_TICKS");
		THERE = params.real("SafetyTask.THERE");
		DOOR_TICKS = params.integer("SafetyTask.DOOR_TICKS");
		this.mc = mc;
		this.context = context;
		monitor = new ThreatMonitor(mc);
	}

	boolean retreating() {
		return alarm.active();
	}

	/** Quieta, sin nada a medias: se puede confirmar una orden o soltar un sector. */
	boolean standing() {
		return travel == null && mc.player().onGround();
	}

	/** Lo que hay que anotar en el tick, una sola vez. */
	JsonObject takeNote() {
		JsonObject taken = note;
		note = null;
		return taken;
	}

	/** Olvida la retirada en curso y lo que llevaba contado tras morir. */
	void died() {
		alarm.reset();
		travel = null;
		deadTicks = 0;
		blockedUntil = 0;
		strandedSaid = false;
	}

	@Override
	public Priority priority() {
		return Priority.EMERGENCY;
	}

	@Override
	public void observe() {
		ticks++;
		Game.Body player = mc.player();
		boolean dead = context.dead().getAsBoolean();
		idleTicks = context.idle().getAsBoolean() ? idleTicks + 1 : 0;
		int hurtBy = mc.takeHurtBy();
		if (!dead) watch(player, hurtBy);
		boolean wanted = dead || alarm.active() || idleTicks >= STANDBY_TICKS;
		if (!wanted) {
			checked = ticks - CHECK_TICKS;
			return;
		}
		DepositTask.Depot spot = context.spot().get();
		if (ticks - checked >= CHECK_TICKS && player.onGround()) {
			checked = ticks;
			reachable = spot != null && (there(spot) || ticks >= blockedUntil && context.onFoot().test(spot));
		}
		if (!dead) {
			deadTicks = 0;
		} else if (++deadTicks > STRANDED_TICKS && !strandedSaid && (spot == null || !reachable)) {
			strandedSaid = true;
			BenchClient.LOGGER.warn("Muerto y sin camino al cuarto seguro: se queda donde está");
			context.alert().accept("dead_stranded");
		}
	}

	/** Para la grabación: retirarse, esperar en el cuarto o seguir, con lo que se vio. */
	private void note(Game.Body player, Threats.Sighting seen, boolean hit, int hurtBy, boolean persists) {
		DepositTask.Depot spot = context.spot().get();
		boolean there = spot != null && there(spot);
		String chosen = !alarm.active() ? "seguir" : there ? "esperar" : "retirarse";
		Decisions.Builder decision = Decisions.of("seguridad", "alarma-con-calma@1")
			.from(player.getX(), player.getY(), player.getZ()).en("amenaza", seen == null ? null : seen.mob())
			.en("distancia", seen == null ? null : seen.distance()).en("visible", seen == null ? null : seen.visible())
			.en("golpeado", hit).en("atacante", hurtBy).en("vida", player.getHealth()).en("calmaNecesaria", alarm.calmNeeded())
			.en("cuartoAlcanzable", spot != null && reachable).en("persiste", persists);
		int order = 0;
		for (String option : new String[] {"retirarse", "esperar", "seguir"}) {
			Decisions.Candidate candidate = decision.candidate().id("accion", option).score(order++);
			if (option.equals(chosen)) decision.chose(candidate);
			else candidate.discard(option.equals("seguir") ? "alarma activa" : !alarm.active() ? "sin alarma" : option.equals("esperar") ? "aún no está en el cuarto" : "ya está en el cuarto");
		}
		decision.commit();
	}

	private void watch(Game.Body player, int hurtBy) {
		Threats.Sighting seen = monitor.look();
		// El daño de un jugador no es un mob; un atacante que el cliente no conoce, sí.
		boolean hit = hurtBy >= 0 && hurtBy != player.getId() && !mc.level().isPlayer(hurtBy);
		threatened = seen != null || hit;
		boolean was = alarm.active();
		boolean persists = alarm.tick(threatened, player.getHealth(), context.working().getAsBoolean());
		if (Decisions.on()) note(player, seen, hit, hurtBy, persists);
		if (alarm.active() != was) {
			note = new JsonObject();
			if (was) {
				note.addProperty("back", true);
				BenchClient.LOGGER.info("Sin amenazas: vuelve al trabajo");
			} else {
				String cause = seen != null ? seen.mob() : hit ? "daño" : "vida baja";
				note.addProperty("retreat", cause);
				if (seen != null) note.addProperty("distance", seen.distance());
				note.addProperty("calmSeconds", alarm.calmNeeded() / 20);
				checked = ticks - CHECK_TICKS;
				BenchClient.LOGGER.warn("Amenaza ({}): retirada", cause);
				if (context.spot().get() == null) BenchClient.LOGGER.warn("Sin cuarto seguro declarado: espera quieto");
			}
		}
		if (persists) context.alert().accept("threat_persists");
	}

	@Override
	public boolean wants() {
		if (context.dead().getAsBoolean()) return true;
		DepositTask.Depot spot = context.spot().get();
		// Sin cuarto se queda quieto; sin camino sigue excavando, que es lo que le abre la salida.
		if (alarm.active()) {
			// Ya a salvo y sin nada cerca cede para comer: sin hambre cubierta la vida no vuelve.
			if (spot != null && there(spot) && !threatened && context.hungry().getAsBoolean()) return false;
			return spot == null || reachable;
		}
		return spot != null && reachable && idleTicks >= STANDBY_TICKS && !context.others().getAsBoolean();
	}

	@Override
	public boolean canYield() {
		return mc.player().onGround();
	}

	@Override
	public Worker.State state() {
		if (context.dead().getAsBoolean()) return Worker.State.DEAD;
		if (alarm.active()) return travel != null ? Worker.State.RETREATING : Worker.State.WAITING_FOR_SAFETY;
		if (travel != null) return Worker.State.NAVIGATING;
		return context.paused().getAsBoolean() ? Worker.State.PAUSED : Worker.State.WAITING;
	}

	@Override
	public void take() {
		Walker.stop(mc);
		travel = null;
	}

	@Override
	public void tick() {
		Walker.stop(mc);
		DepositTask.Depot spot = context.spot().get();
		if (spot == null || !reachable) {
			Trace.state(context.dead().getAsBoolean() || alarm.active() ? Trace.Do.ESPERA_OTRO : Trace.Do.ESPERA_SECTOR);
			return;
		}
		if (travel == null) {
			if (there(spot)) {
				Trace.state(Trace.Do.ESPERA_CUARTO);
				closeDoor(mc.player());
				return;
			}
			travel = new Travel(spot.x(), spot.y(), spot.z());
			heading = spot;
		} else if (spot != heading) {
			// Otro ocupó el sitio por el camino: se va al que toca ahora.
			if (Travel.halt(mc)) travel = null;
			return;
		}
		Trace.state(Trace.Do.MUEVE_CUARTO);
		try {
			if (travel.tick(mc, null)) travel = null;
		} catch (IllegalStateException error) {
			BenchClient.LOGGER.warn("Sin camino al cuarto seguro: {}", error.getMessage());
			travel = null;
			reachable = false;
			blockedUntil = ticks + RETRY_TICKS;
		}
	}

	/**
	 * Baritone abre las puertas de madera y no las cierra. La cierra uno solo, el más cercano: dos clics a la vez la
	 * volverían a abrir. Con alguien en el hueco se espera.
	 */
	private void closeDoor(Game.Body player) {
		if (ticks < doorAt) return;
		doorAt = ticks + DOOR_TICKS;
		for (BlockPos pos : BlockPos.betweenClosed(player.blockPosition().offset(-4, 0, -4), player.blockPosition().offset(4, 0, 4))) {
			BlockState state = mc.level().getBlockState(pos);
			if (!(state.getBlock() instanceof DoorBlock door) || !door.type().canOpenByHand() || !state.getValue(DoorBlock.OPEN)) continue;
			Vec3 at = Vec3.atBottomCenterOf(pos);
			double own = player.position().distanceTo(at);
			boolean leave = mc.level().players().stream().anyMatch(other -> !other.isSpectator()
				&& (other.position().distanceTo(at) < 1.5 || other.position().distanceTo(at) < own));
			BlockHitResult hit = leave ? null : Miner.aim(player, pos.immutable());
			if (hit == null) continue;
			Miner.look(player, hit.getLocation());
			mc.gameMode().useItemOn(player, InteractionHand.MAIN_HAND, hit);
			return;
		}
	}

	private boolean there(DepositTask.Depot spot) {
		Game.Body player = mc.player();
		return player.onGround() && Math.hypot(spot.x() - player.getX(), spot.z() - player.getZ()) < THERE
			&& Math.abs(spot.y() - player.getY()) < Travel.LEVEL;
	}

	@Override
	public void release() {
		Walker.stop(mc);
		travel = null;
	}

	@Override
	public boolean released() {
		return Travel.halt(mc);
	}
}
