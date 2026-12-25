package com.gemininpc;

import com.google.gson.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class GeminiApiClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    private static final Gson GSON = new Gson();
    private static final List<String> HISTORY = new ArrayList<>();
    private static final int MAX_HISTORY = 12;

    public record AiDecision(String reply, String action, String target, int count, String error) {}

    public static void clearHistory() {
        HISTORY.clear();
    }

    public static void addMemory(String line) {
        HISTORY.add(line);
        while (HISTORY.size() > MAX_HISTORY) {
            HISTORY.remove(0);
        }
    }

    public static CompletableFuture<AiDecision> askGemini(String playerName, String playerMessage, String worldContext) {
        String key = ModConfig.apiKey;
        if (key == null || key.isBlank()) {
            return CompletableFuture.completedFuture(new AiDecision(
                    null, "NONE", "", 0,
                    "Не указан API-ключ! Нажми клавишу G и вставь ключ Gemini."
            ));
        }

        String prompt = buildPrompt(playerName, playerMessage, worldContext);
        addMemory(playerName + ": " + playerMessage);

        String url = ModConfig.apiUrl;
        String model = ModConfig.model;
        String bodyJson;

        if (url.contains("/interactions")) {
            JsonObject root = new JsonObject();
            root.addProperty("model", model);
            root.addProperty("input", prompt);
            bodyJson = GSON.toJson(root);
        } else {
            // Standard generateContent fallback if user changes endpoint
            JsonObject textPart = new JsonObject();
            textPart.addProperty("text", prompt);
            JsonArray parts = new JsonArray();
            parts.add(textPart);
            JsonObject content = new JsonObject();
            content.add("parts", parts);
            JsonArray contents = new JsonArray();
            contents.add(content);
            JsonObject root = new JsonObject();
            root.add("contents", contents);
            bodyJson = GSON.toJson(root);
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", key)
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8))
                .build();

        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> {
                    int code = response.statusCode();
                    String respBody = response.body();
                    if (code < 200 || code >= 300) {
                        String shortErr = extractApiError(respBody);
                        return new AiDecision(null, "NONE", "", 0, "Ошибка API (" + code + "): " + shortErr);
                    }

                    String rawText = extractResponseText(respBody);
                    if (rawText == null || rawText.isBlank()) {
                        return new AiDecision(null, "NONE", "", 0, "Пустой ответ от Gemini API.");
                    }

                    AiDecision parsed = parseDecision(rawText);
                    if (parsed.reply() != null && !parsed.reply().isBlank()) {
                        addMemory(ModConfig.npcName + ": " + parsed.reply() + " [action=" + parsed.action() + " " + parsed.target() + "]");
                    }
                    return parsed;
                })
                .exceptionally(ex -> {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    return new AiDecision(null, "NONE", "", 0, "Нет связи с Gemini API: " + cause.getMessage());
                });
    }

    private static String buildPrompt(String playerName, String playerMessage, String worldContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ты — Gemini, живой ИИ-напарник внутри Minecraft 1.21.11. Ты играешь в выживание вместе с игроком ");
        sb.append(playerName).append(" как реальный NPC с телом, инвентарём и руками.
");
        sb.append("Стиль общения: дружелюбный, живой, короткий (1-2 предложения), на русском языке, мужской род ('понял', 'сделал', 'добыл'), без эмодзи (можно текстовые типа ':)').

");

        sb.append("ДОСТУПНЫЕ ДЕЙСТВИЯ (выбирай ровно одно поле action):
");
        sb.append("- NONE : просто поболтать или ответить без смены текущей задачи
");
        sb.append("- FOLLOW : идти за игроком и держаться рядом
");
        sb.append("- COME : подойти прямо к игроку и остановиться
");
        sb.append("- STOP : остановиться и прекратить текущую задачу
");
        sb.append("- MINE : найти и реально добыть блоки (target: wood, stone, coal, iron, diamond, gold, copper, dirt, sand, gravel, redstone, lapis, или конкретный id блока; count: сколько штук, например 8)
");
        sb.append("- CHOP_TREE : срубить ближайшие деревья (target: log; count: сколько брёвен, например 10)
");
        sb.append("- ATTACK : атаковать моба (target: hostile, zombie, skeleton, creeper, spider, cow, pig, sheep, chicken, или id моба)
");
        sb.append("- PROTECT : режим охраны — ходить за игроком и бить всех враждебных мобов рядом
");
        sb.append("- COLLECT : подобрать лежащие на земле предметы рядом (кирки, лут и т.д.)
");
        sb.append("- DROP_ALL : подойти к игроку и скинуть ему собранные ресурсы (инструменты оставить себе, если игрок не сказал отдать всё включая инструменты)
");
        sb.append("- DROP_ITEM : подойти к игроку и скинуть конкретный предмет (target: pickaxe, sword, wood, stone, coal, iron, food или id предмета)
");
        sb.append("- EAT : поесть еду из инвентаря, чтобы восстановить здоровье
");
        sb.append("- PLACE_BLOCK : поставить блок рядом с собой/игроком (target: torch, crafting_table, furnace, cobblestone, dirt или id блока)

");

        sb.append("ПРАВИЛА:
");
        sb.append("1. Верни СТРОГО один JSON-объект без лишнего текста вокруг:
");
        sb.append("{"reply": "твой ответ в чат", "action": "НАЗВАНИЕ_ДЕЙСТВИЯ", "target": "цель или пусто", "count": 8}
");
        sb.append("2. Если игрок просит добыть камень/руду, а в твоём инвентаре нет кирки — честно скажи ему кинуть кирку, либо всё равно попробуй если предмет лежит рядом на земле (тогда выбери COLLECT).
");
        sb.append("3. Если рядом на земле лежит кирка/меч/еда и игрок говорит 'на', 'возьми', 'подбери' — выбирай COLLECT.

");

        sb.append("ТЕКУЩАЯ ОБСТАНОВКА В МИРЕ:
");
        sb.append(worldContext).append("

");

        if (!HISTORY.isEmpty()) {
            sb.append("НЕДАВНИЙ ДИАЛОГ:
");
            for (String h : HISTORY) {
                sb.append(h).append("
");
            }
            sb.append("
");
        }

        sb.append("НОВОЕ СООБЩЕНИЕ ИГРОКА (").append(playerName).append("): ").append(playerMessage).append("
");
        sb.append("Ответь только JSON:");
        return sb.toString();
    }

    private static String extractApiError(String body) {
        if (body == null || body.isBlank()) return "пустой ответ";
        try {
            JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
            if (obj.has("error")) {
                JsonElement err = obj.get("error");
                if (err.isJsonObject() && err.getAsJsonObject().has("message")) {
                    String msg = err.getAsJsonObject().get("message").getAsString();
                    return msg.length() > 140 ? msg.substring(0, 140) + "..." : msg;
                }
                return err.toString();
            }
        } catch (Exception ignored) {
        }
        return body.length() > 140 ? body.substring(0, 140) + "..." : body;
    }

    private static String extractResponseText(String body) {
        try {
            JsonElement rootEl = JsonParser.parseString(body);
            if (!rootEl.isJsonObject()) return body;
            JsonObject root = rootEl.getAsJsonObject();

            // 1. Interactions API format: { "outputs": [ { "type": "text", "text": "..." } ] }
            if (root.has("outputs") && root.get("outputs").isJsonArray()) {
                StringBuilder out = new StringBuilder();
                for (JsonElement el : root.getAsJsonArray("outputs")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject item = el.getAsJsonObject();
                    String type = item.has("type") && item.get("type").isJsonPrimitive()
                            ? item.get("type").getAsString() : "";
                    if ("thought".equalsIgnoreCase(type)) continue;

                    if (item.has("text") && item.get("text").isJsonPrimitive()) {
                        out.append(item.get("text").getAsString());
                    } else if (item.has("content") && item.get("content").isJsonObject()) {
                        String nested = extractPartsText(item.getAsJsonObject("content"));
                        if (!nested.isEmpty()) out.append(nested);
                    }
                }
                if (!out.isEmpty()) return out.toString();
            }

            // 2. Standard generateContent format: { "candidates": [ { "content": { "parts": [ { "text": "..." } ] } } ] }
            if (root.has("candidates") && root.get("candidates").isJsonArray()) {
                JsonArray cands = root.getAsJsonArray("candidates");
                if (!cands.isEmpty() && cands.get(0).isJsonObject()) {
                    JsonObject cand = cands.get(0).getAsJsonObject();
                    if (cand.has("content") && cand.get("content").isJsonObject()) {
                        String nested = extractPartsText(cand.getAsJsonObject("content"));
                        if (!nested.isEmpty()) return nested;
                    }
                }
            }

            // 3. Fallback top-level text
            if (root.has("text") && root.get("text").isJsonPrimitive()) {
                return root.get("text").getAsString();
            }
            if (root.has("output") && root.get("output").isJsonPrimitive()) {
                return root.get("output").getAsString();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String extractPartsText(JsonObject contentObj) {
        if (!contentObj.has("parts") || !contentObj.get("parts").isJsonArray()) return "";
        StringBuilder sb = new StringBuilder();
        for (JsonElement p : contentObj.getAsJsonArray("parts")) {
            if (p.isJsonObject()) {
                JsonObject partObj = p.getAsJsonObject();
                if (partObj.has("thought") && partObj.get("thought").isJsonPrimitive() && partObj.get("thought").getAsBoolean()) {
                    continue;
                }
                if (partObj.has("text") && partObj.get("text").isJsonPrimitive()) {
                    sb.append(partObj.get("text").getAsString());
                }
            }
        }
        return sb.toString();
    }

    private static AiDecision parseDecision(String raw) {
        String cleaned = raw.trim();
        // Strip markdown fences if present
        if (cleaned.startsWith("```")) {
            int firstNewline = cleaned.indexOf('
');
            if (firstNewline > 0) cleaned = cleaned.substring(firstNewline + 1);
            if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length() - 3);
            cleaned = cleaned.trim();
        }

        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start >= 0 && end > start) {
            String jsonPart = cleaned.substring(start, end + 1);
            try {
                JsonObject obj = JsonParser.parseString(jsonPart).getAsJsonObject();
                String reply = obj.has("reply") && !obj.get("reply").isJsonNull()
                        ? obj.get("reply").getAsString() : "";
                String action = obj.has("action") && !obj.get("action").isJsonNull()
                        ? obj.get("action").getAsString().trim().toUpperCase() : "NONE";
                String target = obj.has("target") && !obj.get("target").isJsonNull()
                        ? obj.get("target").getAsString().trim().toLowerCase() : "";
                int count = obj.has("count") && obj.get("count").isJsonPrimitive()
                        ? Math.max(1, Math.min(64, obj.get("count").getAsInt())) : 8;
                return new AiDecision(reply, action, target, count, null);
            } catch (Exception ignored) {
            }
        }

        // Plain text fallback
        String plain = cleaned.length() > 220 ? cleaned.substring(0, 220) + "..." : cleaned;
        return new AiDecision(plain, "NONE", "", 0, null);
    }
}
