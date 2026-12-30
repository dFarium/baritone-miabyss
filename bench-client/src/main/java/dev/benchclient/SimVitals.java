package dev.benchclient;

import dev.benchclient.sim.Box;
import dev.benchclient.sim.DelayLine;
import dev.benchclient.sim.Item;
import dev.benchclient.sim.Items;
import dev.benchclient.sim.Player;
import dev.benchclient.simgame.body.Consumption;
import dev.benchclient.simgame.body.Curse;
import dev.benchclient.simgame.body.Doors;
import dev.benchclient.simgame.body.Durability;
import dev.benchclient.simgame.body.Effects;
import dev.benchclient.simgame.body.Health;
import dev.benchclient.simgame.body.Hunger;
import dev.benchclient.simgame.body.ItemUse;
import dev.benchclient.simgame.body.Lava;
import dev.benchclient.simgame.body.Scare;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * El cuerpo del jugador en {@link SimGame}: lo que decide el servidor (vida, comida, efectos, uso de objetos, fuego) y
 * lo que de eso ve el cliente, con el retraso de las colas. El hambre y el desgaste van apagados salvo que se pidan:
 * una simulación que no los use sale igual que antes.
 */
final class SimVitals {
	private record Intruder(long from, long until, double x, double y, double z) {
	}

	private final SimGame game;
	private final SimWorld server;
	private final Inventory inventory;
	private final DelayLine<Runnable> up, down;
	private final int downLag;

	// Servidor.
	private Hunger hunger = new Hunger(20, 5, 0, Hunger.Difficulty.PEACEFUL);
	private boolean feels;
	private final Health health = new Health(Health.MAX);
	private final Effects effects = new Effects();
	private final ItemUse use = new ItemUse();
	private final Map<Integer, Lava.Burning> burning = new HashMap<>();
	private final Scare scare = new Scare();
	private final List<Intruder> intruders = new ArrayList<>();
	private Durability wear;
	private Curse curse;
	private int fire;
	private float sentHealth = Health.MAX;
	private int sentFood;
	private boolean sentEmpty;
	private double[] last;
	private boolean wasGround = true;
	private Vec3 spawn;

	// Cliente.
	private final Effects seen = new Effects();
	private float clientHealth = Health.MAX;
	private float clientSaturation = 5;
	private boolean using;
	private int usingSlot;
	private int hurtBy = -1;
	private String died;

	SimVitals(SimGame game, SimWorld server, Inventory inventory, DelayLine<Runnable> up, DelayLine<Runnable> down, int downLag) {
		this.game = game;
		this.server = server;
		this.inventory = inventory;
		this.up = up;
		this.down = down;
		this.downLag = downLag;
	}

	// --- Lo que pone quien monta el escenario ---

	/** Enciende el hambre, desde la comida que ya tiene el jugador. */
	void hunger(float saturation, float exhaustion, Hunger.Difficulty difficulty) {
		int food = game.engine().food;
		hunger = new Hunger(food, saturation, exhaustion, difficulty);
		feels = true;
		sentFood = food;
		sentEmpty = saturation == 0;
		clientSaturation = saturation;
	}

	void wear(long seed) {
		wear = new Durability(seed);
	}

	void curse(Curse value) {
		curse = value;
	}

	void effect(String id, int amplifier, int ticks) {
		effects.apply(id, amplifier, ticks);
		seen.apply(id, amplifier, ticks);
	}

	Scare scare() {
		return scare;
	}

	/** Otro jugador quieto en ese sitio entre esos ticks. */
	void intruder(long from, long until, double x, double y, double z) {
		intruders.add(new Intruder(from, until, x, y, z));
	}

	void kill(String cause) {
		health.kill(cause);
	}

	float serverHealth() {
		return health.health();
	}

	Hunger serverHunger() {
		return hunger;
	}

	int fireTicks() {
		return fire;
	}

	// --- Lo que ve el cliente ---

	float health() {
		return clientHealth;
	}

	float saturation() {
		return clientSaturation;
	}

	int haste() {
		return seen.level(Effects.HASTE);
	}

	int serverHaste() {
		return effects.level(Effects.HASTE);
	}

	MobEffectInstance effect(net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect) {
		Effects.Effect found = seen.get(effect.getRegisteredName());
		return found == null ? null : new MobEffectInstance(effect, found.ticks(), found.amplifier());
	}

	boolean using() {
		return using;
	}

	int takeHurtBy() {
		int taken = hurtBy;
		hurtBy = -1;
		return taken;
	}

	String died() {
		String taken = died;
		died = null;
		return taken;
	}

	/** El cliente va un viaje de vuelta por detrás de lo que aparece en el servidor. */
	private long seenTick() {
		return game.tick() - downLag;
	}

	List<Game.Seen> threats(Vec3 from) {
		return scare.at(seenTick()).stream().map(p -> {
			Vec3 at = new Vec3(p.x(), p.y(), p.z());
			return new Game.Seen(p.model(), p.type(), -1, at, p.height(), (float) from.distanceTo(at));
		}).toList();
	}

	List<Game.Other> players() {
		long at = seenTick();
		return intruders.stream().filter(i -> at >= i.from && at < i.until)
			.map(i -> new Game.Other(new Vec3(i.x, i.y, i.z), false)).toList();
	}

	/** Las cajas que impiden poner un bloque: la propia y las de los demás, ahora o como las ve el cliente. */
	List<Box> bodies(double x, double y, double z, boolean client) {
		long at = client ? seenTick() : game.tick();
		List<Box> found = new ArrayList<>();
		found.add(box(x, y, z));
		for (Intruder i : intruders) if (at >= i.from && at < i.until) found.add(box(i.x, i.y, i.z));
		return found;
	}

	private static Box box(double x, double y, double z) {
		return new Box(x - Player.HALF_WIDTH, y, z - Player.HALF_WIDTH, x + Player.HALF_WIDTH, y + Player.HEIGHT, z + Player.HALF_WIDTH);
	}

	// --- Lo que manda el cliente ---

	void useItem() {
		int slot = inventory.getSelectedSlot();
		ItemStack held = inventory.getItem(slot);
		if (!held.has(DataComponents.CONSUMABLE)) throw SimGame.missing("usar " + held.typeHolder().getRegisteredName());
		int ticks = Consumption.useTicks(held, new Hunger(game.engine().food, 0, 0, Hunger.Difficulty.EASY));
		if (using || ticks == 0) return;
		using = true;
		usingSlot = slot;
		up.send(game.tick(), () -> use.start(slot, ticks));
	}

	void release() {
		if (!using) return;
		using = false;
		up.send(game.tick(), use::release);
	}

	/** La tecla de soltar el montón entero. */
	void toss(int slot, float yaw, float pitch, long seed) {
		ItemStack stack = inventory.getItem(slot);
		if (stack.isEmpty()) return;
		String kind = stack.typeHolder().getRegisteredName();
		int count = stack.getCount();
		inventory.setItem(slot, ItemStack.EMPTY);
		Player player = game.engine();
		var start = new dev.benchclient.simgame.body.Thrown(seed ^ game.tick()).toss(player.x, player.y, player.z, yaw, pitch);
		up.send(game.tick(), () -> game.drop(kind, count, start));
	}

	/** Pulsar un bloque que reacciona en vez de poner. False si no reacciona. */
	boolean use(BlockPos pos, BlockState clicked, int number) {
		Doors.Toggle toggle = Doors.use(clicked);
		if (toggle == null) {
			if (clicked.hasBlockEntity()) throw SimGame.missing("contenedores");
			return false;
		}
		BlockPos other = pos.above(toggle.dy());
		game.predict(pos, toggle.clicked(), number);
		game.predict(other, toggle.other(), number);
		up.send(game.tick(), () -> {
			Doors.Toggle real = Doors.use(server.getBlockState(pos));
			if (real != null) {
				game.change(pos, real.clicked());
				game.change(pos.above(real.dy()), real.other());
				game.counts.merge("puertas", 1, Integer::sum);
			}
			game.answer(pos, number);
			game.answer(other, number);
		});
		return true;
	}

	void respawn() {
		up.send(game.tick(), () -> {
			if (!health.dead()) return;
			health.respawn(hunger, effects);
			use.release();
			fire = 0;
			last = null;
			Vec3 at = spawn;
			game.teleport(at.x, at.y, at.z);
			down.send(game.tick(), () -> {
				seen.clear();
				using = false;
				died = null;
			});
		});
	}

	// --- Cada tick ---

	/** Antes de entregar lo que llega: los efectos del cliente bajan solos. */
	void clientTick() {
		seen.tick();
	}

	/** Después del movimiento del cliente. */
	void clientEnd(boolean moving) {
		if (using && inventory.getSelectedSlot() != usingSlot) release();
		if (using && moving) throw SimGame.missing("andar usando un objeto");
	}

	void spawn(double x, double y, double z) {
		spawn = new Vec3(x, y, z);
		last = new double[] {x, y, z};
	}

	/** Llegó una posición del cliente al servidor. */
	void moved(double x, double y, double z, boolean ground, boolean sprinting) {
		if (health.dead()) return;
		if (last != null) {
			double dx = x - last[0], dy = y - last[1], dz = z - last[2];
			if (feels) {
				hunger.moved(dx, dz, ground, sprinting);
				if (wasGround && !ground && dy > 0) hunger.jumped(sprinting);
			}
			if (curse != null) curse.moved(dy, effects);
			health.moved(dy, ground, !server.getFluidState(BlockPos.containing(x, y, z)).isEmpty(), hunger);
		}
		wasGround = ground;
		last = new double[] {x, y, z};
	}

	/** El servidor rompió un bloque con ese pico. */
	void mined(ItemStack tool, boolean harvests, float hardness, int unbreaking) {
		if (feels && harvests) hunger.mined();
		if (wear != null && wear.mined(tool, unbreaking, hardness)) game.counts.merge("picos rotos", 1, Integer::sum);
	}

	/** El tick del servidor, con su posición del jugador. */
	void serverTick(double x, double y, double z) {
		long tick = game.tick();
		for (Scare.Blow blow : scare.blows(tick)) {
			if (health.hurt(blow.damage(), 0.1F, "mob", hunger) > 0) down.send(tick, () -> hurtBy = blow.attacker());
		}
		if (!health.dead()) {
			health.tick();
			if (use.tick()) finish();
			Effects.Effect starving = effects.get(Effects.HUNGER);
			if (feels && starving != null) hunger.hungerEffect(starving.amplifier());
			effects.tick();
			burn(x, y, z);
			if (feels) {
				Hunger.Change change = hunger.tick(health.health(), Health.MAX);
				health.heal(change.heal());
				health.hurt(change.damage(), 0, "starve", hunger);
			}
		}
		String cause = health.died();
		if (cause != null) down.send(tick, () -> died = cause);
		sync();
	}

	/** Como el juego: solo avisa al cambiar la vida, la comida o si la saturación llega a cero. */
	private void sync() {
		float life = health.health();
		int food = hunger.food();
		float saturation = hunger.saturation();
		boolean empty = saturation == 0;
		if (life == sentHealth && (!feels || food == sentFood && empty == sentEmpty)) return;
		sentHealth = life;
		sentFood = food;
		sentEmpty = empty;
		boolean fed = feels;
		down.send(game.tick(), () -> {
			clientHealth = life;
			if (!fed) return;
			game.engine().food = food;
			clientSaturation = saturation;
		});
	}

	private void finish() {
		int slot = use.slot();
		ItemStack held = inventory.getItem(slot).copy();
		if (!held.has(DataComponents.CONSUMABLE)) return;
		Effects drunk = new Effects();
		ItemStack rest = Consumption.finish(held, hunger, drunk);
		drunk.all().forEach((id, e) -> effects.apply(id, e.amplifier(), e.ticks()));
		boolean potion = held.has(DataComponents.POTION_CONTENTS);
		game.counts.merge(potion ? "bebidas" : "comidas", 1, Integer::sum);
		down.send(game.tick(), () -> {
			if (potion) inventory.setItem(slot, rest);
			else inventory.getItem(slot).shrink(1);
			drunk.all().forEach((id, e) -> seen.apply(id, e.amplifier(), e.ticks()));
			using = false;
		});
	}

	/** El fuego y la lava sobre el jugador. La física de moverse dentro de la lava no se modela. */
	private void burn(double x, double y, double z) {
		if (lava(x - Player.HALF_WIDTH, y, z - Player.HALF_WIDTH, x + Player.HALF_WIDTH, y + Player.HEIGHT, z + Player.HALF_WIDTH)) {
			health.hurt(Lava.DAMAGE, 0.1F, "lava", hunger);
			fire = Lava.BURN_TICKS;
		} else if (fire > 0) {
			if (fire % 20 == 0) health.hurt(1, 0, "fire", hunger);
			fire--;
		}
	}

	private boolean lava(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
		for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(minX, minY, minZ), BlockPos.containing(maxX, maxY, maxZ))) {
			if (server.getFluidState(pos).is(FluidTags.LAVA) && minY < pos.getY() + Lava.SOURCE_HEIGHT) return true;
		}
		return false;
	}

	/** Los objetos que tocan la lava. El suyo desaparece en el segundo tick, así que no se cambia cómo se mueven. */
	void burnItems(Items items) {
		for (Item item : items.all()) {
			if (item.count <= 0 || !lava(item.x, item.y, item.z, item.x, item.y, item.z)) continue;
			if (!burning.computeIfAbsent(item.id, id -> new Lava.Burning()).touch()) continue;
			game.counts.merge("quemados", item.count, Integer::sum);
			item.count = 0;
		}
	}
}
