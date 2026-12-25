package com.gemininpc;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;

import java.util.UUID;

public class NpcManager {
    private static UUID activeNpcUuid = null;
    private static volatile boolean isThinking = false;

    public static void onServerStarted(MinecraftServer server) {
        activeNpcUuid = null;
        isThinking = false;
        GeminiApiClient.clearHistory();
    }

    public static void onServerStopping(MinecraftServer server) {
        activeNpcUuid = null;
        isThinking = false;
    }

    public static GeminiNpcEntity getActiveNpc(MinecraftServer server) {
        if (activeNpcUuid != null) {
            for (ServerWorld world : server.getWorlds()) {
                Entity entity = world.getEntity(activeNpcUuid);
                if (entity instanceof GeminiNpcEntity npc && npc.isAlive()) {
                    return npc;
                }
            }
        }
        // Fallback search in case world reloaded with existing NPC
        for (ServerWorld world : server.getWorlds()) {
            for (Entity entity : world.iterateEntities()) {
                if (entity instanceof GeminiNpcEntity npc && npc.isAlive()) {
                    activeNpcUuid = npc.getUuid();
                    return npc;
                }
            }
        }
        return null;
    }

    public static GeminiNpcEntity spawnOrTeleport(MinecraftServer server, ServerPlayerEntity player) {
        ServerWorld world = player.getEntityWorld();
        GeminiNpcEntity existing = getActiveNpc(server);

        if (existing != null) {
            if (existing.getEntityWorld() == world) {
                existing.requestTeleport(player.getX() + 1.5, player.getY(), player.getZ() + 1.5);
                existing.setOwner(player);
                existing.setCustomName(Text.literal(ModConfig.npcName));
                existing.setCustomNameVisible(true);
                broadcastNpcChat(server, "Я тут! Что делаем?");
                syncHudAll(server);
                return existing;
            } else {
                existing.discard();
            }
        }

        GeminiNpcEntity npc = new GeminiNpcEntity(GeminiNpcMod.GEMINI_NPC, world);
        npc.refreshPositionAndAngles(player.getX() + 1.5, player.getY(), player.getZ() + 1.5, player.getYaw(), 0.0f);
        npc.setOwner(player);
        npc.setCustomName(Text.literal(ModConfig.npcName));
        npc.setCustomNameVisible(true);
        world.spawnEntity(npc);

        activeNpcUuid = npc.getUuid();
        broadcastNpcChat(server, "Привет! Я в мире, погнали выживать :) Пиши мне прямо в обычный чат!");
        syncHudAll(server);
        return npc;
    }

    public static void removeNpc(MinecraftServer server) {
        GeminiNpcEntity npc = getActiveNpc(server);
        if (npc != null) {
            npc.discard();
            activeNpcUuid = null;
            broadcastSystem(server, ModConfig.npcName + " убран из мира.");
        }
        syncHudAll(server);
    }

    public static void stopNpc(MinecraftServer server, ServerPlayerEntity player) {
        GeminiNpcEntity npc = getActiveNpc(server);
        if (npc != null) {
            npc.applyCommand("STOP", "", 0, player);
            broadcastNpcChat(server, "Остановился, жду команд.");
        }
        syncHudAll(server);
    }

    public static void onPlayerChat(MinecraftServer server, ServerPlayerEntity sender, String message) {
        if (message == null || message.isBlank()) return;
        GeminiNpcEntity npc = getActiveNpc(server);
        if (npc == null) return;

        if (!ModConfig.respondAllChat) {
            String lower = message.toLowerCase();
            String nameLower = ModConfig.npcName.toLowerCase();
            if (!lower.contains(nameLower) && !lower.contains("гемини") && !lower.contains("джемини") && !lower.contains("бот")) {
                return;
            }
        }

        if (isThinking) {
            sender.sendMessage(Text.literal("§7[" + ModConfig.npcName + "] Секунду, ещё думаю над прошлым сообщением..."), false);
            return;
        }

        ServerWorld world = sender.getEntityWorld();
        if (npc.getEntityWorld() != world) {
            sender.sendMessage(Text.literal("§7[" + ModConfig.npcName + "] Я в другом измерении — нажми G чтобы телепортировать меня."), false);
            return;
        }

        isThinking = true;
        syncHudAll(server);

        String worldContext = WorldScanner.describeWorld(world, npc, sender);
        String playerName = sender.getName().getString();

        GeminiApiClient.askGemini(playerName, message, worldContext).thenAccept(decision -> {
            server.execute(() -> {
                isThinking = false;
                if (decision.error() != null) {
                    broadcastSystem(server, "§c" + decision.error());
                    syncHudAll(server);
                    return;
                }

                if (decision.reply() != null && !decision.reply().isBlank()) {
                    broadcastNpcChat(server, decision.reply());
                }

                GeminiNpcEntity currentNpc = getActiveNpc(server);
                if (currentNpc != null && decision.action() != null && !decision.action().equals("NONE")) {
                    currentNpc.applyCommand(decision.action(), decision.target(), decision.count(), sender);
                }
                syncHudAll(server);
            });
        });
    }

    public static void tick(MinecraftServer server) {
        if (server.getTicks() % 10 == 0) {
            syncHudAll(server);
        }
    }

    public static void broadcastNpcChat(MinecraftServer server, String msg) {
        server.getPlayerManager().broadcast(Text.literal("§b[" + ModConfig.npcName + "] §f" + msg), false);
    }

    public static void broadcastSystem(MinecraftServer server, String msg) {
        server.getPlayerManager().broadcast(Text.literal("§7[GeminiMod] §f" + msg), false);
    }

    public static void syncHudAll(MinecraftServer server) {
        GeminiNpcEntity npc = getActiveNpc(server);
        ModPayloads.HudSyncPayload payload = new ModPayloads.HudSyncPayload(
                npc != null,
                npc != null ? npc.getHealth() : 0f,
                npc != null ? npc.getMaxHealth() : 40f,
                npc != null ? npc.getStatusText() : "",
                isThinking,
                ModConfig.showHud
        );
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            ServerPlayNetworking.send(p, payload);
        }
    }

    public static void syncConfigAll(MinecraftServer server) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            syncConfigToPlayer(p);
        }
    }

    public static void syncConfigToPlayer(ServerPlayerEntity player) {
        ServerPlayNetworking.send(player, new ModPayloads.ConfigSyncPayload(
                ModConfig.apiKey,
                ModConfig.model,
                ModConfig.npcName,
                ModConfig.respondAllChat,
                ModConfig.showHud
        ));
    }
}
