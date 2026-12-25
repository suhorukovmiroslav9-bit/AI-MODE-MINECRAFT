package com.gemininpc;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

public class ConfigScreen extends Screen {
    private TextFieldWidget apiKeyField;
    private TextFieldWidget modelField;
    private TextFieldWidget nameField;

    private boolean respondAllChat;
    private boolean showHud;

    public ConfigScreen() {
        super(Text.literal("Gemini AI Companion — Настройки"));
        this.respondAllChat = ModConfig.respondAllChat;
        this.showHud = ModConfig.showHud;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int startY = this.height / 2 - 102;
        int w = 260;
        int leftX = centerX - w / 2;

        // API Key input
        apiKeyField = new TextFieldWidget(this.textRenderer, leftX, startY + 12, w, 20, Text.literal("API Key"));
        apiKeyField.setMaxLength(256);
        apiKeyField.setText(ModConfig.apiKey);
        this.addDrawableChild(apiKeyField);

        // Model input
        modelField = new TextFieldWidget(this.textRenderer, leftX, startY + 48, 150, 20, Text.literal("Model"));
        modelField.setMaxLength(128);
        modelField.setText(ModConfig.model);
        this.addDrawableChild(modelField);

        // NPC Name input
        nameField = new TextFieldWidget(this.textRenderer, leftX + 158, startY + 48, 102, 20, Text.literal("NPC Name"));
        nameField.setMaxLength(32);
        nameField.setText(ModConfig.npcName);
        this.addDrawableChild(nameField);

        // Toggle chat mode
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Чат: " + (respondAllChat ? "Отвечать на всё" : "Только по имени")),
                btn -> {
                    respondAllChat = !respondAllChat;
                    btn.setMessage(Text.literal("Чат: " + (respondAllChat ? "Отвечать на всё" : "Только по имени")));
                }
        ).dimensions(leftX, startY + 76, w, 20).build());

        // Toggle HUD
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("HUD статуса: " + (showHud ? "ВКЛ" : "ВЫКЛ")),
                btn -> {
                    showHud = !showHud;
                    btn.setMessage(Text.literal("HUD статуса: " + (showHud ? "ВКЛ" : "ВЫКЛ")));
                }
        ).dimensions(leftX, startY + 100, w, 20).build());

        // Spawn / Teleport button
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Заспавнить / Телепортировать ко мне"),
                btn -> {
                    saveAndSendConfig();
                    sendControl(ModPayloads.NpcControlPayload.ACTION_SPAWN_OR_TP);
                    this.close();
                }
        ).dimensions(leftX, startY + 128, w, 20).build());

        // Stop & Remove buttons side by side
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Стоп задачу"),
                btn -> {
                    sendControl(ModPayloads.NpcControlPayload.ACTION_STOP);
                    this.close();
                }
        ).dimensions(leftX, startY + 152, 126, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Убрать NPC"),
                btn -> {
                    sendControl(ModPayloads.NpcControlPayload.ACTION_REMOVE);
                    this.close();
                }
        ).dimensions(leftX + 134, startY + 152, 126, 20).build());

        // Save button
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("Сохранить и закрыть"),
                btn -> {
                    saveAndSendConfig();
                    this.close();
                }
        ).dimensions(leftX, startY + 180, w, 20).build());
    }

    private void saveAndSendConfig() {
        ModConfig.apiKey = apiKeyField.getText().trim();
        ModConfig.model = modelField.getText().isBlank() ? "gemini-4-hydrogen" : modelField.getText().trim();
        ModConfig.npcName = nameField.getText().isBlank() ? "Gemini" : nameField.getText().trim();
        ModConfig.respondAllChat = respondAllChat;
        ModConfig.showHud = showHud;
        ModConfig.save();

        if (ClientPlayNetworking.canSend(ModPayloads.ConfigUpdatePayload.ID)) {
            ClientPlayNetworking.send(new ModPayloads.ConfigUpdatePayload(
                    ModConfig.apiKey, ModConfig.model, ModConfig.npcName, ModConfig.respondAllChat, ModConfig.showHud
            ));
        }
    }

    private void sendControl(int action) {
        if (ClientPlayNetworking.canSend(ModPayloads.NpcControlPayload.ID)) {
            ClientPlayNetworking.send(new ModPayloads.NpcControlPayload(action));
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int centerX = this.width / 2;
        int startY = this.height / 2 - 102;
        int leftX = centerX - 130;

        context.drawCenteredTextWithShadow(this.textRenderer, this.title, centerX, startY - 16, 0xFFFFFFFF);
        context.drawTextWithShadow(this.textRenderer, "Gemini API Key (вставь через Ctrl+V):", leftX, startY + 1, 0xFFCCCCCC);
        context.drawTextWithShadow(this.textRenderer, "Модель:", leftX, startY + 37, 0xFFCCCCCC);
        context.drawTextWithShadow(this.textRenderer, "Имя NPC:", leftX + 158, startY + 37, 0xFFCCCCCC);
    }

    @Override
    public boolean shouldPause() {
        return true;
    }
}
