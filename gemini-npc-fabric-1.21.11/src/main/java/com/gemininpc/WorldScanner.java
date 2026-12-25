package com.gemininpc;

import net.minecraft.block.BlockState;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

import java.util.*;

public class WorldScanner {

    public static String describeWorld(ServerWorld world, GeminiNpcEntity npc, ServerPlayerEntity player) {
        StringBuilder sb = new StringBuilder();

        double dist = npc.distanceTo(player);
        sb.append(String.format("Игрок %s: HP=%.0f/20, голод=%d/20, в руке=%s, дистанция до тебя=%.1f блоков.
",
                player.getName().getString(),
                player.getHealth(),
                player.getHungerManager().getFoodLevel(),
                itemId(player.getMainHandStack()),
                dist));

        sb.append(String.format("Ты (%s): HP=%.0f/%.0f, текущая задача=%s, в руке=%s.
",
                ModConfig.npcName,
                npc.getHealth(),
                npc.getMaxHealth(),
                npc.getStatusText(),
                itemId(npc.getMainHandStack())));

        // NPC inventory summary
        sb.append("Твой инвентарь: ").append(npc.getInventorySummary()).append("
");

        // Time of day
        long timeOfDay = world.getTimeOfDay() % 24000L;
        String timeStr = (timeOfDay < 12000) ? "день" : (timeOfDay < 13500 ? "закат" : "ночь");
        sb.append("Время суток: ").append(timeStr);
        if (world.isRaining()) sb.append(", идёт дождь");
        sb.append(".
");

        // Nearby dropped items
        List<ItemEntity> dropped = world.getEntitiesByClass(
                ItemEntity.class, npc.getBoundingBox().expand(14.0),
                e -> e.isAlive() && !e.getStack().isEmpty()
        );
        if (!dropped.isEmpty()) {
            sb.append("Предметы на земле рядом: ");
            int shown = 0;
            for (ItemEntity item : dropped) {
                if (shown >= 8) break;
                if (shown > 0) sb.append(", ");
                sb.append(itemId(item.getStack())).append(" x").append(item.getStack().getCount());
                shown++;
            }
            sb.append(".
");
        }

        // Nearby mobs
        List<LivingEntity> mobs = world.getEntitiesByClass(
                LivingEntity.class, npc.getBoundingBox().expand(18.0),
                e -> e != npc && e.isAlive() && !(e instanceof PlayerEntity)
        );
        if (!mobs.isEmpty()) {
            mobs.sort(Comparator.comparingDouble(npc::distanceTo));
            sb.append("Мобы рядом: ");
            int shown = 0;
            for (LivingEntity mob : mobs) {
                if (shown >= 8) break;
                if (shown > 0) sb.append(", ");
                String typeId = Registries.ENTITY_TYPE.getId(mob.getType()).getPath();
                sb.append(typeId).append(mob instanceof HostileEntity ? "(враг)" : "")
                        .append(" ").append((int) npc.distanceTo(mob)).append("м");
                shown++;
            }
            sb.append(".
");
        }

        // Nearby notable blocks (sampled within 12 blocks)
        Map<String, Integer> blockCounts = new HashMap<>();
        BlockPos center = npc.getBlockPos();
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int dx = -12; dx <= 12; dx += 2) {
            for (int dz = -12; dz <= 12; dz += 2) {
                for (int dy = -4; dy <= 6; dy += 2) {
                    pos.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    BlockState state = world.getBlockState(pos);
                    if (state.isAir()) continue;
                    String id = Registries.BLOCK.getId(state.getBlock()).getPath();
                    if (isInterestingBlock(id)) {
                        blockCounts.merge(id, 1, Integer::sum);
                    }
                }
            }
        }
        if (!blockCounts.isEmpty()) {
            List<Map.Entry<String, Integer>> sorted = new ArrayList<>(blockCounts.entrySet());
            sorted.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            sb.append("Блоки вокруг тебя: ");
            for (int i = 0; i < Math.min(10, sorted.size()); i++) {
                if (i > 0) sb.append(", ");
                sb.append(sorted.get(i).getKey());
            }
            sb.append(".");
        }

        return sb.toString();
    }

    private static boolean isInterestingBlock(String id) {
        return id.contains("log") || id.contains("ore") || id.equals("stone") || id.equals("deepslate")
                || id.equals("cobblestone") || id.equals("dirt") || id.equals("grass_block")
                || id.equals("sand") || id.equals("gravel") || id.equals("water") || id.equals("lava")
                || id.equals("crafting_table") || id.equals("furnace") || id.equals("chest")
                || id.contains("planks") || id.equals("obsidian");
    }

    private static String itemId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "пусто";
        return Registries.ITEM.getId(stack.getItem()).getPath();
    }
}
