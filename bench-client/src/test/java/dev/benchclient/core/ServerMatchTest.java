package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ServerMatchTest {
	@Test
	void elPuertoSoloCuentaSiElDestinoLoIndica() {
		assertTrue(ServerMatch.matches(null, null));
		assertTrue(ServerMatch.matches("127.0.0.1", "127.0.0.1:25599"));
		assertTrue(ServerMatch.matches("mina.local", "Mina.Local"));
		assertTrue(ServerMatch.matches("mina.local:25565", "mina.local"));
		assertTrue(ServerMatch.matches("127.0.0.1:25599", "127.0.0.1:25599"));
		assertFalse(ServerMatch.matches("127.0.0.1:25599", "127.0.0.1:25600"));
		assertFalse(ServerMatch.matches("mina.local", "127.0.0.1:25565"));
		assertFalse(ServerMatch.matches("mina.local", null));
	}
}
