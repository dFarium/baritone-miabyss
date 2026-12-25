package dev.benchclient.core;

import java.util.Locale;

/** Si el juego está en el servidor de destino del proyecto. */
public final class ServerMatch {
	private static final String DEFAULT_PORT = "25565";

	private ServerMatch() {}

	/**
	 * `wanted` es `host` o `host:puerto` y `connected`, la dirección con la que entró el juego, o null en un mundo propio.
	 * El puerto solo se compara si el destino lo indica.
	 */
	public static boolean matches(String wanted, String connected) {
		if (wanted == null) return true;
		if (connected == null) return false;
		String[] want = split(wanted);
		String[] have = split(connected);
		return want[0].equals(have[0]) && (want[1] == null || want[1].equals(have[1] == null ? DEFAULT_PORT : have[1]));
	}

	private static String[] split(String address) {
		String text = address.strip().toLowerCase(Locale.ROOT);
		int colon = text.lastIndexOf(':');
		return colon < 0 ? new String[] {text, null} : new String[] {text.substring(0, colon), text.substring(colon + 1)};
	}
}
