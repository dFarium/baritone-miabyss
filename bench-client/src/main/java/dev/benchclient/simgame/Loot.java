package dev.benchclient.simgame;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/**
 * Lo que suelta un bloque según su tabla de botín del paquete original. Solo entiende las piezas de tablas que usan los
 * bloques de una mina; con cualquier otra falla diciéndolo, en vez de inventar.
 */
public final class Loot {
	public record Drop(String item, int count) {
	}

	private static final Map<String, JsonObject> TABLES = new ConcurrentHashMap<>();

	private Loot() {
	}

	/** `silk` y `fortune`: los niveles del pico. */
	public static List<Drop> of(Block block, boolean silk, int fortune, SplittableRandom random) {
		JsonObject table = TABLES.computeIfAbsent(BuiltInRegistries.BLOCK.getKey(block).getPath(), Loot::read);
		List<Drop> drops = new ArrayList<>();
		if (!table.has("pools")) return drops;
		for (JsonElement pool : table.getAsJsonArray("pools")) {
			JsonObject each = pool.getAsJsonObject();
			if (!conditions(each, silk, fortune, random)) continue;
			for (JsonElement entry : each.getAsJsonArray("entries")) {
				if (entry(entry.getAsJsonObject(), silk, fortune, random, drops)) break;
			}
		}
		return drops;
	}

	private static JsonObject read(String block) {
		var pack = ServerPacksSource.createVanillaPackSource().fullResources();
		var supplier = pack.getResource(PackType.SERVER_DATA, Identifier.withDefaultNamespace("loot_table/blocks/" + block + ".json"));
		if (supplier == null) throw new IllegalStateException("no simulado: tabla de botín de " + block);
		try (var in = new InputStreamReader(supplier.get(), StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(in).getAsJsonObject();
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
	}

	private static boolean entry(JsonObject entry, boolean silk, int fortune, SplittableRandom random, List<Drop> drops) {
		if (!conditions(entry, silk, fortune, random)) return false;
		String type = entry.get("type").getAsString();
		if (type.equals("minecraft:alternatives")) {
			for (JsonElement child : entry.getAsJsonArray("children")) {
				if (entry(child.getAsJsonObject(), silk, fortune, random, drops)) return true;
			}
			return false;
		}
		if (!type.equals("minecraft:item")) throw new IllegalStateException("no simulado: entrada de botín " + type);
		int count = 1;
		for (JsonObject modifier : list(entry, "modifier")) count = apply(modifier, count, fortune, random);
		if (count > 0) drops.add(new Drop(entry.get("name").getAsString(), count));
		return true;
	}

	/** Desde 26.3 un solo elemento viene suelto y varios en lista. */
	private static List<JsonObject> list(JsonObject holder, String key) {
		if (!holder.has(key)) return List.of();
		JsonElement value = holder.get(key);
		List<JsonObject> found = new ArrayList<>();
		if (value.isJsonArray()) value.getAsJsonArray().forEach(each -> found.add(each.getAsJsonObject()));
		else found.add(value.getAsJsonObject());
		return found;
	}

	private static boolean conditions(JsonObject holder, boolean silk, int fortune, SplittableRandom random) {
		if (!holder.has("condition")) return true;
		JsonElement value = holder.get("condition");
		// Un predicado con nombre: de los bloques de una mina solo se usa el de Toque de seda.
		if (value.isJsonPrimitive()) {
			if (!value.getAsString().equals("minecraft:tool/can_silk_touch")) {
				throw new IllegalStateException("no simulado: condición de botín " + value.getAsString());
			}
			return silk;
		}
		JsonObject each = value.getAsJsonObject();
		String kind = each.get("type").getAsString();
		switch (kind) {
			case "minecraft:survives_explosion" -> {
			}
			case "minecraft:table_bonus" -> {
				var chances = each.getAsJsonArray("chances");
				if (random.nextDouble() >= chances.get(Math.min(fortune, chances.size() - 1)).getAsDouble()) return false;
			}
			default -> throw new IllegalStateException("no simulado: condición de botín " + kind);
		}
		return true;
	}

	private static int apply(JsonObject function, int count, int fortune, SplittableRandom random) {
		String kind = function.get("type").getAsString();
		return switch (kind) {
			case "minecraft:explosion_decay" -> count;
			case "minecraft:set_count" -> {
				JsonElement value = function.get("count");
				if (value.isJsonPrimitive()) yield value.getAsInt();
				JsonObject range = value.getAsJsonObject();
				yield random.nextInt(range.get("min").getAsInt(), range.get("max").getAsInt() + 1);
			}
			case "minecraft:apply_bonus" -> {
				String formula = function.get("formula").getAsString();
				if (fortune <= 0) yield count;
				if (formula.equals("minecraft:ore_drops")) yield count * (Math.max(0, random.nextInt(fortune + 2) - 1) + 1);
				if (formula.equals("minecraft:uniform_bonus_count")) {
					int multiplier = function.getAsJsonObject("parameters").get("bonusMultiplier").getAsInt();
					yield count + random.nextInt(multiplier * fortune + 1);
				}
				throw new IllegalStateException("no simulado: fórmula de botín " + formula);
			}
			default -> throw new IllegalStateException("no simulado: función de botín " + kind);
		};
	}

	/** El montón máximo de ese objeto. */
	public static int maxStack(String item) {
		return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(item))).getMaxStackSize();
	}
}
