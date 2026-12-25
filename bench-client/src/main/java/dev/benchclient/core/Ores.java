package dev.benchclient.core;

import java.util.HashSet;
import java.util.Set;

/** Qué se saca de las paredes (docs/11-paredes.md) y qué puede caer dentro de un hueco. La única lista. */
public final class Ores {
	private static final Set<String> ORES = ores();
	private static final Set<String> LOOSE = Set.of("minecraft:gravel", "minecraft:sand", "minecraft:red_sand");

	private Ores() {}

	public static boolean ore(String name) {
		return ORES.contains(name);
	}

	/** Cae por su peso. */
	public static boolean loose(String name) {
		return LOOSE.contains(name);
	}

	private static Set<String> ores() {
		Set<String> names = new HashSet<>();
		for (String metal : new String[] {"coal", "iron", "copper", "gold", "redstone", "emerald", "lapis", "diamond"}) {
			names.add("minecraft:" + metal + "_ore");
			names.add("minecraft:deepslate_" + metal + "_ore");
		}
		for (String other : new String[] {"nether_gold_ore", "nether_quartz_ore", "ancient_debris", "raw_iron_block",
			"raw_copper_block", "raw_gold_block"}) {
			names.add("minecraft:" + other);
		}
		return Set.copyOf(names);
	}
}
