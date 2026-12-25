package com.gemininpc;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public class ModPayloads {

    public record HudSyncPayload(boolean spawned, float health, float maxHealth, String status, boolean thinking, boolean showHud) implements CustomPayload {
        public static final CustomPayload.Id<HudSyncPayload> ID =
                new CustomPayload.Id<>(Identifier.of(GeminiNpcMod.MOD_ID, "hud_sync"));

        public static final PacketCodec<RegistryByteBuf, HudSyncPayload> CODEC = PacketCodec.tuple(
                PacketCodecs.BOOLEAN, HudSyncPayload::spawned,
                PacketCodecs.FLOAT, HudSyncPayload::health,
                PacketCodecs.FLOAT, HudSyncPayload::maxHealth,
                PacketCodecs.STRING, HudSyncPayload::status,
                PacketCodecs.BOOLEAN, HudSyncPayload::thinking,
                PacketCodecs.BOOLEAN, HudSyncPayload::showHud,
                HudSyncPayload::new
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    public record ConfigSyncPayload(String apiKey, String model, String npcName, boolean respondAllChat, boolean showHud) implements CustomPayload {
        public static final CustomPayload.Id<ConfigSyncPayload> ID =
                new CustomPayload.Id<>(Identifier.of(GeminiNpcMod.MOD_ID, "config_sync"));

        public static final PacketCodec<RegistryByteBuf, ConfigSyncPayload> CODEC = PacketCodec.tuple(
                PacketCodecs.STRING, ConfigSyncPayload::apiKey,
                PacketCodecs.STRING, ConfigSyncPayload::model,
                PacketCodecs.STRING, ConfigSyncPayload::npcName,
                PacketCodecs.BOOLEAN, ConfigSyncPayload::respondAllChat,
                PacketCodecs.BOOLEAN, ConfigSyncPayload::showHud,
                ConfigSyncPayload::new
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    public record ConfigUpdatePayload(String apiKey, String model, String npcName, boolean respondAllChat, boolean showHud) implements CustomPayload {
        public static final CustomPayload.Id<ConfigUpdatePayload> ID =
                new CustomPayload.Id<>(Identifier.of(GeminiNpcMod.MOD_ID, "config_update"));

        public static final PacketCodec<RegistryByteBuf, ConfigUpdatePayload> CODEC = PacketCodec.tuple(
                PacketCodecs.STRING, ConfigUpdatePayload::apiKey,
                PacketCodecs.STRING, ConfigUpdatePayload::model,
                PacketCodecs.STRING, ConfigUpdatePayload::npcName,
                PacketCodecs.BOOLEAN, ConfigUpdatePayload::respondAllChat,
                PacketCodecs.BOOLEAN, ConfigUpdatePayload::showHud,
                ConfigUpdatePayload::new
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    public record NpcControlPayload(int action) implements CustomPayload {
        public static final int ACTION_SPAWN_OR_TP = 0;
        public static final int ACTION_STOP = 1;
        public static final int ACTION_REMOVE = 2;

        public static final CustomPayload.Id<NpcControlPayload> ID =
                new CustomPayload.Id<>(Identifier.of(GeminiNpcMod.MOD_ID, "npc_control"));

        public static final PacketCodec<RegistryByteBuf, NpcControlPayload> CODEC = PacketCodec.tuple(
                PacketCodecs.VAR_INT, NpcControlPayload::action,
                NpcControlPayload::new
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }
}
