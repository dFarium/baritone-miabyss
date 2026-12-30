package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.mixin.GameModeAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** El juego de verdad. Cada método hace una sola llamada al cliente, la misma que hacían antes los controladores. */
final class LiveGame implements Game {
	private final Minecraft mc;
	private final Route route;
	/** Se crean al primer uso: al arrancar el mod el juego aún no tiene opciones. */
	private Keys keys;
	/** El jugador, el mundo y el modo de juego cambian al reconectar o morir: se envuelven de nuevo entonces. */
	private LiveBody body;
	private LiveWorld world;
	private LiveHands hands;

	LiveGame(Minecraft mc) {
		// Lo pone el banco (`--rutas=propias`); por defecto, Baritone.
		this(mc, "propias".equals(System.getProperty("bench.rutas")));
	}

	LiveGame(Minecraft mc, boolean ownRoutes) {
		this.mc = mc;
		route = ownRoutes ? new OwnRoute(this) : new LiveRoute(mc);
	}

	private static Key key(KeyMapping mapping) {
		return new Key() {
			@Override
			public void setDown(boolean down) {
				mapping.setDown(down);
			}

			@Override
			public boolean isDown() {
				return mapping.isDown();
			}
		};
	}

	@Override
	public Body player() {
		if (mc.player == null) return null;
		if (body == null || body.player != mc.player) body = new LiveBody(mc.player);
		return body;
	}

	@Override
	public World level() {
		if (mc.level == null) return null;
		if (world == null || world.level != mc.level) world = new LiveWorld(mc.level);
		return world;
	}

	@Override
	public Hands gameMode() {
		if (mc.gameMode == null) return null;
		if (hands == null) hands = new LiveHands();
		return hands;
	}

	@Override
	public Keys options() {
		if (keys == null) {
			keys = new Keys(key(mc.options.keyUp), key(mc.options.keyDown), key(mc.options.keyLeft), key(mc.options.keyRight),
				key(mc.options.keySprint), key(mc.options.keyJump), key(mc.options.keyShift));
		}
		return keys;
	}

	@Override
	public Route route() {
		return route;
	}

	@Override
	public long nanoTime() {
		return System.nanoTime();
	}

	@Override
	public long millis() {
		return System.currentTimeMillis();
	}

	@Override
	public String serverAddress() {
		ServerData current = mc.getCurrentServer();
		return current == null ? null : current.ip;
	}

	@Override
	public void closeDeathScreen() {
		if (mc.gui.screen() instanceof DeathScreen) mc.gui.setScreen(null);
	}

	@Override
	public int takeHurtBy() {
		return BenchClient.takeHurtBy();
	}

	private Params params = fromFile(System.getProperty("bench.parametros"));

	private static Params fromFile(String file) {
		if (file == null) return Params.DEFAULT;
		try {
			return Params.parse(com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(java.nio.file.Path.of(file)))
				.getAsJsonObject(), false);
		} catch (java.io.IOException error) {
			throw new java.io.UncheckedIOException("No se pudieron leer los parámetros", error);
		}
	}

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
		return BenchClient.died;
	}

	@Override
	public void forgetDeath() {
		BenchClient.died = null;
	}

	@Override
	public void holdingUse(boolean holding) {
		BenchClient.holdingUse = holding;
	}

	@Override
	public boolean placeRecipe(String block, int ingredients) {
		var context = SlotDisplayContext.fromLevel(mc.level);
		// El libro solo tiene las recetas que el servidor desbloqueó, y solo esas deja colocar.
		for (var collection : mc.player.getRecipeBook().getCollections()) {
			for (var recipe : collection.getRecipes()) {
				if (recipe.craftingRequirements().map(List::size).orElse(0) != ingredients) continue;
				if (recipe.resultItems(context).stream().noneMatch(item -> item.typeHolder().getRegisteredName().equals(block))) continue;
				mc.gameMode.handlePlaceRecipe(mc.player.containerMenu.containerId, recipe.id(), true);
				return true;
			}
		}
		return false;
	}

	private record LiveDrop(ItemEntity entity) implements Drop {
		@Override
		public int getId() {
			return entity.getId();
		}

		@Override
		public double getX() {
			return entity.getX();
		}

		@Override
		public double getY() {
			return entity.getY();
		}

		@Override
		public double getZ() {
			return entity.getZ();
		}

		@Override
		public int getBlockX() {
			return entity.getBlockX();
		}

		@Override
		public int getBlockZ() {
			return entity.getBlockZ();
		}

		@Override
		public Vec3 position() {
			return entity.position();
		}

		@Override
		public BlockPos blockPosition() {
			return entity.blockPosition();
		}

		@Override
		public boolean onGround() {
			return entity.onGround();
		}

		@Override
		public boolean isAlive() {
			return entity.isAlive();
		}

		@Override
		public int tickCount() {
			return entity.tickCount;
		}

		@Override
		public ItemStack getItem() {
			return entity.getItem();
		}
	}

	private static final class LiveBody implements Body {
		private final LocalPlayer player;

		LiveBody(LocalPlayer player) {
			this.player = player;
		}

		@Override
		public double getX() {
			return player.getX();
		}

		@Override
		public double getY() {
			return player.getY();
		}

		@Override
		public double getZ() {
			return player.getZ();
		}

		@Override
		public int getBlockX() {
			return player.getBlockX();
		}

		@Override
		public int getBlockY() {
			return player.getBlockY();
		}

		@Override
		public int getBlockZ() {
			return player.getBlockZ();
		}

		@Override
		public Vec3 position() {
			return player.position();
		}

		@Override
		public BlockPos blockPosition() {
			return player.blockPosition();
		}

		@Override
		public Vec3 getEyePosition() {
			return player.getEyePosition();
		}

		@Override
		public double getEyeY() {
			return player.getEyeY();
		}

		@Override
		public boolean onGround() {
			return player.onGround();
		}

		@Override
		public float getYRot() {
			return player.getYRot();
		}

		@Override
		public void setYRot(float yaw) {
			player.setYRot(yaw);
		}

		@Override
		public float getXRot() {
			return player.getXRot();
		}

		@Override
		public void setXRot(float pitch) {
			player.setXRot(pitch);
		}

		@Override
		public Vec3 getDeltaMovement() {
			return player.getDeltaMovement();
		}

		@Override
		public Inventory getInventory() {
			return player.getInventory();
		}

		@Override
		public AbstractContainerMenu containerMenu() {
			return player.containerMenu;
		}

		@Override
		public InventoryMenu inventoryMenu() {
			return player.inventoryMenu;
		}

		@Override
		public int inventoryId() {
			return player.inventoryMenu.containerId;
		}

		@Override
		public void closeContainer() {
			player.closeContainer();
		}

		@Override
		public float getHealth() {
			return player.getHealth();
		}

		@Override
		public float getMaxHealth() {
			return player.getMaxHealth();
		}

		@Override
		public FoodData getFoodData() {
			return player.getFoodData();
		}

		@Override
		public MobEffectInstance getEffect(Holder<MobEffect> effect) {
			return player.getEffect(effect);
		}

		@Override
		public double blockInteractionRange() {
			return player.blockInteractionRange();
		}

		@Override
		public boolean isUsingItem() {
			return player.isUsingItem();
		}

		@Override
		public boolean isDeadOrDying() {
			return player.isDeadOrDying();
		}

		@Override
		public void respawn() {
			player.respawn();
		}

		@Override
		public int getId() {
			return player.getId();
		}

		@Override
		public UUID getUUID() {
			return player.getUUID();
		}

		@Override
		public String name() {
			return player.getName().getString();
		}

		@Override
		public void swing(InteractionHand hand, SwingAnimation animation, boolean fromServer) {
			player.swing(hand, animation, fromServer);
		}

		@Override
		public double distanceToSqr(Vec3 point) {
			return player.distanceToSqr(point);
		}

		@Override
		public double distanceToSqr(Drop drop) {
			return player.distanceToSqr(((LiveDrop) drop).entity);
		}

		@Override
		public float distanceTo(Drop drop) {
			return player.distanceTo(((LiveDrop) drop).entity);
		}

		@Override
		public float destroyProgress(BlockState state, BlockPos pos) {
			return state.getDestroyProgress(player, player.level(), pos);
		}

		@Override
		public BlockHitResult clip(Vec3 from, Vec3 to, ClipContext.Block shape) {
			return player.level().clip(new ClipContext(from, to, shape, ClipContext.Fluid.NONE, player));
		}
	}

	private final class LiveWorld implements World {
		private final ClientLevel level;

		LiveWorld(ClientLevel level) {
			this.level = level;
		}

		@Override
		public BlockState getBlockState(BlockPos pos) {
			return level.getBlockState(pos);
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return level.getFluidState(pos);
		}

		@Override
		public boolean hasChunkAt(BlockPos pos) {
			return level.hasChunkAt(pos);
		}

		@Override
		public BlockGetter blocks() {
			return level;
		}

		@Override
		public List<Drop> drops(AABB zone) {
			List<Drop> drops = new ArrayList<>();
			for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, zone)) drops.add(new LiveDrop(entity));
			return drops;
		}

		@Override
		public Drop drop(int id) {
			return level.getEntity(id) instanceof ItemEntity entity ? new LiveDrop(entity) : null;
		}

		@Override
		public boolean hasEntity(int id) {
			return level.getEntity(id) != null;
		}

		@Override
		public boolean isPlayer(int id) {
			return level.getEntity(id) instanceof Player;
		}

		@Override
		public List<Other> players() {
			return level.players().stream().filter(other -> other != mc.player)
				.map(other -> new Other(other.position(), other.isSpectator())).toList();
		}

		@Override
		public List<Seen> threats() {
			List<Seen> seen = new ArrayList<>();
			for (Entity entity : level.entitiesForRendering()) {
				if (entity instanceof Player) continue;
				if (entity instanceof Display.ItemDisplay display) {
					var state = display.itemRenderState();
					if (state == null) continue;
					var model = state.itemStack().get(DataComponents.ITEM_MODEL);
					if (model == null) continue;
					seen.add(new Seen(model.toString(), null, entity.getVehicle() == null ? -1 : entity.getVehicle().getId(),
						entity.position(), 0, mc.player.distanceTo(entity)));
				} else if (entity instanceof Enemy && !(entity instanceof LivingEntity living && living.isDeadOrDying())) {
					seen.add(new Seen(null, entity.getType().toShortString(), -1, entity.position(), entity.getBbHeight(),
						mc.player.distanceTo(entity)));
				}
			}
			return seen;
		}

		@Override
		public boolean noBlockCollision(AABB box) {
			return level.noBlockCollision(null, box);
		}
	}

	private final class LiveHands implements Hands {
		@Override
		public void startDestroyBlock(BlockPos pos, Direction face) {
			mc.gameMode.startDestroyBlock(pos, face);
		}

		@Override
		public void continueDestroyBlock(BlockPos pos, Direction face) {
			mc.gameMode.continueDestroyBlock(pos, face);
		}

		@Override
		public void stopDestroyBlock() {
			mc.gameMode.stopDestroyBlock();
		}

		@Override
		public void useItemOn(Body player, InteractionHand hand, BlockHitResult hit) {
			mc.gameMode.useItemOn(mc.player, hand, hit);
		}

		@Override
		public void useItem(Body player, InteractionHand hand) {
			mc.gameMode.useItem(mc.player, hand);
		}

		@Override
		public void releaseUsingItem(Body player) {
			mc.gameMode.releaseUsingItem(mc.player);
		}

		@Override
		public void handleContainerInput(int window, int slot, int button, ContainerInput input, Body player) {
			mc.gameMode.handleContainerInput(window, slot, button, input, mc.player);
		}

		@Override
		public void sendCarriedItem() {
			access().bench$sendCarriedItem();
		}

		@Override
		public void setDestroying(boolean destroying) {
			access().bench$setDestroying(destroying);
		}

		@Override
		public void setDestroyDelay(int ticks) {
			access().bench$setDestroyDelay(ticks);
		}

		@Override
		public boolean isDestroying() {
			return mc.gameMode.isDestroying();
		}

		private GameModeAccess access() {
			return (GameModeAccess) mc.gameMode;
		}
	}
}
