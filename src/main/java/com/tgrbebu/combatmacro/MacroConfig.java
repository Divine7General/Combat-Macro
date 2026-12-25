package com.tgrbebu.combatmacro;

import org.lwjgl.glfw.GLFW;

/**
 * Every tunable knob lives here.
 */
public final class MacroConfig {
	private MacroConfig() {
	}

	// ---- keybind (toggle: press once = ON, press again = OFF; change it in Options > Controls) ----
	public static final int kToggleKey = GLFW.GLFW_KEY_R;

	// ---- target ----
	public static final double kSearchRadius = 48.0;        // max distance to look for an Enderman
	public static final double kAttackRange = 3.0;           // start attacking inside this distance (blocks)
	public static final float kAttackStrength = 0.95f;       // wait for this attack cooldown scale (0..1)
	public static final float kAimToleranceDeg = 8.0f;       // do not click until the crosshair is this close
	public static final float kCombatTurnSpeedDeg = 35.0f;   // max turn per tick while aiming at an Enderman
	public static final float kCombatAimEase = 0.55f;        // part of the remaining angle turned per tick while attacking
	public static final int kUnreachableForgetTicks = 60;    // skip an Enderman this long after "no path"

	// ---- movement ----
	public static final boolean kSprint = true;
	public static final double kSprintMinTargetDist = 4.5;   // no sprint inside this distance
	public static final float kPathTurnSpeedDeg = 22.0f;     // max turn per tick while following the path
	public static final float kPathAimEase = 0.45f;          // part of the remaining angle turned per tick while walking
	public static final double kLookAhead = 2.5;             // aim this far ahead along the path, so the view does not jump per cell
	public static final double kCloseApproachRange = 5.0;    // walk straight at an Enderman this close when A* finds no path
	public static final double kCloseApproachMaxDy = 1.2;    // ... and only when it is on about the same level
	public static final double kWaypointRadius = 0.45;       // waypoint is reached inside this horizontal radius
	public static final int kRepathTicks = 12;               // rebuild the path at least this often
	public static final double kTargetMoveRepath = 1.5;      // rebuild the path when the Enderman moved this far
	public static final int kStuckChecks = 3;                // repath after this many failed 10-tick move checks

	// ---- pathfinder grid ----
	public static final int kGridRadius = 54;                // grid half-size in X/Z blocks (search radius + margin)
	public static final int kGridDown = 4;                   // grid depth below the player
	public static final int kGridUp = 5;                     // grid height above the player
	public static final int kGridCacheMove = 2;              // rebuild the terrain snapshot after the player moves this many blocks
	public static final int kMaxExpansions = 12000;          // A* node budget per search

	// ---- pathfinder costs ----
	public static final float kWallPenalty = 0.55f;          // cost per blocked/void neighbour: pushes path to the middle
	public static final float kStepUpCost = 0.65f;           // extra cost for going up
	public static final float kStepDownCost = 0.20f;         // extra cost for going down
	public static final double kGoalScanRadius = 2.0;        // search standable goal cells this far around the Enderman
	public static final int kGoalScanY = 2;                  // ... and this many blocks up/down
	public static final double kGoalMaxReach = 2.0;          // goal cell must be this close to the Enderman (3D)

	// ---- feedback ----
	public static final boolean kActionBar = true;
	public static final int kActionBarInterval = 10;         // ticks between action bar updates
}
