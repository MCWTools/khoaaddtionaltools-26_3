package khoa.additional.feature;

import java.util.List;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandBuildContext;

import khoa.additional.AdditionalToolsClient;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.setting.Setting;

/**
 * Card "Calculator" (category Math). Click = open the Calculator screen. Commands (also usable as a command bind):
 * /khoaadditionaltool calculator [equation]  and  /khoatoolsclient calculator [equation].
 */
public final class CalculatorFeature implements KhoaFeature {
	public static final String ID = "calculator";

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Calculator";
	}

	@Override
	public String description() {
		return "Exact big-number calculator and equation solver. Click the card for the Calculator screen, or type /khoaadditionaltool calculator <expression>.\n"
			+ "Operators + - * / ^ ** (power), // and % = remainder, ! factorial, brackets () [] {} (all the same), implicit multiplication (2x, 3(4+5)).\n"
			+ "Names: pi, e, sqrt, root, abs, floor, ceil, round, gcd, lcm, ln, log, exp, sin, cos, tan, fact, ncr, fib, sigma(expr, i, from, to), prod(...).\n"
			+ "Equations: 125-x=50 gives x = 75. Systems: x+y=15 ; x-y=5 (';' starts another line; 2 or more equations are solved together). Inequalities: x^2-4<0.\n"
			+ "Every result in chat and in the screen copies when you click it.";
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.integer("decimals", "Decimals", "Digits after the decimal point for results that are not whole numbers (0-1000).", 0, 1000,
				CalcConfig::decimals, CalcConfig::setDecimals),
			Setting.bool("degrees", "Degrees", "Trigonometry in degrees instead of radians.", CalcConfig::degrees, CalcConfig::setDegrees),
			Setting.string("start_guess", "Start guess", "Optional number the numeric solver starts from; solutions nearest to it come first. Empty = automatic.",
				CalcConfig::startGuess, CalcConfig::setStartGuess),
			Setting.integer("max_digits", "Max digits", "A result or step with more digits than this is refused (protects the game from huge powers / factorials).", 100, 200000,
				CalcConfig::maxDigits, v -> khoa.tools.client.config.KhoaConfig.put(CalcConfig.SECTION, "max_digits", v)),
			Setting.integer("time_limit_ms", "Time limit (ms)", "One calculation is stopped after this long.", 200, 60000,
				CalcConfig::timeLimitMs, v -> khoa.tools.client.config.KhoaConfig.put(CalcConfig.SECTION, "time_limit_ms", v)),
			Setting.integer("sigma_terms", "Max sigma terms", "Most terms one sigma() / prod() may add up.", 1000, 100_000_000,
				CalcConfig::sigmaTerms, v -> khoa.tools.client.config.KhoaConfig.put(CalcConfig.SECTION, "sigma_terms", v)),
			Setting.integer("display_digits", "Shown digits", "Numbers longer than this are shown shortened (first and last digits); clicking still copies all of them.", 40, 5000,
				CalcConfig::displayDigits, v -> khoa.tools.client.config.KhoaConfig.put(CalcConfig.SECTION, "display_digits", v)));
	}

	@Override
	public void activate(Minecraft mc) {
		mc.gui.setScreen(new CalculatorScreen());
	}

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		root.then(commandNode());
	}

	/** "calculator [equation]" node, shared by /khoatoolsclient and /khoaadditionaltool. */
	public static LiteralArgumentBuilder<FabricClientCommandSource> commandNode() {
		return ClientCommands.literal(ID)
			.executes(ctx -> {
				AdditionalToolsClient.openCalculatorNextTick();
				return 1;
			})
			.then(ClientCommands.argument("equation", StringArgumentType.greedyString()).executes(ctx -> {
				CalcRunner.runToChat(StringArgumentType.getString(ctx, "equation"));
				return 1;
			}));
	}
}
