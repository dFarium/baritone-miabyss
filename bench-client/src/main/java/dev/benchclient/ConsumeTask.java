package dev.benchclient;

import dev.benchclient.core.Params;
import dev.benchclient.core.Decisions;
import com.google.gson.JsonObject;
import dev.benchclient.core.Supplies;
import dev.benchclient.core.Task;
import dev.benchclient.core.Trace;
import dev.benchclient.core.Worker;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.consume_effects.RemoveStatusEffectsConsumeEffect;

/** Beber la poción de prisa y comer, con el jugador quieto. Las reglas están en `Supplies`. */
final class ConsumeTask implements Task {
	/** Tras traer el objeto a la barra, lo que se espera antes de usarlo. */
	private final int SWAP_TICKS;
	/** Los identificadores de Geary de las pociones que sirven, además de las que muestran el efecto. */
	private static final Set<String> PREFABS = Arrays.stream(System.getProperty("bench.pociones", Supplies.PREFAB).split(","))
		.map(String::strip).filter(id -> !id.isEmpty()).collect(Collectors.toUnmodifiableSet());

	private final Game mc;
	private final Supplier<Supplies.Status> status;
	/** Avisos al usuario. */
	private final Consumer<String> alert;
	/** Hay cofres o se ha llevado alguno encima: sin eso no se hace ni se avisa nada. */
	private final boolean[] active = new boolean[Supplies.Kind.values().length];
	private final long[] retryAt = new long[Supplies.Kind.values().length];
	private final Supplies.Once[] notices = {new Supplies.Once(), new Supplies.Once()};
	private long ticks;
	/** Lo que toca consumir o se está consumiendo, o null. */
	private Supplies.Kind kind;
	private boolean starving;
	/** Ticks desde que empezó; 0 sin empezar. */
	private int elapsed;
	private boolean using;
	private int held;
	private int foodBefore;
	private int hasteBefore;
	/** La casilla que había en la mano, o −1. */
	private int previous = -1;
	private JsonObject note;

	ConsumeTask(Game mc, Supplier<Supplies.Status> status, Consumer<String> alert) {
		Params params = mc.params();
		SWAP_TICKS = params.integer("ConsumeTask.SWAP_TICKS");
		this.mc = mc;
		this.status = status;
		this.alert = alert;
	}

	/** Si hay cofres de este tipo en el depósito; sin ellos sigue contando lo que se lleve encima. */
	void stocked(Supplies.Kind kind, boolean chests) {
		active[kind.ordinal()] = chests;
	}

	boolean active() {
		return active[0] || active[1];
	}

	/** Lo que hay que anotar en el tick, una sola vez. */
	JsonObject takeNote() {
		JsonObject taken = note;
		note = null;
		return taken;
	}

	String activity() {
		return starving ? "sin-comida" : kind == Supplies.Kind.FOOD ? "come" : "bebe";
	}

	@Override
	public Priority priority() {
		return kind == Supplies.Kind.POTION ? Priority.POTIONS : Priority.HEALTH;
	}

	@Override
	public boolean wants() {
		if (elapsed > 0) return true;
		kind = null;
		starving = false;
		if (!mc.player().onGround()) return false;
		for (Supplies.Kind each : Supplies.Kind.values()) if (!active[each.ordinal()] && count(mc.player(), each) > 0) active[each.ordinal()] = true;
		if (!active()) return false;
		Supplies.Status now = status.get();
		// La comida manda sobre la poción.
		if (active[Supplies.Kind.FOOD.ordinal()]) {
			boolean has = count(mc.player(), Supplies.Kind.FOOD) > 0;
			boolean hungry = Supplies.wantsFood(now);
			// Solo vuelve a avisar tras haber tenido: un trayecto no cuenta.
			if (has || hungry) warn(Supplies.Kind.FOOD, !has, "Sin comida: se sigue trabajando");
			if (has && hungry && ticks >= retryAt[Supplies.Kind.FOOD.ordinal()]) kind = Supplies.Kind.FOOD;
			starving = !has && Supplies.starving(now);
		}
		if (kind == null && !starving && active[Supplies.Kind.POTION.ordinal()] && ticks >= retryAt[Supplies.Kind.POTION.ordinal()]
			&& Supplies.wantsPotion(now)) {
			boolean has = count(mc.player(), Supplies.Kind.POTION) > 0;
			warn(Supplies.Kind.POTION, !has, "Sin pociones: se sigue sin prisa");
			if (has) kind = Supplies.Kind.POTION;
		}
		if (Decisions.on()) note(now);
		return kind != null || starving;
	}

	/** Para la grabación: comer va antes que beber. */
	private void note(Supplies.Status now) {
		Decisions.Builder decision = Decisions.of("consumir", "comida-antes-que-pocion@1").en("situacion", now.situation())
			.en("comida", now.food()).en("herido", now.hurt()).en("haste", now.hasteTicks()).en("viajePendiente", now.tripPending())
			.en("sinComidaGrave", starving);
		for (Supplies.Kind each : List.of(Supplies.Kind.FOOD, Supplies.Kind.POTION)) {
			int held = count(mc.player(), each);
			Decisions.Candidate candidate = decision.candidate().id("que", each).with("llevadas", held)
				.score(each == Supplies.Kind.FOOD ? 0 : 1);
			if (each == kind) decision.chose(candidate);
			else if (!active[each.ordinal()]) candidate.discard("sin suministro");
			else if (held == 0) candidate.discard("no quedan");
			else if (ticks < retryAt[each.ordinal()]) candidate.discard("reintento pendiente");
			else candidate.discard("no hace falta");
		}
		if (kind == null) decision.none(starving ? "hambre sin comida" : "no hace falta");
		decision.commit();
	}

	private void warn(Supplies.Kind about, boolean missing, String text) {
		if (!notices[about.ordinal()].report(missing)) return;
		BenchClient.LOGGER.warn(text);
		alert.accept(about == Supplies.Kind.POTION ? "no_potions" : "no_food");
		note = new JsonObject();
		note.addProperty("missing", about.name().toLowerCase(java.util.Locale.ROOT));
	}

	@Override
	public boolean canYield() {
		return elapsed == 0;
	}

	@Override
	public Worker.State state() {
		return starving ? Worker.State.WAITING_FOR_OPERATOR : Worker.State.MINING;
	}

	@Override
	public void observe() {
		ticks++;
	}

	@Override
	public void take() {
		Walker.stop(mc);
	}

	@Override
	public void tick() {
		Walker.stop(mc);
		Trace.state(kind == null ? Trace.Do.ESPERA_OTRO : kind == Supplies.Kind.FOOD ? Trace.Do.COME : Trace.Do.BEBE);
		if (kind == null) return;
		Game.Body player = mc.player();
		Inventory inventory = player.getInventory();
		elapsed++;
		if (elapsed > Supplies.TIMEOUT_TICKS) {
			give("agotó el tiempo");
			return;
		}
		if (using) {
			if (!player.isUsingItem() && count(player, kind) < held && (kind == Supplies.Kind.POTION ? hasteTicks(player) > hasteBefore
				: player.getFoodData().getFoodLevel() > foodBefore)) {
				note = new JsonObject();
				note.addProperty(kind == Supplies.Kind.POTION ? "drank" : "ate", 1);
				finish();
			}
			return;
		}
		int slot = find(inventory, matches(kind));
		if (slot < 0) {
			give("ya no está en el inventario");
		} else if (!Inventory.isHotbarSlot(slot)) {
			if (elapsed % SWAP_TICKS != 1) return;
			// Un clic: se intercambia con una casilla de la barra que no tenga herramienta.
			int free = WallRepair.spare(inventory);
			if (free < 0) give("sin casilla libre en la barra");
			else mc.gameMode().handleContainerInput(player.inventoryId(), slot, free, ContainerInput.SWAP, player);
		} else if (inventory.getSelectedSlot() != slot) {
			if (previous < 0) previous = inventory.getSelectedSlot();
			inventory.setSelectedSlot(slot);
		} else if (player.onGround()) {
			held = count(player, kind);
			foodBefore = player.getFoodData().getFoodLevel();
			hasteBefore = hasteTicks(player);
			mc.holdingUse(true);
			using = true;
			mc.gameMode().useItem(player, InteractionHand.MAIN_HAND);
		}
	}

	/** Se anota, no se reintenta en un rato y se sigue trabajando. */
	private void give(String why) {
		BenchClient.LOGGER.warn("No se pudo {}: {}", kind == Supplies.Kind.FOOD ? "comer" : "beber", why);
		note = new JsonObject();
		note.addProperty("consumeFailed", why);
		retryAt[kind.ordinal()] = ticks + Supplies.RETRY_TICKS;
		finish();
	}

	/** Suelta el objeto y deja en la mano lo que había. */
	private void finish() {
		mc.holdingUse(false);
		if (mc.player().isUsingItem()) mc.gameMode().releaseUsingItem(mc.player());
		if (previous >= 0) mc.player().getInventory().setSelectedSlot(previous);
		previous = -1;
		using = false;
		elapsed = 0;
		kind = null;
	}

	@Override
	public void release() {
		if (elapsed > 0) finish();
		starving = false;
	}

	/** Ticks que le quedan a la prisa de nivel suficiente; 0 sin ella. */
	static int hasteTicks(Game.Body player) {
		var effect = player.getEffect(MobEffects.HASTE);
		if (effect == null || effect.getAmplifier() + 1 < Supplies.HASTE_LEVEL) return 0;
		return effect.isInfiniteDuration() ? Integer.MAX_VALUE : effect.getDuration();
	}

	static Predicate<ItemStack> matches(Supplies.Kind kind) {
		return kind == Supplies.Kind.POTION ? ConsumeTask::potion : ConsumeTask::food;
	}

	/** Unidades en el inventario. */
	static int count(Game.Body player, Supplies.Kind kind) {
		return player.getInventory().getNonEquipmentItems().stream().filter(matches(kind)).mapToInt(ItemStack::getCount).sum();
	}

	/** Primero la de la barra. */
	private static int find(Inventory inventory, Predicate<ItemStack> wanted) {
		var items = inventory.getNonEquipmentItems();
		for (int slot = 0; slot < items.size(); slot++) if (wanted.test(items.get(slot))) return slot;
		return -1;
	}

	static boolean potion(ItemStack item) {
		if (item.isEmpty()) return false;
		var data = item.get(DataComponents.CUSTOM_DATA);
		if (data != null && Supplies.prefab(plain(data.copyTag()), PREFABS)) return true;
		var contents = item.get(DataComponents.POTION_CONTENTS);
		// Sin `CONSUMABLE` es arrojadiza: no se bebe.
		if (contents == null || !item.has(DataComponents.CONSUMABLE)) return false;
		for (var effect : contents.getAllEffects()) {
			if (effect.getEffect().equals(MobEffects.HASTE) && effect.getAmplifier() + 1 >= Supplies.HASTE_LEVEL) return true;
		}
		return false;
	}

	/** Alimenta sin efectos malos: nada de carne podrida, ojo de araña, fruta que teletransporta ni estofados a ciegas. */
	static boolean food(ItemStack item) {
		if (!item.has(DataComponents.FOOD) || item.has(DataComponents.SUSPICIOUS_STEW_EFFECTS)) return false;
		Consumable consumable = item.get(DataComponents.CONSUMABLE);
		return consumable != null && consumable.onConsumeEffects().stream().allMatch(effect -> effect instanceof RemoveStatusEffectsConsumeEffect
			|| effect instanceof ApplyStatusEffectsConsumeEffect apply
			&& apply.effects().stream().allMatch(e -> e.getEffect().value().getCategory() != MobEffectCategory.HARMFUL));
	}

	/** El NBT como mapas, listas, textos y bytes, que es lo que entiende `Supplies`. */
	private static Object plain(Tag tag) {
		return switch (tag) {
			case CompoundTag compound -> {
				Map<String, Object> map = new LinkedHashMap<>();
				for (String name : compound.keySet()) map.put(name, plain(compound.get(name)));
				yield map;
			}
			case ListTag list -> {
				List<Object> items = new ArrayList<>();
				for (Tag item : list) items.add(plain(item));
				yield items;
			}
			case StringTag text -> text.value();
			case ByteArrayTag bytes -> bytes.getAsByteArray();
			default -> "";
		};
	}
}
