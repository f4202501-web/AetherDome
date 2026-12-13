package com.aetherdome;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public class AetherDomeClient implements ClientModInitializer {
    private static final KeyMapping.Category AETHER_CATEGORY = KeyMapping.Category.register(
        Identifier.fromNamespaceAndPath("aetherdome", "techniques")
    );
    private static KeyMapping keyTechR;
    private static KeyMapping keyTechG;

    @Override
    public void onInitializeClient() {
        keyTechR = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.aetherdome.tech_r", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, AETHER_CATEGORY
        ));
        keyTechG = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.aetherdome.tech_g", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, AETHER_CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (keyTechR.consumeClick()) {
                ClientPlayNetworking.send(new AetherDomeMod.TechPayload(false));
            }
            while (keyTechG.consumeClick()) {
                ClientPlayNetworking.send(new AetherDomeMod.TechPayload(true));
            }
        });
    }
}
