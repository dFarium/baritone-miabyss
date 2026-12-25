package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class WorkerFileTest {
	@Test
	void reads() {
		WorkerFile file = WorkerFile.parse("\uFEFF{\"orchestrator\": \"127.0.0.1:5280\", \"token\": \"ABC123\"}");
		assertEquals("127.0.0.1:5280", file.orchestrator());
		assertEquals("ABC123", file.token());
		assertFalse(file.toString().contains("ABC123"));
	}

	@Test
	void errorsNeverRepeatTheToken() {
		for (String text : new String[] {
			"{\"orchestrator\": \"127.0.0.1:5280\", \"token\": \"SECRETO", "SECRETO", "[\"SECRETO\"]",
			"{\"orchestrator\": \"10.0.0.1:5280\", \"token\": \"SECRETO\"}",
			"{\"orchestrator\": \"SECRETO\", \"token\": \"x\"}",
			"{\"orchestrator\": \"127.0.0.1:5280\", \"token\": \"SECRETO con espacio\"}",
			"{\"token\": \"SECRETO\"}"}) {
			Exception error = assertThrows(IllegalArgumentException.class, () -> WorkerFile.parse(text), text);
			assertFalse(error.getMessage().contains("SECRETO"), error.getMessage());
		}
	}
}
