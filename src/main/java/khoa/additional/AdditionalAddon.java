package khoa.additional;

import khoa.additional.feature.CalculatorFeature;
import khoa.tools.api.KhoaFeatureRegistry;
import khoa.tools.api.KhoaToolsAddon;

/** Entrypoint "khoatools-addon": KhoaTools calls this once on client start, before it initialises its features. */
public final class AdditionalAddon implements KhoaToolsAddon {
	/** Category of the calculator card (created in the KhoaTools GUI when it does not exist yet). */
	public static final String CATEGORY_MATH = "Math";

	@Override
	public void register(KhoaFeatureRegistry registry) {
		registry.register(new CalculatorFeature(), CATEGORY_MATH);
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
	}
}
