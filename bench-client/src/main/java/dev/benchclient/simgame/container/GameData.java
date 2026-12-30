package dev.benchclient.simgame.container;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;

/** Registros y componentes de los objetos del juego, una vez por JVM: sin ellos no se puede crear un `ItemStack`. */
public final class GameData {
	private GameData() {}

	/** La carga de la clase ya garantiza que solo pase una vez, aunque entren varios hilos. */
	private static final class Once {
		static {
			SharedConstants.tryDetectVersion();
			Bootstrap.bootStrap();
			BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup()).forEach(pending -> pending.apply());
		}

		static void run() {}
	}

	public static void start() {
		Once.run();
	}
}
