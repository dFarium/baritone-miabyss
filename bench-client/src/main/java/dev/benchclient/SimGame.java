package dev.benchclient;

import dev.benchclient.core.Ores;
import dev.benchclient.sim.Box;
import dev.benchclient.sim.DelayLine;
import dev.benchclient.sim.Item;
import dev.benchclient.sim.Items;
import dev.benchclient.sim.Mining;
import dev.benchclient.sim.Player;
import dev.benchclient.sim.SprintEcho;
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
import net.minecraft.world.effect.MobEffects;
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
 * eco de correr. Contenedores, comida y bichos no están: piden algo de eso y falla diciéndolo.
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
	private final SimRoute route;
	private final Body body = new SimBody();
	private final World world = new SimView();
	private final Hands hands = new SimHands();
	private final Inventory inventory = new Inventory(null, new EntityEquipment());
	private final Veins veins;
	private final long seed;

	private long tick;
	private float yaw, pitch;
	private int haste;
	private final Mining mining = new Mining();
	private BlockPos destroying;
	private int serverSlot;

	/** Ida: lo que el cliente manda. Vuelta: lo que el servidor contesta. */
	private final DelayLine<Runnable> up;
	private final DelayLine<Runnable> down;
	/** Casillas con un cambio del cliente sin confirmar, y el número de la última acción. */
	private final java.util.Map<BlockPos, Integer> predicted = new java.util.HashMap<>();
	private int sequence;
	/** El bloque que se empezó a romper en este tick. */
	private BlockPos started;
	private final SprintEcho echo;

	/** Los objetos del servidor y lo que el cliente ve de ellos. */
	private final Items items;
	private final Map<Integer, SimDrop> drops = new LinkedHashMap<>();
	/** Rotura de varios ticks que el servidor está contando. */
	private BlockPos serverBreaking;
	private long serverStarted;
	private float serverSpeed;
	private double serverX, serverY, serverZ;
	private boolean serverGround = true;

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
		int half = roundTrip / 2;
		up = new DelayLine<>(half);
		down = new DelayLine<>(roundTrip + 1 - half);
		echo = new SprintEcho(roundTrip);
		player = new Player(client.physics);
		items = shared.items;
		route = new SimRoute(this);
	}

	void place(double x, double y, double z, double vx, double vy, double vz, boolean ground, float yaw, int food, int haste, int slot) {
		player.reset(x, y, z, vx, vy, vz, ground, false, false);
		player.food = food;
		this.yaw = yaw;
		this.haste = haste;
		inventory.setSelectedSlot(slot);
		serverSlot = slot;
		serverX = x;
		serverY = y;
		serverZ = z;
	}

	Inventory inventory() {
		return inventory;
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
		for (SimDrop drop : drops.values()) drop.age++;
		down.deliver(tick, Runnable::run);
		echo.receive(tick, player);
	}

	BlockPos started() {
		return started;
	}

	/** Después del controlador: el jugador se mueve y el servidor hace su tick. */
	void end() {
		move(false);
		// Los objetos que ya había dan su paso; lo que llega ahora del cliente suelta los suyos para el siguiente.
		items.tick(null);
		receive();
		publish();
	}

	/** El jugador se mueve y manda dónde quedó. `routed`: ya lo movió una ruta y no se le aplica la física. */
	void move(boolean routed) {
		if (!routed) player.tick(new dev.benchclient.sim.Keys(keys.up.down, keys.back.down, keys.left.down, keys.right.down, keys.jump.down,
			keys.sprint.down), yaw);
		echo.send(tick, player.sprinting);
		double x = player.x, y = player.y, z = player.z;
		boolean ground = player.onGround;
		up.send(tick, () -> {
			serverX = x;
			serverY = y;
			serverZ = z;
			serverGround = ground;
		});
	}

	/** El servidor atiende lo que le llegó de este jugador y le da lo que alcance. */
	void receive() {
		up.deliver(tick, Runnable::run);
		pickUp();
	}

	/** Un cambio del mundo que no hace este worker (otro worker, grava), ya en el tick del servidor. */
	void external(BlockPos pos, BlockState state) {
		boolean broke = state.isAir() && !server.getBlockState(pos).isAir();
		change(pos, state);
		if (broke) reveal(pos);
	}

	private void change(BlockPos pos, BlockState state) {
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
	private void predict(BlockPos pos, BlockState state, int sequence) {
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
		ItemStack tool = inventory.getItem(slot);
		boolean harvests = !state.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(state);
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
			int taken = item.count - room(item);
			if (taken <= 0) continue;
			item.count -= taken;
			String kind = item.kind;
			down.send(tick, () -> give(kind, taken));
			counts.merge("recogidos", taken, Integer::sum);
		}
		items.all().removeIf(item -> item.count <= 0);
	}

	/** Cuánto de ese montón no cabe en el inventario. */
	private int room(Item item) {
		int left = item.count;
		for (ItemStack stack : inventory.getNonEquipmentItems()) {
			if (stack.isEmpty()) left -= item.max;
			else if (id(stack).equals(item.kind)) left -= stack.getMaxStackSize() - stack.getCount();
			if (left <= 0) return 0;
		}
		return left;
	}

	private void give(String kind, int count) {
		var items = inventory.getNonEquipmentItems();
		for (ItemStack stack : items) {
			if (count <= 0) return;
			if (stack.isEmpty() || !id(stack).equals(kind)) continue;
			int fit = Math.min(count, stack.getMaxStackSize() - stack.getCount());
			stack.grow(fit);
			count -= fit;
		}
		for (int slot = 0; slot < items.size() && count > 0; slot++) {
			if (!items.get(slot).isEmpty()) continue;
			ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(kind)));
			stack.setCount(Math.min(count, stack.getMaxStackSize()));
			count -= stack.getCount();
			inventory.setItem(slot, stack);
		}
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

	private float progress(ItemStack tool, BlockState state, BlockPos pos, boolean ground) {
		float hardness = state.getDestroySpeed(client, pos);
		if (hardness < 0) return 0;
		if (hardness == 0) return 1;
		float speed = tool.getDestroySpeed(state);
		boolean harvests = !state.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(state);
		return Mining.speed(hardness, speed, level(tool, "efficiency"), haste, harvests, ground);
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
		throw missing("la conexión");
	}

	@Override
	public void closeDeathScreen() {
		throw missing("la muerte");
	}

	@Override
	public int takeHurtBy() {
		return -1;
	}

	@Override
	public String died() {
		return null;
	}

	@Override
	public void forgetDeath() {
	}

	@Override
	public void holdingUse(boolean holding) {
		throw missing("comer y beber");
	}

	@Override
	public boolean placeRecipe(String block, int ingredients) {
		throw missing("la mesa de trabajo");
	}

	private static UnsupportedOperationException missing(String what) {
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
			throw missing("contenedores");
		}

		@Override
		public InventoryMenu inventoryMenu() {
			throw missing("contenedores");
		}

		@Override
		public int inventoryId() {
			return 0;
		}

		@Override
		public void closeContainer() {
			throw missing("contenedores");
		}

		@Override
		public float getHealth() {
			return 20;
		}

		@Override
		public float getMaxHealth() {
			return 20;
		}

		@Override
		public FoodData getFoodData() {
			food.setFoodLevel(player.food);
			return food;
		}

		@Override
		public MobEffectInstance getEffect(Holder<MobEffect> effect) {
			return effect.equals(MobEffects.HASTE) && haste > 0 ? new MobEffectInstance(MobEffects.HASTE, 20_000, haste - 1) : null;
		}

		@Override
		public double blockInteractionRange() {
			return RANGE;
		}

		@Override
		public boolean isUsingItem() {
			return false;
		}

		@Override
		public boolean isDeadOrDying() {
			return false;
		}

		@Override
		public void respawn() {
			throw missing("la muerte");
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
			return progress(inventory.getItem(inventory.getSelectedSlot()), state, pos, player.onGround);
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

		/** Los demás workers no se simulan: no hay nadie más a la vista. */
		@Override
		public List<Other> players() {
			return List.of();
		}

		@Override
		public List<Seen> threats() {
			throw missing("mobs");
		}

		@Override
		public boolean noBlockCollision(AABB box) {
			throw missing("lanzar a la lava");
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
			ItemStack held = inventory.getItem(inventory.getSelectedSlot());
			if (!(held.getItem() instanceof BlockItem item)) throw missing("usar " + id(held));
			BlockPos pos = hit.getBlockPos().relative(hit.getDirection()).immutable();
			BlockState placed = item.getBlock().defaultBlockState();
			if (!client.getBlockState(pos).canBeReplaced() || overlaps(pos, player.x, player.y, player.z)) return;
			int number = ++sequence;
			predict(pos, placed, number);
			held.shrink(1);
			up.send(tick, () -> {
				if (server.getBlockState(pos).canBeReplaced() && !overlaps(pos, serverX, serverY, serverZ)) {
					change(pos, placed);
					counts.merge("puestos", 1, Integer::sum);
				} else {
					down.send(tick, () -> give(BuiltInRegistries.ITEM.getKey(item).toString(), 1));
				}
				answer(pos, number);
			});
		}

		private boolean overlaps(BlockPos pos, double x, double y, double z) {
			return x + Player.HALF_WIDTH > pos.getX() && x - Player.HALF_WIDTH < pos.getX() + 1 && y + Player.HEIGHT > pos.getY()
				&& y < pos.getY() + 1 && z + Player.HALF_WIDTH > pos.getZ() && z - Player.HALF_WIDTH < pos.getZ() + 1;
		}

		@Override
		public void useItem(Body who, InteractionHand hand) {
			throw missing("comer y beber");
		}

		@Override
		public void releaseUsingItem(Body who) {
			throw missing("comer y beber");
		}

		@Override
		public void handleContainerInput(int window, int slot, int button, ContainerInput input, Body who) {
			if (window != 0 || input != ContainerInput.SWAP || slot < 9 || slot > 35) throw missing("contenedores");
			ItemStack from = inventory.getItem(slot);
			inventory.setItem(slot, inventory.getItem(button));
			inventory.setItem(button, from);
		}

		@Override
		public void sendCarriedItem() {
			int slot = inventory.getSelectedSlot();
			up.send(tick, () -> serverSlot = slot);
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
			float speed = progress(inventory.getItem(serverSlot), state, pos, ground);
			if (speed >= 1) {
				serverBreak(pos, serverSlot);
			} else {
				serverBreaking = pos;
				serverStarted = tick;
				serverSpeed = speed;
			}
		}
		answer(pos, number);
	}

	private void serverStop(BlockPos pos, boolean ground, int number) {
		if (pos.equals(serverBreaking) && serverSpeed * (tick - serverStarted + 1) >= 0.7F) serverBreak(pos, serverSlot);
		else if (!server.getBlockState(pos).isAir()) counts.merge("rechazos", 1, Integer::sum);
		serverBreaking = null;
		answer(pos, number);
	}

	/** La confirmación: el cliente se queda con lo que el servidor tenga en esa casilla. */
	private void answer(BlockPos pos, int number) {
		BlockState real = server.getBlockState(pos);
		down.send(tick, () -> {
			// Una acción posterior sobre la misma casilla sigue pendiente.
			if (predicted.getOrDefault(pos, 0) > number) return;
			if (predicted.remove(pos) != null && !real.isAir()) counts.merge("devueltos", 1, Integer::sum);
			client.set(pos, real);
		});
	}
}
