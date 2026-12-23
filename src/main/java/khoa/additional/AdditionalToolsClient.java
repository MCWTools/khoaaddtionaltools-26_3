package khoa.additional;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

import khoa.additional.feature.CalcRunner;
import khoa.additional.feature.CalculatorFeature;

/** Client entrypoint: the own command root /khoaadditionaltool (the cards themselves are registered by {@link AdditionalAddon}). */
public final class AdditionalToolsClient implements ClientModInitializer {
	public static final String MOD_ID = "khoaadditionaltools";
	private static volatile boolean openCalculator;

	/** Opens the Calculator screen at the end of this tick (a command runs inside the chat screen, which would close it again). */
	public static void openCalculatorNextTick() {
		openCalculator = true;
	}

	@Override
	public void onInitializeClient() {
		khoa.additional.moved.seedcracker.SeedCrackerSelfTest.init();
		khoa.additional.moved.movementrecorder.MovementSelfTest.init();
		ClientTickEvents.END_CLIENT_TICK.register(mc -> khoa.additional.moved.playlist.PlaylistManager.tick());
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (openCalculator) {
				openCalculator = false;
				mc.gui.setScreen(new khoa.additional.feature.CalculatorScreen());
			}
		});
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> {
			// /khoaadditionaltool calculator <equation>   (and the longer spelling /khoaadditionaltools)
			for (String root : new String[] { "khoaadditionaltool", "khoaadditionaltools" }) {
				LiteralArgumentBuilder<FabricClientCommandSource> r = ClientCommands.literal(root).executes(ctx -> {
					openCalculatorNextTick();
					return 1;
				});
				r.then(CalculatorFeature.commandNode());
				dispatcher.register(r);
			}
		});
		AddonSelfTest.init();
		boolean khoaTools = FabricLoader.getInstance().isModLoaded("khoatools");
		if (!khoaTools) {
			CalcRunner.LOGGER.warn("KhoaTools is not loaded; the Calculator card will not show up (the command still works).");
		}
	}
}
