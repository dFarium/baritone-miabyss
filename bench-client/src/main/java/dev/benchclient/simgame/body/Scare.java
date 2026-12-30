package dev.benchclient.simgame.body;

import java.util.ArrayList;
import java.util.List;

/**
 * Amenazas puestas a mano para probar la retirada: aparecen en un sitio entre dos ticks, sin moverse ni pensar. Los
 * mobs no se modelan. Es lo que ve el cliente: una pieza `item_display` con modelo, o un golpe.
 */
public final class Scare {
	/** Como `Game.Seen`, sin la distancia, que depende de quién mira. */
	public record Piece(String model, String type, double x, double y, double z, double height) {
	}

	/** Un golpe de una entidad. */
	public record Blow(long tick, int attacker, float damage) {
	}

	private record Span(long from, long until, Piece piece) {
	}

	private final List<Span> spans = new ArrayList<>();
	private final List<Blow> blows = new ArrayList<>();

	public void show(long from, long until, String mob, double x, double y, double z) {
		spans.add(new Span(from, until, new Piece("modelengine:" + mob + "/body", "minecraft:item_display", x, y, z, 1)));
	}

	public void hit(long tick, int attacker, float damage) {
		blows.add(new Blow(tick, attacker, damage));
	}

	public List<Piece> at(long tick) {
		return spans.stream().filter(s -> tick >= s.from && tick < s.until).map(Span::piece).toList();
	}

	public List<Blow> blows(long tick) {
		return blows.stream().filter(b -> b.tick == tick).toList();
	}
}
