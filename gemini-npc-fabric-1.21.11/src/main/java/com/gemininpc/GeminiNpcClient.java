package com.gemininpc;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class GeminiNpcClient implements ClientModInitializer {
    private static final KeyBinding.Category CATEGORY =
            KeyBinding.Category.create(Identifier.of(GeminiNpcMod.MOD_ID, "main"));

    private static KeyBinding openMenuKey;

    private static boolean hudSpawned = false;
    private static float hudHealth = 40f;
    private static float hudMaxHealth = 40f;
    private static String hudStatus = "";
    private static boolean hudThinking = false;
    private static boolean hudShow = true;

    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(GeminiNpcMod.GEMINI_NPC, GeminiNpcRenderer::new);

        openMenuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.gemininpc.menu",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_G,
                CATEGORY
        ));

        ClientPlayNetworking.registerGlobalReceiver(ModPayloads.HudSyncPayload.ID, (payload, context) -> {
            context.client().execute(() -> {
                hudSpawned = payload.spawned();
                hudHealth = payload.health();
                hudMaxHealth = payload.maxHealth();
                hudStatus = payload.status();
                hudThinking = payload.thinking();
                hudShow = payload.showHud();
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(ModPayloads.ConfigSyncPayload.ID, (payload, context) -> {
            context.client().execute(() -> {
                ModConfig.apiKey = payload.apiKey();
                ModConfig.model = payload.model();
                ModConfig.npcName = payload.npcName();
                ModConfig.respondAllChat = payload.respondAllChat();
                ModConfig.showHud = payload.showHud();
            });
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openMenuKey.wasPressed()) {
                client.setScreen(new ConfigScreen());
            }
        });

        HudElementRegistry.attachElementBefore(
                VanillaHudElements.CHAT,
                Identifier.of(GeminiNpcMod.MOD_ID, "hud"),
                (drawContext, tickCounter) -> {
                    MinecraftClient client = MinecraftClient.getInstance();
                    if (client.player == null || client.options.hudHidden || !hudShow || !hudSpawned) return;

                    String line1 = ModConfig.npcName + "  |  HP: " + (int) Math.ceil(hudHealth) + "/" + (int) hudMaxHealth;
                    String line2 = hudThinking ? "Думает..." : hudStatus;

                    int w1 = client.textRenderer.getWidth(line1);
                    int w2 = client.textRenderer.getWidth(line2);
                    int boxW = Math.max(w1, w2) + 14;
                    int boxH = 28;
                    int x = 8;
                    int y = 8;

                    int border = hudThinking ? 0xFFA855F7 : 0xFF38BDF8;
                    drawContext.fill(x - 1, y - 1, x + boxW + 1, y + boxH + 1, border);
                    drawContext.fill(x, y, x + boxW, y + boxH, 0xBB000000);

                    drawContext.drawTextWithShadow(client.textRenderer, line1, x + 7, y + 5, 0xFF38BDF8);
                    drawContext.drawTextWithShadow(client.textRenderer, line2, x + 7, y + 16, hudThinking ? 0xFFE9D5FF : 0xFFFFFFFF);
                }
        );
    }
}
