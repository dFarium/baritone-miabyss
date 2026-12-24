package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** El núcleo no depende de Minecraft (especificación §21). */
class PureTest {
	@Test
	void elNucleoNoImportaMinecraft() throws IOException {
		try (Stream<Path> files = Files.list(Path.of("src/main/java/dev/benchclient/core"))) {
			List<Path> sources = files.toList();
			assertFalse(sources.isEmpty());
			for (Path source : sources) assertFalse(Files.readString(source).contains("net.minecraft"), source.toString());
		}
	}
}
