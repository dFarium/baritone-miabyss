package dev.benchclient.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AssignedWorkTest {
	private static final long SECOND = 1_000_000_000L;

	private long now = 100 * SECOND;
	private Long confirmed = now;
	private final List<String> sent = new ArrayList<>();
	private Long held;
	private final AssignedWork work = new AssignedWork(new AssignedWork.Port() {
		@Override
		public void send(String type, JsonObject body, Long assignment, Integer generation) {
			sent.add(type + (assignment == null ? "" : " " + assignment));
		}

		@Override
		public void holding(Long assignment, Integer generation) {
			held = assignment;
		}

		@Override
		public Long confirmedNanos() {
			return confirmed;
		}
	}, () -> now);

	private static final String TASK = "{\"kind\":\"mine\",\"projectId\":1,\"layer\":0,\"sector\":{\"ix\":0,\"iz\":0},"
		+ "\"box\":{\"min\":{\"x\":0,\"y\":0,\"z\":0},\"max\":{\"x\":15,\"y\":4,\"z\":15}}}";

	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	private void welcome(Long assignment, Long... closed) {
		String given = assignment == null ? ""
			: ",\"assignment\":{\"assignmentId\":" + assignment + ",\"generation\":1,\"task\":" + TASK + "}";
		work.receive(new Link.Event.Welcome(json("{\"timings\":{\"selfStopSeconds\":7}" + given + "}"), Set.of(closed)));
	}

	private void assign(long id) {
		work.receive(new Link.Event.Message("TaskAssigned", json(TASK), id, 1));
	}

	private void command(long id, String command) {
		work.receive(new Link.Event.Message("CommandIssued",
			json("{\"commandId\":" + id + ",\"command\":\"" + command + "\",\"projectId\":1}"), null, null));
	}

	@Test
	void elServidorDeDestinoSaleDeLaConfiguracion() {
		assertNull(work.server());
		work.receive(new Link.Event.Message("ConfigurationChanged",
			json("{\"projectStatus\":\"paused\",\"server\":\"mina.local\"}"), null, null));
		assertEquals("mina.local", work.server());
		work.receive(new Link.Event.Message("ConfigurationChanged", json("{\"projectStatus\":\"paused\"}"), null, null));
		assertNull(work.server());
	}

	@Test
	void unAvisoViajaConElEstadoAunqueNoHayaCambiado() {
		work.state("MINING");
		work.state("MINING");
		work.state("MINING", "no_potions");
		assertEquals(List.of("WorkerStateChanged", "WorkerStateChanged"), sent);
	}

	@Test
	void alMorirSueltaElSectorYNoTomaOtroHastaQueLoReactiven() {
		welcome(null);
		assign(5);
		work.die();
		assertNull(work.assignment());
		assertNull(held);
		assertEquals(List.of("TaskAcknowledged 5", "WorkerStopped 5"), sent);
		// Un reparto que venía en camino se devuelve sin empezarlo.
		assign(6);
		assertNull(work.assignment());
		assertEquals("WorkerStopped 6", sent.getLast());
		command(9, "resume");
		assertTrue(work.dead());
		command(10, "reactivate");
		assertTrue(!work.dead() && work.takeReactivation() && !work.takeReactivation());
		assertEquals("CommandAcknowledged", sent.getLast());
		assign(7);
		assertNotNull(work.assignment());
	}

	@Test
	void sinAsignacionLaMuerteTambienSeAvisa() {
		welcome(null);
		work.die();
		assertEquals(List.of("WorkerStopped"), sent);
	}

	@Test
	void aLosSieteSegundosDelUltimoEnvioConfirmadoSeSueltaYSoloAvisaAlParar() {
		welcome(null);
		assign(5);
		now = confirmed + 7 * SECOND - 1;
		assertNotNull(work.assignment());
		now++;
		assertNull(work.assignment());
		// Una confirmación atrasada ya no lo devuelve.
		confirmed = now;
		assertNull(work.assignment());
		work.update(false);
		assertEquals(List.of("TaskAcknowledged 5"), sent);
		assertEquals(5L, held);
		work.update(true);
		assertEquals(List.of("TaskAcknowledged 5", "WorkerStopped 5"), sent);
		assertNull(held);
		assign(5);
		assertNull(work.assignment());
	}

	@Test
	void sinNadaConfirmadoNoSeExcava() {
		confirmed = null;
		assign(5);
		assertNull(work.assignment());
	}

	@Test
	void laBienvenidaConOtraAsignacionSueltaLaAnteriorAntesDeTomarLaNueva() {
		assign(5);
		welcome(8L);
		assertNull(work.assignment());
		work.update(true);
		assertEquals(8, work.assignment().id());
		assertEquals(List.of("TaskAcknowledged 5", "WorkerStopped 5", "TaskAcknowledged 8"), sent);
	}

	@Test
	void laBienvenidaConLaMismaAsignacionSigue() {
		assign(5);
		welcome(5L);
		assertEquals(5, work.assignment().id());
		assertEquals(1, sent.size());
	}

	@Test
	void loPendienteDeConfirmarNoSeVuelveATomar() {
		welcome(5L, 5L);
		assertNull(work.assignment());
		assertTrue(sent.isEmpty());
	}

	@Test
	void unRechazoDeSuAsignacionLaSuelta() {
		assign(5);
		work.receive(new Link.Event.Rejected("Heartbeat", 4L, "stale_assignment"));
		assertNotNull(work.assignment());
		work.receive(new Link.Event.Rejected("Heartbeat", 5L, "project_stopped"));
		assertNull(work.assignment());
	}

	@Test
	void laPausaSeConfirmaQuietoYLaReanudacionEnSeguida() {
		assign(5);
		command(1, "pause");
		command(1, "pause");
		assertTrue(work.paused());
		work.update(false);
		assertEquals(1, sent.size());
		work.update(true);
		command(2, "resume");
		assertEquals(List.of("TaskAcknowledged 5", "CommandAcknowledged", "CommandAcknowledged"), sent);
		assertNotNull(work.assignment());
	}

	@Test
	void detenerSeConfirmaDespuesDeSoltar() {
		assign(5);
		command(3, "stop");
		assertNull(work.assignment());
		work.update(true);
		assertEquals(List.of("TaskAcknowledged 5", "WorkerStopped 5", "CommandAcknowledged"), sent);
	}

	@Test
	void elAvanceSaleComoMuchoCadaCincoSegundos() {
		assign(5);
		work.progress(10, 0, 0, 0);
		now += 4 * SECOND;
		confirmed = now;
		work.progress(20, 0, 0, 0);
		now += SECOND;
		work.progress(30, 0, 0, 0);
		assertEquals(List.of("TaskAcknowledged 5", "TaskProgress 5", "TaskProgress 5"), sent);
		work.completed(30, null);
		assertNull(work.assignment());
		assertNull(held);
	}
}
