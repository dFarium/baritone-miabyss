package dev.benchclient;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Canal con el runner: una línea JSON por mensaje, solo por la interfaz local y sin pasar por la latencia simulada. */
final class Control {
	private static final Gson GSON = new Gson();

	private final ConcurrentLinkedQueue<JsonObject> inbox = new ConcurrentLinkedQueue<>();
	private final PrintWriter out;

	Control(int port) throws IOException {
		Socket socket = new Socket(InetAddress.getLoopbackAddress(), port);
		socket.setTcpNoDelay(true);
		out = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8);
		BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
		Thread reader = new Thread(() -> {
			try (socket) {
				for (String line; (line = in.readLine()) != null;) inbox.add(GSON.fromJson(line, JsonObject.class));
			} catch (IOException error) {
				BenchClient.LOGGER.warn("Se cerró el canal con el runner", error);
			}
			// Sin runner no hay nada que hacer: no debe quedar un cliente minando solo.
			JsonObject quit = new JsonObject();
			quit.addProperty("type", "quit");
			inbox.add(quit);
		}, "bench-control");
		reader.setDaemon(true);
		reader.start();
	}

	JsonObject poll() {
		return inbox.poll();
	}

	void send(JsonObject message) {
		out.println(GSON.toJson(message));
	}

	static JsonObject message(String type) {
		JsonObject message = new JsonObject();
		message.addProperty("type", type);
		return message;
	}
}
