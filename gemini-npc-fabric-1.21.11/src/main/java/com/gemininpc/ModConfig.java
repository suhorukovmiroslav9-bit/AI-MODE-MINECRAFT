package com.gemininpc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("gemininpc.json");

    public static String apiKey = "";
    public static String apiUrl = "https://generativelanguage.googleapis.com/v1beta/interactions";
    public static String model = "gemini-4-hydrogen";
    public static String npcName = "Gemini";
    public static boolean respondAllChat = true;
    public static boolean showHud = true;

    private static class ConfigData {
        String apiKey = "";
        String apiUrl = "https://generativelanguage.googleapis.com/v1beta/interactions";
        String model = "gemini-4-hydrogen";
        String npcName = "Gemini";
        boolean respondAllChat = true;
        boolean showHud = true;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            save();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH);
            ConfigData data = GSON.fromJson(json, ConfigData.class);
            if (data != null) {
                apiKey = data.apiKey != null ? data.apiKey.trim() : "";
                apiUrl = (data.apiUrl != null && !data.apiUrl.isBlank())
                        ? data.apiUrl.trim()
                        : "https://generativelanguage.googleapis.com/v1beta/interactions";
                model = (data.model != null && !data.model.isBlank())
                        ? data.model.trim()
                        : "gemini-4-hydrogen";
                npcName = (data.npcName != null && !data.npcName.isBlank())
                        ? data.npcName.trim()
                        : "Gemini";
                respondAllChat = data.respondAllChat;
                showHud = data.showHud;
            }
        } catch (IOException ignored) {
        }
    }

    public static void save() {
        ConfigData data = new ConfigData();
        data.apiKey = apiKey;
        data.apiUrl = apiUrl;
        data.model = model;
        data.npcName = npcName;
        data.respondAllChat = respondAllChat;
        data.showHud = showHud;
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(data));
        } catch (IOException ignored) {
        }
    }
}
