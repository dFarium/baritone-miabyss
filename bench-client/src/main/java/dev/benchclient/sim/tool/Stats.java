package dev.benchclient.sim.tool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Media, p95 y máximo de una serie, y cuántos pasan de la meta. */
final class Stats {
	private final List<Double> values = new ArrayList<>();

	void add(double value) {
		values.add(value);
	}

	String row(String name, double goal) {
		if (values.isEmpty()) return "| " + name + " | 0 | - | - | - | - |";
		List<Double> sorted = new ArrayList<>(values);
		Collections.sort(sorted);
		double sum = 0;
		int over = 0;
		for (double value : sorted) {
			sum += value;
			if (value > goal) over++;
		}
		return String.format(Locale.ROOT, "| %s | %d | %.5f | %.5f | %.4f | %d (%.2f %%) |", name, sorted.size(), sum / sorted.size(),
			sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1), sorted.get(sorted.size() - 1), over, 100.0 * over / sorted.size());
	}
}
