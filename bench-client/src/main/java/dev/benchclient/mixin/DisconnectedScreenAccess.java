package dev.benchclient.mixin;

import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Por esta pantalla pasan las expulsiones, las caídas y los fallos al conectar. */
@Mixin(DisconnectedScreen.class)
public interface DisconnectedScreenAccess {
	@Accessor("details")
	DisconnectionDetails bench$details();
}
