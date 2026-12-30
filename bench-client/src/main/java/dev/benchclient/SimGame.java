package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Ores;
import dev.benchclient.sim.Box;
import dev.benchclient.sim.DelayLine;
import dev.benchclient.sim.Item;
import dev.benchclient.sim.Items;
import dev.benchclient.sim.Mining;
import dev.benchclient.sim.Player;
import dev.benchclient.sim.SprintEcho;
import dev.benchclient.simgame.body.Placement;
import dev.benchclient.simgame.body.Thrown;
import dev.benchclient.simgame.Loot;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * El juego simulado: un cliente y un servidor separados por una ida y vuelta fija. El cliente predice lo suyo (romper,
 * poner, moverse) y el servidor contesta después; de ahí salen solos los rechazos, los objetos que se ven tarde y el
 * eco de correr. Los contenedores los lleva `SimStorage`. Comida y bichos no están: piden algo de eso y falla diciéndolo.
 */
final class SimGame implements Game {
	/** Lo que hace aparecer una rotura además de su botín: las vetas. */
	interface Veins {
		List<Change> broken(BlockPos pos);

		/** El mineral que esa casilla llegó a tener, o null: nadie puede romper como piedra lo que era veta. */
		default BlockState hidden(BlockPos pos) {
			return null;
		}

		/** Lo que de verdad suelta una rotura que daría `normal`; `was`: lo que había. */
		default List<Loot.Drop> loot(BlockPos pos, BlockState was, List<Loot.Drop> normal) {
			return normal;
		}
	}

	record Change(BlockPos pos, BlockState state) {
	}

	private static final float EYE = 1.62F;
	private static final float HALF_ITEM = 0.125F;
	private static final double RANGE = 4.5;

	private final SimWorld client;
	private final SimWorld server;
	/** Lo que comparten todos los jugadores del mismo mundo. */
	private final SimServer shared;
	private final Player player;
	private final SimKeys keys = new SimKeys();
	private Game.Route route;
	private SimStorage.Seat seat;
	private final Body body = new SimBody();
	private final World world = new SimView();
	private final Hands hands = new SimHands();
	private final Inventory inventory = new Inventory(null, new EntityEquipment());
	private final Veins veins;
	private final long seed;

	private long tick;
	private float yaw, pitch;
	private final Mining mining = new Mining();
	private BlockPos destroying;
	private int sentSlot, serverSlot;
	/**
	 * Eficiencia que aplica cada lado. Es un atributo del jugador: el servidor la cambia en su tick al ver otra cosa en la
	 * mano y el cliente se entera un viaje después. −1: aún sin mirar.
	 */
	private int efficiency = -1, serverEfficiency = -1;

	/** Ida: lo que el cliente manda. Vuelta: lo que el servidor contesta. */
	private final DelayLine<Runnable> up;
	private final DelayLine<Runnable> down;
	/** Casillas con un cambio del cliente sin confirmar, y el número de la última acción. */
	private final java.util.Map<BlockPos, Integer> predicted = new java.util.HashMap<>();
	private int sequence;
	/** El bloque que se empezó a romper en este tick. */
	private BlockPos started;
	private final SprintEcho echo;
	private final int roundTrip;
	/** Los demás se ven donde estaban: un viaje de red y lo que el juego tarda en acercarlos a la última posición. */
	private static final int SMOOTHING = 2;
	private final java.util.ArrayDeque<Vec3> trail = new java.util.ArrayDeque<>();

	/** Los objetos del servidor y lo que el cliente ve de ellos. */
	private final Items items;
	/** Vida, comida, efectos, uso de objetos y lo demás del cuerpo. */
	private final SimVitals vitals;
	/** Hasta este tick se ignoran las posiciones que el cliente mandó antes de saber que reapareció. */
	private long teleported;
	private final Map<Integer, SimDrop> drops = new LinkedHashMap<>();
	/** Rotura de varios ticks que el servidor está contando. */
	private BlockPos serverBreaking;
	private long serverStarted;
	private double serverX, serverY, serverZ;
	private boolean serverGround = true;
	private float serverYaw, serverPitch;
	private int thrown;

	final Map<String, Integer> counts = new java.util.TreeMap<>();

	/**
	 * `initial`: el mundo al empezar, el mismo en los dos lados. `roundTrip`: los ticks de ida y vuelta medidos.
	 */
	SimGame(SimWorld client, SimWorld server, int roundTrip, Veins veins, long seed) {
		this(client, new SimServer(server), roundTrip, veins, seed);
	}

	/** Otro jugador en el mismo mundo: `client` es su vista, igual al servidor en este momento. */
	SimGame(SimWorld client, SimServer shared, int roundTrip, Veins veins, long seed) {
		this.client = client;
		this.shared = shared;
		this.server = shared.world;
		shared.games.add(this);
		this.veins = veins;
		this.seed = seed;
		this.roundTrip = roundTrip;
		int half = roundTrip / 2;
		share(new SimStorage());
		up = new DelayLine<>(half);
		down = new DelayLine<>(roundTrip + 1 - half);
		echo = new SprintEcho(roundTrip);
		player = new Player(client.physics);
		items = shared.items;
		route = new SimRoute(this);
		vitals = new SimVitals(this, server, inventory, up, down, roundTrip + 1 - half);
	}

	void place(double x, double y, double z, double vx, double vy, double vz, boolean ground, float yaw, int food, int haste, int slot) {
		player.reset(x, y, z, vx, vy, vz, ground, false, false);
		player.food = food;
		this.yaw = yaw;
		if (haste > 0) vitals.effect("minecraft:haste", haste - 1, 20_000);
		vitals.spawn(x, y, z);
		inventory.setSelectedSlot(slot);
		sentSlot = serverSlot = slot;
		serverX = x;
		serverY = y;
		serverZ = z;
	}

	SimVitals vitals() {
		return vitals;
	}

	/** Reaparición: el servidor lo pone ahí y el cliente se entera después. */
	void teleport(double x, double y, double z) {
		serverX = x;
		serverY = y;
		serverZ = z;
		serverGround = true;
		teleported = tick + roundTrip + 1;
		// La velocidad de quien está posado: con 0, el primer tick no vería el suelo.
		down.send(tick, () -> player.reset(x, y, z, 0, -0.0784, 0, true, false, false));
	}

	Inventory inventory() {
		return inventory;
	}

	/** Los cofres y mesas de este mundo. */
	SimStorage storage() {
		return seat.storage();
	}

	/** Usa los contenedores de otro worker; antes del primer tick. */
	void share(SimStorage shared) {
		// Ida y vuelta exacta, como en la grabación: un clic se contesta `roundTrip` ticks después.
		seat = shared.join(this, inventory, roundTrip / 2, roundTrip - roundTrip / 2);
	}

	Vec3 position() {
		return new Vec3(player.x, player.y, player.z);
	}

	/** El inventario del servidor, que es donde se gasta, se desgasta y se cobra. */
	Inventory held() {
		return seat.held();
	}

	/** Lo tirado sale al mundo como objeto, con la velocidad y la espera de la tecla de soltar; la lava la pone {@link SimVitals}. */
	void throwItem(ItemStack stack) {
		Thrown.Start start = new Thrown(seed * 31 + ++thrown).toss(serverX, serverY, serverZ, serverYaw, serverPitch);
		items.add(new Item(shared.nextItem++, id(stack), stack.getCount(), stack.getMaxStackSize(), start.x(), start.y(), start.z(), start.vx(),
			start.vy(), start.vz(), start.delay()));
		counts.merge("tirados", stack.getCount(), Integer::sum);
	}

	long tick() {
		return tick;
	}

	Player engine() {
		return player;
	}

	/** Lo que llega del servidor antes de que el cliente haga su tick. */
	void begin(long now) {
		tick = now;
		started = null;
		if (efficiency < 0) efficiency = serverEfficiency = level(inventory.getItem(inventory.getSelectedSlot()), "efficiency");
		for (SimDrop drop : drops.values()) drop.age++;
		vitals.clientTick();
		down.deliver(tick, Runnable::run);
		seat.begin(tick);
		echo.receive(tick, player);
	}

	/** Objetos que siguen en el suelo: al acabar el sector, lo perdido. */
	int onGround() {
		return items.all().stream().mapToInt(item -> item.count).sum();
	}

	BlockPos started() {
		return started;
	}

	/** Después del controlador: el jugador se mueve y el servidor hace su tick. */
	void end() {
		move(false);
		// Los objetos que ya había dan su paso; lo que llega ahora del cliente suelta los suyos para el siguiente.
		items.tick(null);
		vitals.burnItems(items);
		receive();
		publish();
	}

	/** El jugador se mueve y manda dónde quedó. `routed`: ya lo movió una ruta y no se le aplica la física. */
	void move(boolean routed) {
		carry();
		if (!routed) player.tick(new dev.benchclient.sim.Keys(keys.up.down, keys.back.down, keys.left.down, keys.right.down, keys.jump.down,
			keys.sprint.down), yaw);
		trail.addLast(position());
		if (trail.size() > roundTrip + SMOOTHING) trail.removeFirst();
		for (SimGame other : shared.games) {
			if (other == this || other.trail.isEmpty()) continue;
			Vec3 at = other.trail.getFirst();
			player.pushedBy(at.x, at.y, at.z);
		}
		echo.send(tick, player.sprinting);
		double x = player.x, y = player.y, z = player.z;
		boolean ground = player.onGround;
		boolean sprinting = player.sprinting;
		vitals.clientEnd(keys.up.down || keys.back.down || keys.left.down || keys.right.down);
		float lookYaw = yaw, lookPitch = pitch;
		up.send(tick, () -> {
			// Mirar llega aunque la posición se ignore tras reaparecer.
			serverYaw = lookYaw;
			serverPitch = lookPitch;
			if (tick < teleported) return;
			serverX = x;
			serverY = y;
			serverZ = z;
			serverGround = ground;
			vitals.moved(x, y, z, ground, sprinting);
		});
	}

	/** El servidor atiende lo que le llegó de este jugador y le da lo que alcance. */
	void receive() {
		up.deliver(tick, Runnable::run);
		equip();
		// Antes de recoger: lo recogido ahora se manda en el tick siguiente, como el resto del inventario. El cuerpo va
		// después: lo que gaste o desgaste sale en esa misma tanda.
		seat.serverTick(tick);
		vitals.serverTick(serverX, serverY, serverZ);
		pickUp();
	}

	/** Como el juego: avisa de la casilla elegida en cada tick y antes de usar algo, solo si cambió. */
	private void carry() {
		int slot = inventory.getSelectedSlot();
		if (slot == sentSlot) return;
		sentSlot = slot;
		up.send(tick, () -> serverSlot = slot);
	}

	/** Lo que se atendió antes en este tick aún usó la Eficiencia de lo que había en la mano. */
	private void equip() {
		int held = level(seat.held().getItem(serverSlot), "efficiency");
		if (held == serverEfficiency) return;
		serverEfficiency = held;
		down.send(tick, () -> efficiency = held);
	}

	/** Un cambio del mundo que no hace este worker (otro worker, grava), ya en el tick del servidor. */
	void external(BlockPos pos, BlockState state) {
		boolean broke = state.isAir() && !server.getBlockState(pos).isAir();
		change(pos, state);
		if (broke) reveal(pos);
	}

	void change(BlockPos pos, BlockState state) {
		BlockState before = server.getBlockState(pos);
		server.set(pos, state);
		shared.changed.accept(pos, new BlockState[] {before, state});
		for (SimGame each : shared.games) each.see(pos, state);
	}

	private void see(BlockPos pos, BlockState state) {
		down.send(tick, () -> {
			// Como el juego: lo que el cliente dio por hecho no se toca hasta que llega su confirmación.
			if (!predicted.containsKey(pos)) client.set(pos, state);
		});
	}

	/** El cliente da por hecho un cambio suyo, con el número de la acción que lo mandó. */
	void predict(BlockPos pos, BlockState state, int sequence) {
		predicted.put(pos, sequence);
		client.set(pos, state);
	}

	private void reveal(BlockPos pos) {
		for (Change vein : veins.broken(pos)) {
			// Si el vecino ya no está, se salta.
			if (server.getBlockState(vein.pos()).is(Blocks.STONE)) change(vein.pos(), vein.state());
			else counts.merge("veta saltada", 1, Integer::sum);
		}
	}

	private void serverBreak(BlockPos pos, int slot) {
		BlockState state = server.getBlockState(pos);
		if (state.isAir()) return;
		ItemStack tool = seat.held().getItem(slot);
		boolean harvests = !state.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(state);
		vitals.mined(tool, harvests, state.getDestroySpeed(server, pos), level(tool, "unbreaking"));
		change(pos, Blocks.AIR.defaultBlockState());
		counts.merge("rotos", 1, Integer::sum);
		if (Ores.ore(state.typeHolder().getRegisteredName())) counts.merge("minerales", 1, Integer::sum);
		if (harvests) {
			SplittableRandom random = random(pos);
			for (Loot.Drop drop : veins.loot(pos, state,
				Loot.of(state.getBlock(), level(tool, "silk_touch") > 0, level(tool, "fortune"), random))) {
				spawn(pos, drop, random);
			}
		}
		reveal(pos);
	}

	/** Azar propio de cada casilla: la misma semilla y el mismo bloque dan lo mismo, se rompa cuando se rompa. */
	private SplittableRandom random(BlockPos pos) {
		return new SplittableRandom(seed * 0x9E3779B97F4A7C15L ^ pos.asLong());
	}

	private void spawn(BlockPos pos, Loot.Drop drop, SplittableRandom random) {
		double x = pos.getX() + 0.5 + random.nextDouble(-0.25, 0.25);
		double y = pos.getY() + 0.5 + random.nextDouble(-0.25, 0.25) - HALF_ITEM;
		double z = pos.getZ() + 0.5 + random.nextDouble(-0.25, 0.25);
		items.add(new Item(shared.nextItem++, drop.item(), drop.count(), Loot.maxStack(drop.item()), x, y, z,
			random.nextDouble() * 0.2 - 0.1, 0.2, random.nextDouble() * 0.2 - 0.1, 10));
	}

	private void pickUp() {
		Box box = new Box(serverX - Player.HALF_WIDTH, serverY, serverZ - Player.HALF_WIDTH, serverX + Player.HALF_WIDTH,
			serverY + Player.HEIGHT, serverZ + Player.HALF_WIDTH);
		for (Item item : items.all()) {
			if (item.count <= 0 || !Items.reaches(box, item)) continue;
			int taken = seat.pickUp(item.kind, item.count);
			if (taken <= 0) continue;
			item.count -= taken;
			counts.merge("recogidos", taken, Integer::sum);
		}
		items.all().removeIf(item -> item.count <= 0);
	}

	private static String id(ItemStack stack) {
		return stack.typeHolder().getRegisteredName();
	}

	private static int level(ItemStack stack, String enchantment) {
		for (var each : stack.getEnchantments().entrySet()) {
			if (each.getKey().getRegisteredName().equals("minecraft:" + enchantment)) return each.getIntValue();
		}
		return 0;
	}

	/** El cliente se entera de dónde están los objetos un viaje después. */
	void publish() {
		record Seen(int id, String kind, int count, double x, double y, double z, double vy, boolean ground) {
		}
		List<Seen> seen = new ArrayList<>(items.all().size());
		for (Item item : items.all()) {
			seen.add(new Seen(item.id, item.kind, item.count, item.x, item.y, item.z, item.vy, item.onGround));
		}
		down.send(tick, () -> {
			Set<Integer> alive = new HashSet<>();
			for (Seen each : seen) {
				alive.add(each.id);
				SimDrop drop = drops.computeIfAbsent(each.id, key -> new SimDrop(each.id,
					new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(each.kind)), each.count)));
				drop.x = each.x;
				drop.y = each.y;
				drop.z = each.z;
				drop.ground = each.ground;
				drop.stack.setCount(each.count);
			}
			drops.values().removeIf(drop -> {
				if (alive.contains(drop.id)) return false;
				drop.alive = false;
				return true;
			});
		});
	}

	private float progress(ItemStack tool, BlockState state, BlockPos pos, boolean ground, int haste, int efficiency) {
		float hardness = state.getDestroySpeed(client, pos);
		if (hardness < 0) return 0;
		if (hardness == 0) return 1;
		float speed = tool.getDestroySpeed(state);
		boolean harvests = !state.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(state);
		return Mining.speed(hardness, speed, efficiency, haste, harvests, ground);
	}

	@Override
	public Body player() {
		return body;
	}

	@Override
	public World level() {
		return world;
	}

	@Override
	public Hands gameMode() {
		return hands;
	}

	@Override
	public Game.Keys options() {
		return keys.facade;
	}

	@Override
	public Game.Route route() {
		return route;
	}

	@Override
	public long nanoTime() {
		return tick * 50_000_000L;
	}

	@Override
	public long millis() {
		return tick * 50;
	}

	@Override
	public String serverAddress() {
		return "sim";
	}

	@Override
	public void closeDeathScreen() {
	}

	@Override
	public int takeHurtBy() {
		return vitals.takeHurtBy();
	}

	private Params params = Params.DEFAULT;

	/** Antes de crear los controladores, que leen los suyos al construirse. */
	void params(Params params) {
		this.params = params;
	}

	@Override
	public Params params() {
		return params;
	}

	@Override
	public String died() {
		return vitals.died();
	}

	@Override
	public void forgetDeath() {
		vitals.died();
	}

	@Override
	public void holdingUse(boolean holding) {
	}

	@Override
	public boolean placeRecipe(String block, int ingredients) {
		return seat.client.placeRecipe(block, ingredients);
	}

	static UnsupportedOperationException missing(String what) {
		return new UnsupportedOperationException("no simulado: " + what);
	}

	private static final class SimKey implements Game.Key {
		boolean down;

		@Override
		public void setDown(boolean value) {
			down = value;
		}

		@Override
		public boolean isDown() {
			return down;
		}
	}

	private static final class SimKeys {
		final SimKey up = new SimKey(), back = new SimKey(), left = new SimKey(), right = new SimKey(), sprint = new SimKey(),
			jump = new SimKey(), shift = new SimKey();
		final Game.Keys facade = new Game.Keys(up, back, left, right, sprint, jump, shift);
	}

	private static final class SimDrop implements Drop {
		final int id;
		final ItemStack stack;
		double x, y, z;
		boolean ground;
		boolean alive = true;
		int age;

		SimDrop(int id, ItemStack stack) {
			this.id = id;
			this.stack = stack;
		}

		@Override
		public int getId() {
			return id;
		}

		@Override
		public double getX() {
			return x;
		}

		@Override
		public double getY() {
			return y;
		}

		@Override
		public double getZ() {
			return z;
		}

		@Override
		public int getBlockX() {
			return (int) Math.floor(x);
		}

		@Override
		public int getBlockZ() {
			return (int) Math.floor(z);
		}

		@Override
		public Vec3 position() {
			return new Vec3(x, y, z);
		}

		@Override
		public BlockPos blockPosition() {
			return BlockPos.containing(x, y, z);
		}

		@Override
		public boolean onGround() {
			return ground;
		}

		@Override
		public boolean isAlive() {
			return alive;
		}

		@Override
		public int tickCount() {
			return age;
		}

		@Override
		public ItemStack getItem() {
			return stack;
		}
	}

	private final class SimBody implements Body {
		private final FoodData food = new FoodData();

		@Override
		public double getX() {
			return player.x;
		}

		@Override
		public double getY() {
			return player.y;
		}

		@Override
		public double getZ() {
			return player.z;
		}

		@Override
		public int getBlockX() {
			return (int) Math.floor(player.x);
		}

		@Override
		public int getBlockY() {
			return (int) Math.floor(player.y);
		}

		@Override
		public int getBlockZ() {
			return (int) Math.floor(player.z);
		}

		@Override
		public Vec3 position() {
			return new Vec3(player.x, player.y, player.z);
		}

		@Override
		public BlockPos blockPosition() {
			return BlockPos.containing(player.x, player.y, player.z);
		}

		@Override
		public Vec3 getEyePosition() {
			return new Vec3(player.x, player.y + EYE, player.z);
		}

		@Override
		public double getEyeY() {
			return player.y + EYE;
		}

		@Override
		public boolean onGround() {
			return player.onGround;
		}

		@Override
		public float getYRot() {
			return yaw;
		}

		@Override
		public void setYRot(float value) {
			yaw = value;
		}

		@Override
		public float getXRot() {
			return pitch;
		}

		@Override
		public void setXRot(float value) {
			pitch = value;
		}

		@Override
		public Vec3 getDeltaMovement() {
			return new Vec3(player.vx, player.vy, player.vz);
		}

		@Override
		public Inventory getInventory() {
			return inventory;
		}

		@Override
		public AbstractContainerMenu containerMenu() {
			return seat.client.containerMenu();
		}

		@Override
		public InventoryMenu inventoryMenu() {
			return seat.client.inventoryMenu();
		}

		@Override
		public int inventoryId() {
			return 0;
		}

		@Override
		public void closeContainer() {
			seat.client.closeContainer();
		}

		@Override
		public float getHealth() {
			return vitals.health();
		}

		@Override
		public float getMaxHealth() {
			return 20;
		}

		@Override
		public FoodData getFoodData() {
			food.setFoodLevel(player.food);
			food.setSaturation(vitals.saturation());
			return food;
		}

		@Override
		public MobEffectInstance getEffect(Holder<MobEffect> effect) {
			return vitals.effect(effect);
		}

		@Override
		public double blockInteractionRange() {
			return RANGE;
		}

		@Override
		public boolean isUsingItem() {
			return vitals.using();
		}

		@Override
		public boolean isDeadOrDying() {
			return vitals.health() <= 0;
		}

		@Override
		public void respawn() {
			vitals.respawn();
		}

		@Override
		public int getId() {
			return 0;
		}

		@Override
		public UUID getUUID() {
			return new UUID(0, seed);
		}

		@Override
		public String name() {
			return "sim";
		}

		@Override
		public void swing(InteractionHand hand, SwingAnimation animation, boolean fromServer) {
		}

		@Override
		public double distanceToSqr(Vec3 point) {
			return position().distanceToSqr(point);
		}

		@Override
		public double distanceToSqr(Drop drop) {
			return position().distanceToSqr(drop.position());
		}

		@Override
		public float distanceTo(Drop drop) {
			// El juego lo calcula en precisión simple.
			float dx = (float) (player.x - drop.getX()), dy = (float) (player.y - drop.getY()), dz = (float) (player.z - drop.getZ());
			return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
		}

		@Override
		public float destroyProgress(BlockState state, BlockPos pos) {
			return progress(inventory.getItem(inventory.getSelectedSlot()), state, pos, player.onGround, vitals.haste(), efficiency);
		}

		@Override
		public BlockHitResult clip(Vec3 from, Vec3 to, ClipContext.Block shape) {
			return client.clip(new ClipContext(from, to, shape, ClipContext.Fluid.NONE, CollisionContext.empty()));
		}
	}

	private final class SimView implements World {
		@Override
		public BlockState getBlockState(BlockPos pos) {
			return client.getBlockState(pos);
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return client.getFluidState(pos);
		}

		@Override
		public boolean hasChunkAt(BlockPos pos) {
			return pos.getX() >= client.minX && pos.getX() <= client.maxX && pos.getZ() >= client.minZ && pos.getZ() <= client.maxZ;
		}

		@Override
		public BlockGetter blocks() {
			return client;
		}

		@Override
		public List<Drop> drops(AABB zone) {
			List<Drop> found = new ArrayList<>();
			for (SimDrop drop : drops.values()) {
				if (drop.x + HALF_ITEM > zone.minX && drop.x - HALF_ITEM < zone.maxX && drop.y + 2 * HALF_ITEM > zone.minY
					&& drop.y < zone.maxY && drop.z + HALF_ITEM > zone.minZ && drop.z - HALF_ITEM < zone.maxZ) found.add(drop);
			}
			return found;
		}

		@Override
		public Drop drop(int id) {
			return drops.get(id);
		}

		@Override
		public boolean hasEntity(int id) {
			return drops.containsKey(id);
		}

		@Override
		public boolean isPlayer(int id) {
			return false;
		}

		@Override
		public List<Other> players() {
			List<Other> found = new ArrayList<>(vitals.players());
			found.addAll(seat.others());
			return found;
		}

		@Override
		public List<Seen> threats() {
			return vitals.threats(body.position());
		}

		@Override
		public boolean noBlockCollision(AABB box) {
			dev.benchclient.sim.Box area = new dev.benchclient.sim.Box(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
			java.util.List<dev.benchclient.sim.Box> near = new ArrayList<>();
			client.physics.collisions(area, near);
			return near.stream().noneMatch(area::intersects);
		}
	}

	private final class SimHands implements Hands {
		@Override
		public void startDestroyBlock(BlockPos at, Direction face) {
			BlockPos pos = at.immutable();
			started = pos;
			if (destroying != null && !destroying.equals(pos)) abort();
			BlockState state = client.getBlockState(pos);
			int slot = inventory.getSelectedSlot();
			float speed = body.destroyProgress(state, pos);
			boolean instant = speed >= 1 && mining.start(tick, speed);
			boolean ground = player.onGround;
			int number = ++sequence;
			up.send(tick, () -> serverStart(pos, slot, ground, number));
			if (instant) {
				destroying = null;
				predict(pos, Blocks.AIR.defaultBlockState(), number);
				return;
			}
			if (speed < 1) mining.start(tick, speed);
			destroying = pos;
		}

		@Override
		public void continueDestroyBlock(BlockPos at, Direction face) {
			BlockPos pos = at.immutable();
			// Como el juego: la espera se descuenta antes de mirar si es el mismo bloque.
			float speed = destroying != null && destroying.equals(pos) ? body.destroyProgress(client.getBlockState(pos), pos) : 0;
			if (destroying != null && destroying.equals(pos)) {
				if (mining.advance(tick, speed)) {
					destroying = null;
					boolean ground = player.onGround;
					int number = ++sequence;
					up.send(tick, () -> serverStop(pos, ground, number));
					predict(pos, Blocks.AIR.defaultBlockState(), number);
				}
			} else if (!client.getBlockState(pos).isAir()) {
				mining.advance(tick, 0);
				startDestroyBlock(pos, face);
			}
		}

		@Override
		public void stopDestroyBlock() {
			if (destroying != null) abort();
			destroying = null;
		}

		private void abort() {
			up.send(tick, () -> serverBreaking = null);
		}

		@Override
		public void useItemOn(Body who, InteractionHand hand, BlockHitResult hit) {
			carry();
			BlockPos against = hit.getBlockPos().immutable();
			if (vitals.use(against, client.getBlockState(against), sequence + 1)) {
				sequence++;
				return;
			}
			if (seat.use(against)) return;
			int slot = inventory.getSelectedSlot();
			ItemStack held = inventory.getItem(slot);
			if (!(held.getItem() instanceof BlockItem item)) throw missing("usar " + id(held));
			BlockPos pos = against.relative(hit.getDirection()).immutable();
			BlockState placed = item.getBlock().defaultBlockState();
			if (Placement.check(true, client.getBlockState(against), false, client.getBlockState(pos), pos.getX(), pos.getY(), pos.getZ(),
				player.x, player.y + EYE, player.z, RANGE, vitals.bodies(player.x, player.y, player.z, true, seat.others())) != Placement.Result.PLACED) return;
			int number = ++sequence;
			predict(pos, placed, number);
			held.shrink(1);
			up.send(tick, () -> {
				if (Placement.check(true, server.getBlockState(against), false, server.getBlockState(pos), pos.getX(), pos.getY(), pos.getZ(),
					serverX, serverY + EYE, serverZ, RANGE + Placement.SERVER_MARGIN, vitals.bodies(serverX, serverY, serverZ, false, seat.others()))
					== Placement.Result.PLACED) {
					change(pos, placed);
					seat.held().getItem(slot).shrink(1);
					counts.merge("puestos", 1, Integer::sum);
				} else {
					counts.merge("puestas rechazadas", 1, Integer::sum);
					// El servidor no lo gastó y el cliente sí lo descontó.
					seat.resend(slot);
				}
				answer(pos, number);
			});
		}

		@Override
		public void useItem(Body who, InteractionHand hand) {
			carry();
			vitals.useItem();
		}

		@Override
		public void releaseUsingItem(Body who) {
			vitals.release();
		}

		@Override
		public void handleContainerInput(int window, int slot, int button, ContainerInput input, Body who) {
			seat.client.handleContainerInput(window, slot, button, input);
		}

		@Override
		public void sendCarriedItem() {
			carry();
		}

		@Override
		public void setDestroying(boolean value) {
		}

		@Override
		public void setDestroyDelay(int ticks) {
			if (ticks == 0) mining.release();
		}

		@Override
		public boolean isDestroying() {
			return destroying != null;
		}
	}

	/** El servidor recibe «empiezo a romper»: si cae de un golpe con lo que él ve, cae; si no, se apunta. */
	private void serverStart(BlockPos pos, int slot, boolean ground, int number) {
		BlockState state = server.getBlockState(pos);
		BlockState ore = veins.hidden(pos);
		if (ore != null && state.is(Blocks.STONE)) {
			change(pos, ore);
			state = ore;
		}
		serverBreaking = null;
		if (!state.isAir()) {
			float speed = progress(seat.held().getItem(serverSlot), state, pos, ground, vitals.serverHaste(), serverEfficiency);
			if (speed >= 1) {
				serverBreak(pos, serverSlot);
			} else {
				serverBreaking = pos;
				serverStarted = tick;
			}
		}
		answer(pos, number);
	}

	private void serverStop(BlockPos pos, boolean ground, int number) {
		BlockState state = server.getBlockState(pos);
		// Como el juego: cuenta la velocidad de ahora, no la de cuando empezó.
		float speed = state.isAir() ? 0 : progress(seat.held().getItem(serverSlot), state, pos, ground, vitals.serverHaste(), serverEfficiency);
		if (pos.equals(serverBreaking) && speed * (tick - serverStarted + 1) >= 0.7F) serverBreak(pos, serverSlot);
		else if (!state.isAir()) counts.merge("rechazos", 1, Integer::sum);
		serverBreaking = null;
		answer(pos, number);
	}

	/** La confirmación: el cliente se queda con lo que el servidor tenga en esa casilla. */
	void answer(BlockPos pos, int number) {
		BlockState real = server.getBlockState(pos);
		down.send(tick, () -> {
			// Una acción posterior sobre la misma casilla sigue pendiente.
			if (predicted.getOrDefault(pos, 0) > number) return;
			if (predicted.remove(pos) != null && !real.isAir()) counts.merge("devueltos", 1, Integer::sum);
			client.set(pos, real);
		});
	}
}
