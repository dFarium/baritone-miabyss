package dev.benchclient;

import dev.benchclient.core.Params;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Lo que los controladores ven y hacen del juego: {@link LiveGame} lo cumple con el cliente real y {@code SimGame} con
 * el simulador. Los nombres repiten los del juego para que el código se lea igual.
 */
interface Game {
	/** El jugador, o null fuera del mundo. */
	Body player();

	World level();

	/** Romper, poner, usar y pulsar; null fuera del mundo. */
	Hands gameMode();

	Keys options();

	Route route();

	/** El único reloj que se mira desde un controlador. */
	long nanoTime();

	long millis();

	/** Dirección del servidor al que se está conectado, o null. */
	String serverAddress();

	/** Cierra la pantalla de muerte, si está abierta. */
	void closeDeathScreen();

	/** El último atacante apuntado, o −1; se olvida al leerlo. */
	int takeHurtBy();

	/** De qué murió desde la última consulta, o null. */
	/** Los valores de comportamiento de este worker. */
	Params params();

	String died();

	void forgetDeath();

	/** Mientras es true, las pulsaciones del ratón no cortan lo que se está usando. */
	void holdingUse(boolean holding);

	/** Coloca en la rejilla abierta la receta que da `block`; false si el libro no la tiene. */
	boolean placeRecipe(String block, int ingredients);

	interface Body {
		double getX();

		double getY();

		double getZ();

		int getBlockX();

		int getBlockY();

		int getBlockZ();

		Vec3 position();

		BlockPos blockPosition();

		Vec3 getEyePosition();

		double getEyeY();

		boolean onGround();

		float getYRot();

		void setYRot(float yaw);

		float getXRot();

		void setXRot(float pitch);

		Vec3 getDeltaMovement();

		Inventory getInventory();

		AbstractContainerMenu containerMenu();

		InventoryMenu inventoryMenu();

		/** El número de ventana del inventario propio. */
		int inventoryId();

		void closeContainer();

		float getHealth();

		float getMaxHealth();

		FoodData getFoodData();

		MobEffectInstance getEffect(Holder<MobEffect> effect);

		double blockInteractionRange();

		boolean isUsingItem();

		boolean isDeadOrDying();

		void respawn();

		int getId();

		UUID getUUID();

		String name();

		void swing(InteractionHand hand, SwingAnimation animation, boolean fromServer);

		double distanceToSqr(Vec3 point);

		double distanceToSqr(Drop drop);

		float distanceTo(Drop drop);

		/** Cuánto avanza por tick la rotura de ese bloque con lo que se lleva en la mano. */
		float destroyProgress(BlockState state, BlockPos pos);

		/** El rayo del juego desde `from` hasta `to`, sin fluidos. */
		BlockHitResult clip(Vec3 from, Vec3 to, ClipContext.Block shape);
	}

	interface World {
		BlockState getBlockState(BlockPos pos);

		FluidState getFluidState(BlockPos pos);

		boolean hasChunkAt(BlockPos pos);

		/** Para las consultas de forma, que piden el lector de bloques del juego. */
		BlockGetter blocks();

		List<Drop> drops(AABB zone);

		/** El objeto con ese identificador, o null. */
		Drop drop(int id);

		boolean hasEntity(int id);

		boolean isPlayer(int id);

		/** Los demás jugadores a la vista. */
		List<Other> players();

		/** Lo que no es jugador y podría amenazar. */
		List<Seen> threats();

		boolean noBlockCollision(AABB box);
	}

	/** Un objeto en el suelo o cayendo. */
	interface Drop {
		int getId();

		double getX();

		double getY();

		double getZ();

		int getBlockX();

		int getBlockZ();

		Vec3 position();

		BlockPos blockPosition();

		boolean onGround();

		boolean isAlive();

		int tickCount();

		ItemStack getItem();
	}

	record Other(Vec3 position, boolean isSpectator) {
	}

	/**
	 * Un bicho a la vista: un `item_display` con modelo (`model`) o un enemigo del juego (`model` null).
	 */
	record Seen(String model, String type, int vehicle, Vec3 position, double height, float distance) {
	}

	interface Hands {
		void startDestroyBlock(BlockPos pos, Direction face);

		void continueDestroyBlock(BlockPos pos, Direction face);

		void stopDestroyBlock();

		void useItemOn(Body player, InteractionHand hand, BlockHitResult hit);

		void useItem(Body player, InteractionHand hand);

		void releaseUsingItem(Body player);

		void handleContainerInput(int window, int slot, int button, ContainerInput input, Body player);

		/** Manda al servidor la casilla de la barra elegida. */
		void sendCarriedItem();

		void setDestroying(boolean destroying);

		void setDestroyDelay(int ticks);

		boolean isDestroying();
	}

	interface Key {
		void setDown(boolean down);

		boolean isDown();
	}

	record Keys(Key keyUp, Key keyDown, Key keyLeft, Key keyRight, Key keySprint, Key keyJump, Key keyShift) {
	}

	/** Quién busca y recorre los caminos largos. */
	interface Route {
		/** Empieza a ir a la casilla, sin romper ni colocar; `maxFall` null es la caída normal. */
		void go(BlockPos goal, Integer maxFall);

		/** Un tick de camino, para quien mueva al jugador con las teclas. */
		void follow();

		/** Sigue habiendo objetivo o ruta. */
		boolean active();

		/** Ya no está en ruta y devolvió el mando de las teclas. */
		boolean idle();

		void cancel();

		/** Hay una ruta en marcha. */
		boolean pathing();

		/** La ruta calculada: cambia de identidad con cada cálculo; null sin ninguna. */
		Object path();

		List<BlockPos> positions(Object path);

		/** Quién hace el camino, para los registros. */
		default String name() {
			return "baritone";
		}

		/** Lo que este buscador puede añadir al resultado de un viaje. */
		default void describe(com.google.gson.JsonObject line) {
		}
	}
}
