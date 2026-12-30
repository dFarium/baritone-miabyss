package dev.benchclient.sim.tool;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** `./gradlew simValida -Pcorrida=<carpeta> [-Pworker=W1]`: tablas del motor contra la grabación (docs/22). */
public final class Validate {
	private Validate() {}

	public static void main(String[] args) {
		Path run = Path.of(args[0]);
		String only = args.length > 1 ? args[1] : null;
		PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
		List<String> workers;
		try (var files = Files.list(run)) {
			workers = files.map(file -> file.getFileName().toString())
				.filter(name -> name.matches("grabacion-W\\d+\\.jsonl\\.gz"))
				.map(name -> name.substring("grabacion-".length(), name.indexOf('.')))
				.filter(name -> only == null || name.equals(only))
				.sorted().toList();
		} catch (IOException error) {
			throw new UncheckedIOException(error);
		}
		Movement last = null;
		for (String worker : workers) {
			var lines = Recorded.lines(run.resolve("grabacion-" + worker + ".jsonl.gz"));
			last = new Movement(lines);
			out.print(last.report(worker));
			out.print(Breaks.report(worker, lines));
		}
		Path server = run.resolve("grabacion-servidor.jsonl.gz");
		if (Files.exists(server)) out.print(Drops.report(Recorded.lines(server), only));
		if (last != null) out.print(Speed.report(last));
	}
}
