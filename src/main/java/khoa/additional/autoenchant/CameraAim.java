package khoa.additional.autoenchant;

import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Turns the camera towards a point along a slightly curved path. Each turn picks its own timing curve (minimum jerk, sine or ease-out), its own duration, a sideways
 * bend, an optional small overshoot and a little tremor that dies out near the end, so no two turns look the same. It moves yaw / pitch once per tick; the game's own
 * camera interpolation smooths the frames in between.
 */
final class CameraAim {
	private final float yaw0;
	private final float pitch0;
	private final float dYaw;
	private final float dPitch;
	private final int ticks;
	private final int curve;
	private final float bendYaw;
	private final float bendPitch;
	private final float overshoot;
	private int tick;

	CameraAim(LocalPlayer player, Vec3 target, int speedPercent) {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		Vec3 d = target.subtract(player.getEyePosition());
		float targetYaw = (float) (Mth.atan2(d.z, d.x) * 180.0 / Math.PI) - 90.0F;
		float targetPitch = (float) -(Mth.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)) * 180.0 / Math.PI);
		this.yaw0 = player.getYRot();
		this.pitch0 = player.getXRot();
		this.dYaw = Mth.wrapDegrees(targetYaw - yaw0);
		this.dPitch = Mth.clamp(targetPitch, -90.0F, 90.0F) - pitch0;
		double dist = Math.hypot(dYaw, dPitch);
		double base = (7 + dist * 0.45) * (0.8 + r.nextDouble() * 0.55) * (100.0 / speedPercent);
		this.ticks = (int) Mth.clamp(Math.round(base), 5, 45);
		this.curve = r.nextInt(3);
		double bend = dist * (0.02 + r.nextDouble() * 0.09) * (r.nextBoolean() ? 1 : -1);
		// bend is sideways: perpendicular to the (yaw, pitch) direction
		double len = Math.max(dist, 1e-6);
		this.bendYaw = (float) (-dPitch / len * bend);
		this.bendPitch = (float) (dYaw / len * bend);
		this.overshoot = r.nextInt(100) < 30 ? (float) (dist * r.nextDouble() * 0.04) : 0.0F;
	}

	private double ease(double t) {
		return switch (curve) {
			case 0 -> t * t * t * (t * (t * 6 - 15) + 10); // minimum jerk
			case 1 -> 0.5 - 0.5 * Math.cos(Math.PI * t);
			default -> 1 - Math.pow(1 - t, 2.4); // quick start, slow arrival
		};
	}

	/** Moves the camera one step. Returns true when the turn is finished. */
	boolean tick(LocalPlayer player) {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		tick++;
		double t = Math.min(1.0, tick / (double) ticks);
		double e = ease(t);
		double swing = Math.sin(Math.PI * t);
		double settle = t > 0.7 ? Math.sin((t - 0.7) / 0.3 * Math.PI) * overshoot : 0.0;
		double calm = 1.0 - t;
		float yaw = (float) (yaw0 + dYaw * e + bendYaw * swing + Math.signum(dYaw) * settle + r.nextGaussian() * 0.12 * calm);
		float pitch = (float) (pitch0 + dPitch * e + bendPitch * swing + Math.signum(dPitch) * settle * 0.5 + r.nextGaussian() * 0.09 * calm);
		if (t >= 1.0) {
			yaw = yaw0 + dYaw + (float) (r.nextGaussian() * 0.05);
			pitch = pitch0 + dPitch + (float) (r.nextGaussian() * 0.04);
		}
		player.setYRot(yaw);
		player.setXRot(Mth.clamp(pitch, -90.0F, 90.0F));
		return t >= 1.0;
	}
}
