package khoa.additional.feature;

import khoa.additional.calc.CalcOptions;
import khoa.tools.client.config.KhoaConfig;

/** Calculator options, stored in config/khoatools.json -> "calculator" (edited in the card's Config screen and in the Calculator GUI). */
public final class CalcConfig {
	public static final String SECTION = "calculator";

	private CalcConfig() {
	}

	public static int decimals() {
		return KhoaConfig.getInt(SECTION, "decimals", 12);
	}

	public static void setDecimals(int value) {
		KhoaConfig.put(SECTION, "decimals", Math.max(0, Math.min(1000, value)));
	}

	public static int maxDigits() {
		return KhoaConfig.getInt(SECTION, "max_digits", 20000);
	}

	public static int timeLimitMs() {
		return KhoaConfig.getInt(SECTION, "time_limit_ms", 3000);
	}

	public static int sigmaTerms() {
		return KhoaConfig.getInt(SECTION, "sigma_terms", 1_000_000);
	}

	public static boolean degrees() {
		return KhoaConfig.getBool(SECTION, "degrees", false);
	}

	public static void setDegrees(boolean value) {
		KhoaConfig.put(SECTION, "degrees", value);
	}

	public static String startGuess() {
		return KhoaConfig.getString(SECTION, "start_guess", "");
	}

	public static void setStartGuess(String value) {
		KhoaConfig.put(SECTION, "start_guess", value == null ? "" : value.trim());
	}

	public static int displayDigits() {
		return KhoaConfig.getInt(SECTION, "display_digits", 400);
	}

	/** A fresh options object from the saved settings. */
	public static CalcOptions options() {
		CalcOptions o = new CalcOptions();
		o.decimals = Math.max(0, Math.min(1000, decimals()));
		o.maxDigits = Math.max(100, maxDigits());
		o.maxMillis = Math.max(200, timeLimitMs());
		o.maxSigmaTerms = Math.max(1000, sigmaTerms());
		o.degrees = degrees();
		String guess = startGuess();
		o.startGuess = guess.isBlank() ? null : guess;
		o.displayDigitsLimit = Math.max(40, displayDigits());
		return o;
	}
}
