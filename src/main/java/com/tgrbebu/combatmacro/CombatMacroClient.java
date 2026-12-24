package com.tgrbebu.combatmacro;

import net.fabricmc.api.ClientModInitializer;

public class CombatMacroClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		MacroController.init();
	}
}
