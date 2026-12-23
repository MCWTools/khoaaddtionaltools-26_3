package khoa.additional;

import java.util.function.Supplier;

import khoa.additional.feature.CalculatorFeature;
import khoa.tools.client.KhoaApiStatus;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.client.feature.MissingApiFeature;
import khoa.tools.api.KhoaFeatureRegistry;
import khoa.tools.api.KhoaToolsAddon;

/** Entrypoint "khoatools-addon": KhoaTools calls this once on client start, before it initialises its features. */
public final class AdditionalAddon implements KhoaToolsAddon {
	/** Category of the calculator card (created in the KhoaTools GUI when it does not exist yet). */
	public static final String CATEGORY_MATH = "Math";

	/** Like KhoaTools does for its own features: without a usable KhoaAPILibs only a card that says what to install. */
	private static KhoaFeature api(String id, String name, Supplier<KhoaFeature> real) {
		if (KhoaApiStatus.usable()) {
			try {
				return real.get();
			} catch (LinkageError e) {
				KhoaApiStatus.markBroken(e);
			}
		}
		return new MissingApiFeature(id, name);
	}

	@Override
	public void register(KhoaFeatureRegistry registry) {
		registry.register(new CalculatorFeature(), CATEGORY_MATH);
		registry.register(new khoa.additional.fontchanger.FontChangerFeature());
		// moved from KhoaTools (same ids, so saved settings, keybinds and category placement carry over)
		registry.register(new khoa.additional.moved.downloadchunk.DownloadChunkFeature());
		registry.register(new khoa.additional.moved.downloadchunk.LoadDownloadedChunkFeature());
		registry.register(new khoa.additional.moved.heightlaser.HeightLaserFeature());
		registry.register(new khoa.additional.moved.invprofile.InvProfileFeature());
		registry.register(new khoa.additional.moved.findleak.FindLeakFeature());
		registry.register(new khoa.additional.moved.fakeplayer.FakePlayerFeature());
		registry.register(new khoa.additional.moved.seedcracker.SeedCrackerFeature());
		registry.register(new khoa.additional.moved.inventorytweak.InventoryTweakFeature());
		registry.register(new khoa.additional.moved.customitemtab.CustomItemTabFeature());
		registry.register(new khoa.additional.moved.locator.LocatorFinderClient());
		registry.register(new khoa.additional.moved.locator.LocatorTraceFeature());
		registry.register(new khoa.additional.moved.locator.PlayerInDirectionFeature());
		registry.register(new khoa.additional.moved.locator.LocatorCoordFeature());
		registry.register(new khoa.additional.moved.pw.PwScanFeature());
		registry.register(api("pwnearest", "PW Nearest", () -> new khoa.additional.moved.pw.PwNearestFeature()));
		registry.register(new khoa.additional.moved.pw.PwRecordFeature());
		registry.register(new khoa.additional.moved.playlist.PlaylistFeature());
		registry.register(api("oregen", "Ore Gen", () -> new khoa.additional.moved.oregen.OreGenFeature()));
		registry.register(api("blocktext", "Block Text", () -> new khoa.additional.moved.blocktext.BlockTextFeature()));
		registry.register(new khoa.additional.moved.movementrecorder.MovementRecorderFeature());
		registry.register(new khoa.additional.moved.lightplanner.LightPlannerFeature());
		registry.register(new khoa.additional.blockguide.BlockGuideFeature());
		registry.register(new khoa.additional.tpsmeter.TpsMeterFeature());
		registry.register(new khoa.additional.xray.XrayFeature());
		registry.register(new khoa.additional.autoenchant.AutoEnchantFeature());
		registry.register(new khoa.additional.betterlocator.BetterLocatorFeature());
	}
}
