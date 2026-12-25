package com.gemininpc;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.command.DefaultPermissions;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public class GeminiNpcMod implements ModInitializer {
    public static final String MOD_ID = "gemininpc";

    public static final RegistryKey<EntityType<?>> GEMINI_NPC_KEY =
            RegistryKey.of(RegistryKeys.ENTITY_TYPE, Identifier.of(MOD_ID, "gemini_npc"));

    public static final EntityType<GeminiNpcEntity> GEMINI_NPC = Registry.register(
            Registries.ENTITY_TYPE,
            GEMINI_NPC_KEY,
            EntityType.Builder.create(GeminiNpcEntity::new, SpawnGroup.CREATURE)
                    .dimensions(0.6f, 1.8f)
                    .maxTrackingRange(10)
                    .build(GEMINI_NPC_KEY)
    );

    @Override
    public void onInitialize() {
        ModConfig.load();
        FabricDefaultAttributeRegistry.register(GEMINI_NPC, GeminiNpcEntity.createNpcAttributes());

        PayloadTypeRegistry.playS2C().register(ModPayloads.HudSyncPayload.ID, ModPayloads.HudSyncPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(ModPayloads.ConfigSyncPayload.ID, ModPayloads.ConfigSyncPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(ModPayloads.ConfigUpdatePayload.ID, ModPayloads.ConfigUpdatePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(ModPayloads.NpcControlPayload.ID, ModPayloads.NpcControlPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ModPayloads.ConfigUpdatePayload.ID, (payload, context) -> {
            context.server().execute(() -> {
                if (!context.server().isSingleplayer()
                        && !context.player().getPermissions().hasPermission(DefaultPermissions.ADMINS)) {
                    return;
                }
                ModConfig.apiKey = payload.apiKey().trim();
                ModConfig.model = payload.model().isBlank() ? "gemini-4-hydrogen" : payload.model().trim();
                ModConfig.npcName = payload.npcName().isBlank() ? "Gemini" : payload.npcName().trim();
                ModConfig.respondAllChat = payload.respondAllChat();
                ModConfig.showHud = payload.showHud();
                ModConfig.save();
                NpcManager.syncConfigAll(context.server());
                NpcManager.syncHudAll(context.server());
            });
        });

        ServerPlayNetworking.registerGlobalReceiver(ModPayloads.NpcControlPayload.ID, (payload, context) -> {
            context.server().execute(() -> {
                if (!context.server().isSingleplayer()
                        && !context.player().getPermissions().hasPermission(DefaultPermissions.ADMINS)) {
                    return;
                }
                switch (payload.action()) {
                    case ModPayloads.NpcControlPayload.ACTION_SPAWN_OR_TP ->
                            NpcManager.spawnOrTeleport(context.server(), context.player());
                    case ModPayloads.NpcControlPayload.ACTION_STOP ->
                            NpcManager.stopNpc(context.server(), context.player());
                    case ModPayloads.NpcControlPayload.ACTION_REMOVE ->
                            NpcManager.removeNpc(context.server());
                }
            });
        });

        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String text = message.getContent().getString();
            NpcManager.onPlayerChat(sender.getEntityWorld().getServer(), sender, text);
        });

        ServerLifecycleEvents.SERVER_STARTED.register(NpcManager::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(NpcManager::onServerStopping);
        ServerTickEvents.END_SERVER_TICK.register(NpcManager::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            NpcManager.syncConfigToPlayer(handler.getPlayer());
            NpcManager.syncHudAll(server);
        });

        registerCommands();
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(CommandManager.literal("gemini")
                    .then(CommandManager.literal("spawn").executes(ctx -> {
                        ServerPlayerEntity player = ctx.getSource().getPlayerOrThrow();
                        NpcManager.spawnOrTeleport(ctx.getSource().getServer(), player);
                        return 1;
                    }))
                    .then(CommandManager.literal("remove").executes(ctx -> {
                        NpcManager.removeNpc(ctx.getSource().getServer());
                        return 1;
                    }))
                    .then(CommandManager.literal("stop").executes(ctx -> {
                        ServerPlayerEntity player = ctx.getSource().getPlayerOrThrow();
                        NpcManager.stopNpc(ctx.getSource().getServer(), player);
                        return 1;
                    }))
                    .then(CommandManager.literal("inv").executes(ctx -> {
                        GeminiNpcEntity npc = NpcManager.getActiveNpc(ctx.getSource().getServer());
                        if (npc == null) {
                            ctx.getSource().sendFeedback(() -> Text.literal("§7Gemini сейчас не в мире."), false);
                        } else {
                            ctx.getSource().sendFeedback(() -> Text.literal("§b[Инвентарь " + ModConfig.npcName + "] §f" + npc.getInventorySummary()), false);
                        }
                        return 1;
                    }))
                    .then(CommandManager.literal("key")
                            .then(CommandManager.argument("api_key", StringArgumentType.greedyString()).executes(ctx -> {
                                ModConfig.apiKey = StringArgumentType.getString(ctx, "api_key").trim();
                                ModConfig.save();
                                NpcManager.syncConfigAll(ctx.getSource().getServer());
                                ctx.getSource().sendFeedback(() -> Text.literal("§aAPI-ключ Gemini сохранён!"), false);
                                return 1;
                            })))
            );
        });
    }
}
