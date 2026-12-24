package dev.benchclient;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Lo mínimo para seguir tras un cierre del juego: el tramo, los permisos del runner, el punto de trabajo y el motivo
 * del depósito a medias (o null). Lo que falta por picar o entregar se mira en el mundo y en el inventario.
 */
record SavedState(int slice, int segment, int closed, int allowed, int reviewable, double x, double y, double z, String deposit) {
	static SavedState read(Path path) throws IOException {
		return new Gson().fromJson(Files.readString(path), SavedState.class);
	}

	/** Se escribe aparte y se renombra: un corte a medias deja el anterior entero. */
	void write(Path path) throws IOException {
		Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
		Files.writeString(temporary, new Gson().toJson(this));
		Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}
}
