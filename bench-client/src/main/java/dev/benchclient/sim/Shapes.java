package dev.benchclient.sim;

/**
 * Las formas de colisión de los estados de bloque que salen en las grabaciones (docs/22). Lo que no esté aquí devuelve
 * null: quien cargue el mundo lo cuenta y lo dice, en vez de tratarlo como un cubo.
 */
public final class Shapes {
	private static final double[][] AIR = {};
	private static final double[][] CUBE = {{0, 0, 0, 1, 1, 1}};
	private static final double PIXEL = 1.0 / 16;

	private Shapes() {}

	public static double[][] of(String state) {
		int open = state.indexOf('[');
		String name = open < 0 ? state : state.substring(0, open);
		return switch (name) {
			case "minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:lava", "minecraft:water" -> AIR;
			case "minecraft:stone", "minecraft:cobblestone", "minecraft:deepslate", "minecraft:cobbled_deepslate",
				"minecraft:crafting_table", "minecraft:coal_ore", "minecraft:iron_ore" -> CUBE;
			case "minecraft:chest" -> chest(property(state, "type"), property(state, "facing"));
			case "minecraft:oak_door" -> door(property(state, "facing"), "true".equals(property(state, "open")), property(state, "hinge"));
			default -> null;
		};
	}

	/** Fluidos: no chocan, pero cambian cómo se mueve todo; el motor no los simula. */
	public static boolean fluid(String state) {
		return state.startsWith("minecraft:lava") || state.startsWith("minecraft:water");
	}

	public static String property(String state, String name) {
		int at = state.indexOf(name + "=");
		if (at < 0) return null;
		int from = at + name.length() + 1;
		int to = from;
		while (to < state.length() && state.charAt(to) != ',' && state.charAt(to) != ']') to++;
		return state.substring(from, to);
	}

	private static double[][] chest(String type, String facing) {
		double[] box = {PIXEL, 0, PIXEL, 1 - PIXEL, 14 * PIXEL, 1 - PIXEL};
		// La mitad de un cofre doble llega hasta el borde por donde está la otra.
		if (!"single".equals(type)) extend(box, "left".equals(type) ? clockwise(facing) : clockwise(clockwise(clockwise(facing))));
		return new double[][] {box};
	}

	private static void extend(double[] box, String side) {
		switch (side) {
			case "north" -> box[2] = 0;
			case "south" -> box[5] = 1;
			case "west" -> box[0] = 0;
			default -> box[3] = 1;
		}
	}

	private static String clockwise(String facing) {
		return switch (facing) {
			case "north" -> "east";
			case "east" -> "south";
			case "south" -> "west";
			default -> "north";
		};
	}

	/** Una hoja de 3 píxeles pegada al lado contrario al que mira; abierta, gira un cuarto según la bisagra. */
	private static double[][] door(String facing, boolean open, String hinge) {
		String side = !open ? facing : "right".equals(hinge) ? clockwise(clockwise(clockwise(facing))) : clockwise(facing);
		double thick = 3 * PIXEL;
		return new double[][] {switch (side) {
			case "north" -> new double[] {0, 0, 1 - thick, 1, 1, 1};
			case "south" -> new double[] {0, 0, 0, 1, 1, thick};
			case "west" -> new double[] {1 - thick, 0, 0, 1, 1, 1};
			default -> new double[] {0, 0, 0, thick, 1, 1};
		}};
	}
}
