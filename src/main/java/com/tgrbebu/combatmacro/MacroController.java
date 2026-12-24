package com.tgrbebu.combatmacro;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Enderman-only combat macro for the Hypixel End island.
 *
 * <p>Loop per client tick: pick the nearest Enderman, A* path to it, walk the path while the
 * view turns to the next waypoint, and when the Enderman is inside reach, aim at it and swing
 * at full attack cooldown. Nothing fires until the toggle key turns the macro on.
 */
public final class MacroController {
	private MacroController() {
	}

	private static KeyMapping toggleKey;

	private static boolean enabled;
	private static EnderMan target;
	private static List<Vec3> path;
	private static int pathIndex;
	private static int pathTick;
	private static Vec3 pathTarget;
	private static int clock;
	private static int lastExpanded;
	private static long lastMicros;
	private static Vec3 lastStuckPos;
	private static int stuckCounter;
	private static String status = "idle";
	private static final Map<Integer, Integer> unreachable = new HashMap<>();

	public static void init() {
		toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.combatmacro.toggle",
				InputConstants.Type.KEYSYM,
				MacroConfig.kToggleKey,
				KeyMapping.Category.MISC));
		ClientTickEvents.END_CLIENT_TICK.register(MacroController::onEndTick);
	}

	private static void onEndTick(Minecraft mc) {
		clock++;
		while (toggleKey.consumeClick()) {
			setEnabled(!enabled, mc);
		}
		if (!enabled) {
			return;
		}
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null || mc.gameMode == null || !player.isAlive()) {
			dropTarget();
			releaseMovement(mc);
			return;
		}
		if (mc.gui.screen() != null || mc.gui.overlay() != null || player.isSpectator() || player.isPassenger()) {
			// do not move or click while a screen is open
			releaseMovement(mc);
			status = "paused";
			overlay(player);
			return;
		}

		run(mc, player);

		if (MacroConfig.kActionBar && clock % MacroConfig.kActionBarInterval == 0) {
			overlay(player);
		}
	}

	private static void run(Minecraft mc, LocalPlayer player) {
		if (target != null && (!target.isAlive() || target.isRemoved() || target.level() != mc.level)) {
			target = null;
		}
		if (target != null && target.distanceTo(player) > MacroConfig.kSearchRadius + 8.0) {
			target = null;
		}
		if (target == null) {
			target = findTarget(mc, player);
		}
		if (target == null) {
			clearPath();
			releaseForward(mc);
			status = "no enderman";
			return;
		}

		double dist = player.distanceTo(target);

		// ---- in reach: stop, aim at the Enderman, attack on cooldown ----
		if (dist <= MacroConfig.kAttackRange) {
			clearPath();
			releaseForward(mc);
			status = "attack";
			Vec3 aim = target.getBoundingBox().getCenter();
			turnToward(player, aim, MacroConfig.kCombatTurnSpeedDeg);
			if (isAimed(player, aim) && player.getAttackStrengthScale(0.5f) >= MacroConfig.kAttackStrength) {
				mc.gameMode.attack(player, target);
				player.swing(InteractionHand.MAIN_HAND);
				player.resetAttackStrengthTicker();
			}
			return;
		}

		// ---- out of reach: follow the path ----
		boolean needPath = path == null
				|| path.isEmpty()
				|| (clock - pathTick) >= MacroConfig.kRepathTicks
				|| pathTarget == null
				|| target.position().distanceToSqr(pathTarget) > MacroConfig.kTargetMoveRepath * MacroConfig.kTargetMoveRepath;
		if (needPath) {
			PathFinder.Result r = PathFinder.find(mc.level,
					player.getX(), player.getY(), player.getZ(),
					target.getX(), target.getY(), target.getZ());
			pathTick = clock;
			if (r == null || r.points == null || r.points.length == 0) {
				lastExpanded = r == null ? 0 : r.expanded;
				lastMicros = r == null ? 0 : r.nanos / 1000L;
				unreachable.put(target.getId(), clock + MacroConfig.kUnreachableForgetTicks);
				if (unreachable.size() > 128) {
					unreachable.values().removeIf(v -> v <= clock);
				}
				dropTarget();
				releaseForward(mc);
				status = "no path";
				return;
			}
			lastExpanded = r.expanded;
			lastMicros = r.nanos / 1000L;
			path = Arrays.asList(r.points);
			pathIndex = 0;
			pathTarget = target.position();
			stuckCounter = 0;
			lastStuckPos = null;
		}

		// advance past reached waypoints
		while (pathIndex < path.size()) {
			Vec3 wp = path.get(pathIndex);
			double dx = wp.x - player.getX(), dz = wp.z - player.getZ(), dy = wp.y - player.getY();
			if (dx * dx + dz * dz < MacroConfig.kWaypointRadius * MacroConfig.kWaypointRadius && dy <= 0.55 && dy > -1.6) {
				pathIndex++;
			} else {
				break;
			}
		}
		if (pathIndex >= path.size()) {
			// walked the path, but the Enderman is still out of reach (it moved or teleported)
			path = null;
			releaseForward(mc);
			status = "repath";
			return;
		}

		Vec3 wp = path.get(pathIndex);
		double dx = wp.x - player.getX(), dz = wp.z - player.getZ();
		double horiz = Math.sqrt(dx * dx + dz * dz);
		double dy = wp.y - player.getY();

		// look where the path goes, not where the player or the last Enderman was
		float desiredYaw = yawTo(player.getX(), player.getZ(), wp.x, wp.z);
		double lookY = wp.y + 1.62;
		float desiredPitch = (float) Math.toDegrees(-Math.atan2(lookY - player.getEyeY(), Math.max(horiz, 0.8)));
		applyTurn(player, desiredYaw, desiredPitch, MacroConfig.kPathTurnSpeedDeg);

		// walk
		mc.options.keyUp.setDown(true);
		mc.options.keySprint.setDown(MacroConfig.kSprint && dist > MacroConfig.kSprintMinTargetDist);
		boolean jump = dy > 0.45 && horiz < 1.75 && player.onGround();
		mc.options.keyJump.setDown(jump);
		status = "path";

		// stuck guard: no progress in 10 ticks, three times in a row -> new path
		if (clock % 10 == 0) {
			if (lastStuckPos != null && player.position().distanceToSqr(lastStuckPos) < 0.09) {
				stuckCounter++;
			} else {
				stuckCounter = 0;
			}
			lastStuckPos = player.position();
			if (stuckCounter >= MacroConfig.kStuckChecks) {
				stuckCounter = 0;
				path = null;
			}
		}
	}

	private static EnderMan findTarget(Minecraft mc, LocalPlayer player) {
		double radius = MacroConfig.kSearchRadius;
		AABB box = player.getBoundingBox().inflate(radius);
		List<EnderMan> list = mc.level.getEntitiesOfClass(EnderMan.class, box,
				e -> e.isAlive() && !e.isRemoved() && !e.isPassenger() && e.distanceTo(player) <= radius);
		EnderMan best = null;
		double bestDist = Double.MAX_VALUE;
		for (EnderMan e : list) {
			Integer until = unreachable.get(e.getId());
			if (until != null && until > clock) {
				continue;
			}
			double d = e.distanceTo(player);
			if (d < bestDist) {
				bestDist = d;
				best = e;
			}
		}
		return best;
	}

	// ---- rotation ----

	private static float yawTo(double fromX, double fromZ, double toX, double toZ) {
		return (float) Math.toDegrees(Math.atan2(-(toX - fromX), toZ - fromZ));
	}

	private static float[] lookAngles(LocalPlayer player, Vec3 point) {
		double dx = point.x - player.getX();
		double dy = point.y - player.getEyeY();
		double dz = point.z - player.getZ();
		float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
		float pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
		return new float[] {yaw, pitch};
	}

	private static boolean isAimed(LocalPlayer player, Vec3 point) {
		float[] a = lookAngles(player, point);
		return Math.abs(Mth.wrapDegrees(a[0] - player.getYRot())) <= MacroConfig.kAimToleranceDeg
				&& Math.abs(Mth.wrapDegrees(a[1] - player.getXRot())) <= MacroConfig.kAimToleranceDeg;
	}

	private static void turnToward(LocalPlayer player, Vec3 point, float maxStepDeg) {
		float[] a = lookAngles(player, point);
		applyTurn(player, a[0], a[1], maxStepDeg);
	}

	private static void applyTurn(LocalPlayer player, float yaw, float pitch, float maxStepDeg) {
		float curYaw = player.getYRot(), curPitch = player.getXRot();
		float newYaw = Mth.wrapDegrees(curYaw + Mth.clamp(Mth.wrapDegrees(yaw - curYaw), -maxStepDeg, maxStepDeg));
		float newPitch = Mth.clamp(curPitch + Mth.clamp(Mth.wrapDegrees(pitch - curPitch), -maxStepDeg, maxStepDeg), -90f, 90f);
		player.setYRot(newYaw);
		player.setXRot(newPitch);
		player.setYHeadRot(newYaw);
	}

	// ---- state helpers ----

	private static void setEnabled(boolean on, Minecraft mc) {
		enabled = on;
		dropTarget();
		unreachable.clear();
		clearPath();
		stuckCounter = 0;
		lastStuckPos = null;
		lastExpanded = 0;
		lastMicros = 0;
		status = on ? "starting" : "idle";
		if (mc.options != null) {
			releaseMovement(mc);
		}
		if (mc.player != null) {
			mc.player.sendOverlayMessage(Component.literal("Combat Macro " + (on ? "ON" : "OFF")));
		}
	}

	private static void dropTarget() {
		target = null;
	}

	private static void clearPath() {
		path = null;
		pathIndex = 0;
		pathTarget = null;
	}

	private static void releaseForward(Minecraft mc) {
		if (mc.options == null) {
			return;
		}
		mc.options.keyUp.setDown(false);
		mc.options.keySprint.setDown(false);
		mc.options.keyJump.setDown(false);
	}

	private static void releaseMovement(Minecraft mc) {
		if (mc.options == null) {
			return;
		}
		mc.options.keyUp.setDown(false);
		mc.options.keyDown.setDown(false);
		mc.options.keyLeft.setDown(false);
		mc.options.keyRight.setDown(false);
		mc.options.keySprint.setDown(false);
		mc.options.keyJump.setDown(false);
	}

	private static void overlay(LocalPlayer player) {
		if (!MacroConfig.kActionBar) {
			return;
		}
		String dist = target == null ? "-" : String.format(Locale.ROOT, "%.1f", target.distanceTo(player));
		String wp = path == null ? "0" : String.valueOf(path.size() - pathIndex);
		player.sendOverlayMessage(Component.literal("Combat Macro | " + status
				+ " | dist " + dist
				+ " | wp " + wp
				+ " | A* " + lastExpanded + " nodes " + lastMicros + " us"));
	}
}
