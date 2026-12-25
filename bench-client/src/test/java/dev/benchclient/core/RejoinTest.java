package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.benchclient.core.Rejoin.State;
import org.junit.jupiter.api.Test;

class RejoinTest {
	private static final String LOST = "disconnect.timeout";

	@Test
	void doublesUpToTheMaximum() {
		Rejoin rejoin = new Rejoin();
		rejoin.joined(0);
		long now = 1_000;
		for (long expected : new long[] {30, 60, 120, 240, 300, 300}) {
			rejoin.disconnected(LOST, "", now);
			assertEquals(expected, rejoin.secondsLeft(now));
			assertFalse(rejoin.due(now + expected * 1000 - 1));
			now += expected * 1000;
			assertTrue(rejoin.due(now));
			assertFalse(rejoin.due(now));
		}
	}

	@Test
	void fiveMinutesInsideResetTheDelay() {
		Rejoin rejoin = new Rejoin();
		rejoin.joined(0);
		rejoin.disconnected(LOST, "", 0);
		rejoin.due(30_000);
		rejoin.joined(30_000);
		rejoin.disconnected(LOST, "", 30_000 + Rejoin.STABLE - 1);
		assertEquals(60, rejoin.secondsLeft(30_000 + Rejoin.STABLE - 1));
		rejoin.due(1_000_000);
		rejoin.joined(1_000_000);
		rejoin.disconnected(LOST, "", 1_000_000 + Rejoin.STABLE);
		assertEquals(30, rejoin.secondsLeft(1_000_000 + Rejoin.STABLE));
	}

	@Test
	void onlyLostConnectionsAndShutdownRetry() {
		for (String key : new String[] {LOST, "disconnect.endOfStream", "disconnect.genericReason", "multiplayer.disconnect.server_shutdown"}) {
			assertEquals(State.WAITING, after(key), key);
		}
		// También el texto literal (clave nula) y lo desconocido.
		for (String key : new String[] {null, "multiplayer.disconnect.kicked", "multiplayer.disconnect.banned", "otra.cosa"}) {
			assertEquals(State.EXPELLED, after(key), String.valueOf(key));
		}
	}

	@Test
	void expulsionStopsUntilJoinedByHand() {
		Rejoin rejoin = new Rejoin();
		rejoin.joined(0);
		rejoin.disconnected("multiplayer.disconnect.kicked", "", 0);
		assertFalse(rejoin.due(Long.MAX_VALUE));
		rejoin.disconnected(LOST, "", 1);
		assertEquals(State.EXPELLED, rejoin.state());
		rejoin.joined(2);
		assertEquals(State.INSIDE, rejoin.state());
	}

	@Test
	void neverInsideOrLeftDoesNotRetry() {
		Rejoin rejoin = new Rejoin();
		rejoin.disconnected(LOST, "", 0);
		assertEquals(State.OUT, rejoin.state());
		rejoin.joined(0);
		rejoin.left();
		rejoin.disconnected(LOST, "", 1);
		assertEquals(State.OUT, rejoin.state());
	}

	@Test
	void aFailedRetryWaitsAgain() {
		Rejoin rejoin = new Rejoin();
		rejoin.joined(0);
		rejoin.disconnected(LOST, "", 0);
		assertTrue(rejoin.due(30_000));
		rejoin.disconnected("disconnect.genericReason", "", 30_000);
		assertEquals(60, rejoin.secondsLeft(30_000));
	}

	private static State after(String key) {
		Rejoin rejoin = new Rejoin();
		rejoin.joined(0);
		rejoin.disconnected(key, "", 1);
		return rejoin.state();
	}

	@Test
	void elTextoDeApagadoDePaperSoloValeExacto() {
		for (var entry : java.util.Map.of("Server closed", Rejoin.State.WAITING, "Server closed for you", Rejoin.State.EXPELLED, "", Rejoin.State.EXPELLED).entrySet()) {
			Rejoin rejoin = new Rejoin();
			rejoin.joined(0);
			rejoin.disconnected(null, entry.getKey(), 1);
			assertEquals(entry.getValue(), rejoin.state());
		}
	}
}
