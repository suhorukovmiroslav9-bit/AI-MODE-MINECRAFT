package com.gemininpc;

import net.minecraft.block.BlockState;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.*;

public class GeminiNpcEntity extends PathAwareEntity {

    public enum TaskType {
        IDLE,
        FOLLOW,
        COME,
        MINE,
        ATTACK,
        PROTECT,
        COLLECT,
        DROP_ITEMS,
        PLACE_BLOCK
    }

    private final SimpleInventory inventory = new SimpleInventory(27);
    private UUID ownerUuid;

    private TaskType currentTask = TaskType.FOLLOW;
    private String taskTarget = "";
    private int targetCount = 8;
    private int completedCount = 0;
    private boolean dropEverything = false;

    private BlockPos miningPos = null;
    private int miningProgressTicks = 0;
    private int miningTotalTicks = 20;
    private int pathStuckTicks = 0;
    private double lastDistToTarget = 999.0;
    private final Set<Long> unreachableBlocks = new HashSet<>();

    private int attackCooldown = 0;
    private int dropCooldown = 0;
    private int eatCooldown = 0;
    private int tickCounter = 0;
    private boolean warnedNoTool = false;

    public GeminiNpcEntity(EntityType<? extends PathAwareEntity> entityType, World world) {
        super(entityType, world);
        this.setPersistent();
        this.setCanPickUpLoot(false);
    }

    public static DefaultAttributeContainer.Builder createNpcAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.MAX_HEALTH, 40.0)
                .add(EntityAttributes.MOVEMENT_SPEED, 0.34)
                .add(EntityAttributes.ATTACK_DAMAGE, 4.0)
                .add(EntityAttributes.FOLLOW_RANGE, 48.0);
    }

    @Override
    protected void initGoals() {
        this.goalSelector.add(0, new SwimGoal(this));
    }

    public void setOwner(ServerPlayerEntity player) {
        this.ownerUuid = player.getUuid();
    }

    public SimpleInventory getNpcInventory() {
        return inventory;
    }

    public String getStatusText() {
        return switch (currentTask) {
            case IDLE -> "Ждёт команд";
            case FOLLOW -> "Идёт за тобой";
            case COME -> "Подходит к тебе";
            case MINE -> "Добывает " + (taskTarget.isEmpty() ? "блоки" : taskTarget) + " (" + completedCount + "/" + targetCount + ")";
            case ATTACK -> "Атакует " + (taskTarget.isEmpty() ? "мобов" : taskTarget);
            case PROTECT -> "Охраняет тебя";
            case COLLECT -> "Собирает предметы";
            case DROP_ITEMS -> "Несёт тебе лут";
            case PLACE_BLOCK -> "Ставит блок";
        };
    }

    public String getInventorySummary() {
        Map<String, Integer> map = new LinkedHashMap<>();
        ItemStack main = this.getMainHandStack();
        if (!main.isEmpty()) {
            map.merge(Registries.ITEM.getId(main.getItem()).getPath(), main.getCount(), Integer::sum);
        }
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack st = inventory.getStack(i);
            if (!st.isEmpty()) {
                map.merge(Registries.ITEM.getId(st.getItem()).getPath(), st.getCount(), Integer::sum);
            }
        }
        if (map.isEmpty()) return "пусто";
        StringBuilder sb = new StringBuilder();
        int idx = 0;
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            if (idx > 0) sb.append(", ");
            sb.append(e.getKey()).append(" x").append(e.getValue());
            idx++;
        }
        return sb.toString();
    }

    public void applyCommand(String action, String target, int count, ServerPlayerEntity requester) {
        if (requester != null) {
            this.ownerUuid = requester.getUuid();
        }
        clearMiningState();
        this.unreachableBlocks.clear();
        this.warnedNoTool = false;
        this.completedCount = 0;
        this.targetCount = Math.max(1, Math.min(64, count));
        this.taskTarget = target != null ? target.trim().toLowerCase() : "";

        switch (action) {
            case "FOLLOW" -> this.currentTask = TaskType.FOLLOW;
            case "COME" -> this.currentTask = TaskType.COME;
            case "STOP" -> {
                this.currentTask = TaskType.IDLE;
                this.getNavigation().stop();
            }
            case "MINE" -> this.currentTask = TaskType.MINE;
            case "CHOP_TREE" -> {
                this.currentTask = TaskType.MINE;
                if (this.taskTarget.isEmpty()) this.taskTarget = "log";
            }
            case "ATTACK" -> this.currentTask = TaskType.ATTACK;
            case "PROTECT" -> this.currentTask = TaskType.PROTECT;
            case "COLLECT" -> this.currentTask = TaskType.COLLECT;
            case "DROP_ALL" -> {
                this.currentTask = TaskType.DROP_ITEMS;
                this.dropEverything = true;
                this.taskTarget = "";
            }
            case "DROP_ITEM" -> {
                this.currentTask = TaskType.DROP_ITEMS;
                this.dropEverything = false;
            }
            case "EAT" -> {
                if (this.getEntityWorld() instanceof ServerWorld sw) {
                    if (!tryEatFood(sw)) {
                        sayToOwner(sw, "У меня нет еды в инвентаре!");
                    }
                }
            }
            case "PLACE_BLOCK" -> this.currentTask = TaskType.PLACE_BLOCK;
            default -> {
                // NONE: keep doing whatever was active
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (this.getEntityWorld() instanceof ServerWorld serverWorld) {
            tickServerAi(serverWorld);
        }
    }

    private void tickServerAi(ServerWorld world) {
        tickCounter++;
        if (attackCooldown > 0) attackCooldown--;
        if (dropCooldown > 0) dropCooldown--;
        if (eatCooldown > 0) eatCooldown--;

        // Always update custom name if changed in config
        if (tickCounter % 40 == 0) {
            String desired = ModConfig.npcName;
            if (!this.hasCustomName() || !this.getCustomName().getString().equals(desired)) {
                this.setCustomName(Text.literal(desired));
                this.setCustomNameVisible(true);
            }
        }

        // Auto-eat when injured
        if (this.getHealth() < this.getMaxHealth() * 0.6f && eatCooldown <= 0) {
            tryEatFood(world);
        }

        // Passive item pickup (e.g. player throws pickaxe/sword/food at Gemini)
        if (dropCooldown <= 0 && tickCounter % 4 == 0) {
            pickupNearbyItems(world, 2.3, currentTask != TaskType.MINE);
        }

        ServerPlayerEntity owner = findOwner(world);

        // Self-defense if hit recently and not busy attacking
        LivingEntity attacker = this.getAttacker();
        if (attacker != null && attacker.isAlive() && !(attacker instanceof PlayerEntity) && this.distanceTo(attacker) < 10.0) {
            if (currentTask == TaskType.IDLE || currentTask == TaskType.FOLLOW) {
                fightTarget(world, attacker);
                return;
            }
        }

        switch (currentTask) {
            case IDLE -> {
                if (owner != null && this.distanceTo(owner) < 8.0) {
                    this.getLookControl().lookAt(owner, 30.0f, 30.0f);
                }
            }
            case FOLLOW -> tickFollow(world, owner, false);
            case COME -> tickFollow(world, owner, true);
            case PROTECT -> tickProtect(world, owner);
            case COLLECT -> tickCollect(world);
            case MINE -> tickMine(world);
            case ATTACK -> tickAttack(world);
            case DROP_ITEMS -> tickDropItems(world, owner);
            case PLACE_BLOCK -> tickPlaceBlock(world, owner);
        }
    }

    private void tickFollow(ServerWorld world, ServerPlayerEntity owner, boolean stopOnArrival) {
        if (owner == null) return;
        double dist = this.distanceTo(owner);

        if (dist > 40.0) {
            this.requestTeleport(owner.getX() + 1.5, owner.getY(), owner.getZ() + 1.5);
            this.getNavigation().stop();
            return;
        }

        if (dist > 3.0) {
            double speed = dist > 9.0 ? 1.3 : 1.05;
            this.setSprinting(dist > 9.0);
            if (tickCounter % 5 == 0) {
                this.getNavigation().startMovingTo(owner, speed);
            }
        } else {
            this.setSprinting(false);
            this.getNavigation().stop();
            this.getLookControl().lookAt(owner, 30.0f, 30.0f);
            if (stopOnArrival) {
                this.currentTask = TaskType.IDLE;
            }
        }
    }

    private void tickProtect(ServerWorld world, ServerPlayerEntity owner) {
        Entity anchor = owner != null ? owner : this;
        List<HostileEntity> threats = world.getEntitiesByClass(
                HostileEntity.class, anchor.getBoundingBox().expand(12.0),
                Entity::isAlive
        );
        if (!threats.isEmpty()) {
            threats.sort(Comparator.comparingDouble(this::distanceTo));
            fightTarget(world, threats.get(0));
        } else {
            tickFollow(world, owner, false);
        }
    }

    private void tickCollect(ServerWorld world) {
        if (pickupNearbyItems(world, 2.5, true)) {
            return;
        }
        List<ItemEntity> items = world.getEntitiesByClass(
                ItemEntity.class, this.getBoundingBox().expand(18.0),
                e -> e.isAlive() && !e.getStack().isEmpty()
        );
        if (items.isEmpty()) {
            this.getNavigation().stop();
            this.currentTask = TaskType.FOLLOW;
            return;
        }
        items.sort(Comparator.comparingDouble(this::distanceTo));
        ItemEntity target = items.get(0);
        this.getLookControl().lookAt(target, 30.0f, 30.0f);
        this.getNavigation().startMovingTo(target, 1.25);
    }

    private void tickMine(ServerWorld world) {
        if (completedCount >= targetCount) {
            clearMiningState();
            sayToOwner(world, "Готово! Добыто: " + completedCount + " шт. :)");
            this.currentTask = TaskType.FOLLOW;
            return;
        }

        // First pick up any fresh drops right next to us
        if (tickCounter % 6 == 0) {
            pickupNearbyItems(world, 3.2, false);
        }

        // Validate current target block
        if (miningPos != null) {
            BlockState st = world.getBlockState(miningPos);
            if (st.isAir() || !matchesBlockKeyword(st, taskTarget)) {
                clearMiningState();
            }
        }

        // Search for new target block
        if (miningPos == null) {
            miningPos = findNearestMatchingBlock(world, taskTarget, 22);
            if (miningPos == null) {
                if (completedCount > 0) {
                    sayToOwner(world, "Больше не вижу рядом '" + taskTarget + "'. Успел добыть " + completedCount + " шт.");
                } else {
                    sayToOwner(world, "Не нашёл рядом блоков '" + taskTarget + "'. Подойди ближе к ним.");
                }
                this.currentTask = TaskType.FOLLOW;
                return;
            }
            miningProgressTicks = 0;
            pathStuckTicks = 0;
            lastDistToTarget = 999.0;
        }

        Vec3d center = Vec3d.ofCenter(miningPos);
        double distSq = this.squaredDistanceTo(center);

        if (distSq > 16.0) { // > 4 blocks away
            if (tickCounter % 8 == 0) {
                this.getNavigation().startMovingTo(center.x, center.y, center.z, 1.15);
            }
            if (distSq < lastDistToTarget - 0.5) {
                lastDistToTarget = distSq;
                pathStuckTicks = 0;
            } else {
                pathStuckTicks++;
            }
            if (pathStuckTicks > 80) {
                unreachableBlocks.add(miningPos.asLong());
                clearMiningState();
            }
            return;
        }

        // Within mining reach!
        this.getNavigation().stop();
        this.getLookControl().lookAt(center.x, center.y, center.z);

        BlockState state = world.getBlockState(miningPos);
        equipBestToolFor(state);

        ItemStack held = this.getMainHandStack();
        if (state.isToolRequired() && !held.isSuitableFor(state)) {
            if (!warnedNoTool) {
                warnedNoTool = true;
                sayToOwner(world, "У меня нет подходящей кирки для этого блока! Кинь мне кирку на землю.");
            }
            clearMiningState();
            this.currentTask = TaskType.FOLLOW;
            return;
        }

        float hardness = state.getHardness(world, miningPos);
        if (hardness < 0) {
            unreachableBlocks.add(miningPos.asLong());
            clearMiningState();
            return;
        }

        float speed = Math.max(1.0f, held.getMiningSpeedMultiplier(state));
        miningTotalTicks = Math.max(6, Math.min(70, (int) Math.ceil((hardness * 28.0f) / speed)));

        miningProgressTicks++;
        if (miningProgressTicks % 5 == 0) {
            this.swingHand(Hand.MAIN_HAND);
        }

        int stage = Math.min(9, (int) ((miningProgressTicks * 10.0f) / miningTotalTicks));
        world.setBlockBreakingInfo(this.getId(), miningPos, stage);

        if (miningProgressTicks >= miningTotalTicks) {
            BlockPos brokenPos = miningPos;
            world.setBlockBreakingInfo(this.getId(), brokenPos, -1);
            world.breakBlock(brokenPos, true, this);
            damageHeldTool();
            completedCount++;
            miningPos = null;
            miningProgressTicks = 0;

            // Walk briefly toward dropped item
            this.getNavigation().startMovingTo(brokenPos.getX() + 0.5, brokenPos.getY(), brokenPos.getZ() + 0.5, 1.1);
            pickupNearbyItems(world, 3.8, false);
        }
    }

    private void tickAttack(ServerWorld world) {
        List<LivingEntity> candidates = world.getEntitiesByClass(
                LivingEntity.class, this.getBoundingBox().expand(24.0),
                e -> e != this && e.isAlive() && !(e instanceof PlayerEntity) && matchesMobKeyword(e, taskTarget)
        );
        if (candidates.isEmpty()) {
            sayToOwner(world, "Целей рядом больше нет.");
            this.currentTask = TaskType.FOLLOW;
            return;
        }
        candidates.sort(Comparator.comparingDouble(this::distanceTo));
        fightTarget(world, candidates.get(0));
    }

    private void fightTarget(ServerWorld world, LivingEntity target) {
        equipBestWeapon();
        this.getLookControl().lookAt(target, 30.0f, 30.0f);
        double dist = this.distanceTo(target);

        if (dist > 2.8) {
            this.setSprinting(true);
            if (tickCounter % 4 == 0) {
                this.getNavigation().startMovingTo(target, 1.3);
            }
        } else {
            this.setSprinting(false);
            this.getNavigation().stop();
            if (attackCooldown <= 0) {
                this.swingHand(Hand.MAIN_HAND);
                float dmg = getWeaponDamage(this.getMainHandStack());
                target.damage(world, this.getDamageSources().mobAttack(this), dmg);
                damageHeldTool();
                attackCooldown = 13;
            }
        }
    }

    private void tickDropItems(ServerWorld world, ServerPlayerEntity owner) {
        if (owner == null) {
            this.currentTask = TaskType.IDLE;
            return;
        }
        double dist = this.distanceTo(owner);
        if (dist > 3.2) {
            if (tickCounter % 5 == 0) {
                this.getNavigation().startMovingTo(owner, 1.2);
            }
            return;
        }

        this.getNavigation().stop();
        this.getLookControl().lookAt(owner, 30.0f, 30.0f);

        int droppedStacks = 0;
        dropCooldown = 45;

        // Check main hand if specifically requested
        ItemStack main = this.getMainHandStack();
        if (!main.isEmpty() && shouldDropStack(main)) {
            throwStackTo(world, owner, main.copy());
            this.equipStack(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            droppedStacks++;
        }

        for (int i = 0; i < inventory.size(); i++) {
            ItemStack stack = inventory.getStack(i);
            if (stack.isEmpty()) continue;
            if (shouldDropStack(stack)) {
                throwStackTo(world, owner, stack.copy());
                inventory.setStack(i, ItemStack.EMPTY);
                droppedStacks++;
            }
        }

        if (droppedStacks > 0) {
            this.swingHand(Hand.MAIN_HAND);
            sayToOwner(world, "Держи, скинул тебе всё!");
        } else {
            sayToOwner(world, "У меня нет таких предметов в инвентаре.");
        }
        this.currentTask = TaskType.FOLLOW;
    }

    private boolean shouldDropStack(ItemStack stack) {
        if (dropEverything) {
            // Keep tools/weapons unless specifically asked via DROP_ITEM
            return !isToolOrWeapon(stack);
        }
        if (taskTarget.isEmpty()) return true;
        String id = Registries.ITEM.getId(stack.getItem()).getPath();
        return matchesItemKeyword(id, stack, taskTarget);
    }

    private void throwStackTo(ServerWorld world, ServerPlayerEntity target, ItemStack stack) {
        ItemEntity item = new ItemEntity(world, this.getX(), this.getEyeY() - 0.25, this.getZ(), stack);
        item.setPickupDelay(15);
        Vec3d dir = target.getEyePos().subtract(this.getEyePos()).normalize();
        item.setVelocity(dir.x * 0.3, 0.2, dir.z * 0.3);
        world.spawnEntity(item);
    }

    private void tickPlaceBlock(ServerWorld world, ServerPlayerEntity owner) {
        int slot = findBlockSlot(taskTarget);
        ItemStack chosen = ItemStack.EMPTY;
        boolean fromHand = false;

        if (!this.getMainHandStack().isEmpty() && this.getMainHandStack().getItem() instanceof BlockItem
                && (taskTarget.isEmpty() || matchesItemKeyword(Registries.ITEM.getId(this.getMainHandStack().getItem()).getPath(), this.getMainHandStack(), taskTarget))) {
            chosen = this.getMainHandStack();
            fromHand = true;
        } else if (slot >= 0) {
            swapWithMainHand(slot);
            chosen = this.getMainHandStack();
            fromHand = true;
        }

        if (chosen.isEmpty() || !(chosen.getItem() instanceof BlockItem blockItem)) {
            sayToOwner(world, "У меня нет такого блока в инвентаре!");
            this.currentTask = TaskType.FOLLOW;
            return;
        }

        BlockPos placePos = findPlaceableSpot(world, owner != null ? owner.getBlockPos() : this.getBlockPos());
        if (placePos == null) {
            sayToOwner(world, "Некуда поставить блок рядом.");
            this.currentTask = TaskType.FOLLOW;
            return;
        }

        this.getLookControl().lookAt(placePos.getX() + 0.5, placePos.getY() + 0.5, placePos.getZ() + 0.5);
        this.swingHand(Hand.MAIN_HAND);
        world.setBlockState(placePos, blockItem.getBlock().getDefaultState());
        world.playSound(null, placePos, SoundEvents.BLOCK_STONE_PLACE, SoundCategory.BLOCKS, 0.8f, 1.0f);
        if (fromHand) {
            chosen.decrement(1);
        }
        this.currentTask = TaskType.FOLLOW;
    }

    private BlockPos findPlaceableSpot(ServerWorld world, BlockPos center) {
        int[][] offsets = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {2, 0}, {-2, 0}, {0, 2}, {0, -2}};
        for (int[] off : offsets) {
            BlockPos p = center.add(off[0], 0, off[1]);
            if (world.getBlockState(p).isAir() && !world.getBlockState(p.down()).isAir()) {
                return p;
            }
        }
        return null;
    }

    private boolean pickupNearbyItems(ServerWorld world, double range, boolean announceTools) {
        List<ItemEntity> items = world.getEntitiesByClass(
                ItemEntity.class, this.getBoundingBox().expand(range),
                e -> e.isAlive() && !e.getStack().isEmpty()
        );
        boolean pickedAny = false;
        for (ItemEntity itemEntity : items) {
            ItemStack stack = itemEntity.getStack();
            ItemStack original = stack.copy();

            // Try auto-equipping armor first
            if (tryAutoEquipArmor(stack)) {
                itemEntity.discard();
                world.playSound(null, this.getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.7f, 1.2f);
                if (announceTools) {
                    sayToOwner(world, "Надел: " + original.getName().getString());
                }
                pickedAny = true;
                continue;
            }

            // Put into main hand if empty and it's a tool/weapon
            if (this.getMainHandStack().isEmpty() && isToolOrWeapon(stack)) {
                this.equipStack(EquipmentSlot.MAINHAND, stack.copy());
                itemEntity.discard();
                world.playSound(null, this.getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.7f, 1.2f);
                if (announceTools) {
                    sayToOwner(world, "Взял в руку: " + original.getName().getString());
                }
                pickedAny = true;
                continue;
            }

            ItemStack leftover = inventory.addStack(stack.copy());
            if (leftover.getCount() < stack.getCount()) {
                if (leftover.isEmpty()) {
                    itemEntity.discard();
                } else {
                    itemEntity.setStack(leftover);
                }
                world.playSound(null, this.getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.7f, 1.2f);
                if (announceTools && isToolOrWeapon(original)) {
                    sayToOwner(world, "Подобрал: " + original.getName().getString());
                }
                pickedAny = true;
            }
        }
        return pickedAny;
    }

    private boolean tryAutoEquipArmor(ItemStack stack) {
        EquipmentSlot slot = null;
        if (stack.isIn(ItemTags.HEAD_ARMOR)) slot = EquipmentSlot.HEAD;
        else if (stack.isIn(ItemTags.CHEST_ARMOR)) slot = EquipmentSlot.CHEST;
        else if (stack.isIn(ItemTags.LEG_ARMOR)) slot = EquipmentSlot.LEGS;
        else if (stack.isIn(ItemTags.FOOT_ARMOR)) slot = EquipmentSlot.FEET;

        if (slot != null && this.getEquippedStack(slot).isEmpty()) {
            this.equipStack(slot, stack.copy());
            return true;
        }
        return false;
    }

    private boolean tryEatFood(ServerWorld world) {
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack st = inventory.getStack(i);
            if (!st.isEmpty() && st.contains(DataComponentTypes.FOOD)) {
                st.decrement(1);
                this.heal(8.0f);
                world.playSound(null, this.getBlockPos(), SoundEvents.ENTITY_PLAYER_BURP, SoundCategory.NEUTRAL, 0.7f, 1.0f);
                eatCooldown = 40;
                return true;
            }
        }
        return false;
    }

    private void equipBestToolFor(BlockState state) {
        float bestSpeed = this.getMainHandStack().getMiningSpeedMultiplier(state);
        int bestSlot = -1;
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack st = inventory.getStack(i);
            if (st.isEmpty()) continue;
            float sp = st.getMiningSpeedMultiplier(state);
            if (sp > bestSpeed) {
                bestSpeed = sp;
                bestSlot = i;
            }
        }
        if (bestSlot >= 0) {
            swapWithMainHand(bestSlot);
        }
    }

    private void equipBestWeapon() {
        float bestDmg = getWeaponDamage(this.getMainHandStack());
        int bestSlot = -1;
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack st = inventory.getStack(i);
            if (st.isEmpty()) continue;
            float dmg = getWeaponDamage(st);
            if (dmg > bestDmg) {
                bestDmg = dmg;
                bestSlot = i;
            }
        }
        if (bestSlot >= 0) {
            swapWithMainHand(bestSlot);
        }
    }

    private void swapWithMainHand(int slot) {
        ItemStack hand = this.getMainHandStack().copy();
        ItemStack fromInv = inventory.getStack(slot).copy();
        this.equipStack(EquipmentSlot.MAINHAND, fromInv);
        inventory.setStack(slot, hand);
    }

    private float getWeaponDamage(ItemStack stack) {
        if (stack.isEmpty()) return 3.0f;
        String id = Registries.ITEM.getId(stack.getItem()).getPath();
        float bonus = 0.0f;
        if (stack.isIn(ItemTags.SWORDS)) bonus = 4.0f;
        else if (stack.isIn(ItemTags.AXES)) bonus = 4.5f;
        else if (stack.isIn(ItemTags.PICKAXES)) bonus = 2.0f;
        else return 3.0f;

        if (id.contains("netherite")) return 4.0f + bonus;
        if (id.contains("diamond")) return 3.5f + bonus;
        if (id.contains("iron")) return 2.5f + bonus;
        if (id.contains("stone")) return 1.5f + bonus;
        return 1.0f + bonus;
    }

    private boolean isToolOrWeapon(ItemStack stack) {
        return stack.isIn(ItemTags.PICKAXES) || stack.isIn(ItemTags.AXES)
                || stack.isIn(ItemTags.SHOVELS) || stack.isIn(ItemTags.SWORDS)
                || stack.isIn(ItemTags.HOES);
    }

    private void damageHeldTool() {
        ItemStack tool = this.getMainHandStack();
        if (tool.isDamageable()) {
            int next = tool.getDamage() + 1;
            if (next >= tool.getMaxDamage()) {
                tool.decrement(1);
            } else {
                tool.setDamage(next);
            }
        }
    }

    private int findBlockSlot(String keyword) {
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack st = inventory.getStack(i);
            if (st.isEmpty() || !(st.getItem() instanceof BlockItem)) continue;
            if (keyword.isEmpty()) return i;
            String id = Registries.ITEM.getId(st.getItem()).getPath();
            if (matchesItemKeyword(id, st, keyword)) return i;
        }
        return -1;
    }

    private BlockPos findNearestMatchingBlock(ServerWorld world, String keyword, int radius) {
        BlockPos origin = this.getBlockPos();
        BlockPos.Mutable mutable = new BlockPos.Mutable();
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -6; dy <= 10; dy++) {
                    mutable.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    if (unreachableBlocks.contains(mutable.asLong())) continue;

                    BlockState st = world.getBlockState(mutable);
                    if (st.isAir()) continue;
                    if (!matchesBlockKeyword(st, keyword)) continue;

                    double dSq = dx * dx + dy * dy * 2.0 + dz * dz;
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq;
                        best = mutable.toImmutable();
                    }
                }
            }
        }
        return best;
    }

    private boolean matchesBlockKeyword(BlockState state, String kw) {
        String id = Registries.BLOCK.getId(state.getBlock()).getPath();
        if (kw == null || kw.isEmpty()) return !state.isAir() && state.getFluidState().isEmpty();

        if (kw.contains("wood") || kw.contains("log") || kw.contains("tree") || kw.contains("дерев") || kw.contains("бревн")) {
            return id.endsWith("_log") || id.endsWith("_stem");
        }
        if (kw.equals("stone") || kw.contains("камен") || kw.contains("булыж")) {
            return id.equals("stone") || id.equals("cobblestone") || id.equals("deepslate") || id.equals("andesite") || id.equals("diorite") || id.equals("granite");
        }
        if (kw.contains("coal") || kw.contains("угол") || kw.contains("угл")) return id.contains("coal_ore");
        if (kw.contains("iron") || kw.contains("желез")) return id.contains("iron_ore");
        if (kw.contains("diamond") || kw.contains("алмаз")) return id.contains("diamond_ore");
        if (kw.contains("gold") || kw.contains("золот")) return id.contains("gold_ore");
        if (kw.contains("copper") || kw.contains("мед")) return id.contains("copper_ore");
        if (kw.contains("redstone") || kw.contains("редстоун")) return id.contains("redstone_ore");
        if (kw.contains("lapis") || kw.contains("лазур")) return id.contains("lapis_ore");
        if (kw.contains("emerald") || kw.contains("изумр")) return id.contains("emerald_ore");
        if (kw.contains("dirt") || kw.contains("земл")) return id.equals("dirt") || id.equals("grass_block");
        if (kw.contains("sand") || kw.contains("пес")) return id.contains("sand") && !id.contains("sandstone");
        if (kw.contains("gravel") || kw.contains("грав")) return id.equals("gravel");
        if (kw.contains("ore") || kw.contains("руд")) return id.contains("_ore");

        return id.contains(kw);
    }

    private boolean matchesMobKeyword(LivingEntity mob, String kw) {
        String id = Registries.ENTITY_TYPE.getId(mob.getType()).getPath();
        if (kw == null || kw.isEmpty() || kw.equals("hostile") || kw.contains("враг") || kw.contains("моб") || kw.contains("монстр")) {
            return mob instanceof HostileEntity;
        }
        if (kw.contains("зомби") || kw.contains("zombie")) return id.contains("zombie");
        if (kw.contains("скелет") || kw.contains("skeleton")) return id.contains("skeleton");
        if (kw.contains("крипер") || kw.contains("creeper")) return id.contains("creeper");
        if (kw.contains("паук") || kw.contains("spider")) return id.contains("spider");
        if (kw.contains("коров") || kw.contains("cow")) return id.contains("cow");
        if (kw.contains("свин") || kw.contains("pig")) return id.contains("pig");
        if (kw.contains("овц") || kw.contains("sheep")) return id.contains("sheep");
        if (kw.contains("куриц") || kw.contains("chicken")) return id.contains("chicken");
        if (kw.contains("эндер") || kw.contains("enderman")) return id.contains("enderman");
        return id.contains(kw);
    }

    private boolean matchesItemKeyword(String id, ItemStack stack, String kw) {
        if (kw.contains("pickaxe") || kw.contains("кирк")) return stack.isIn(ItemTags.PICKAXES);
        if (kw.contains("sword") || kw.contains("меч")) return stack.isIn(ItemTags.SWORDS);
        if (kw.contains("axe") || kw.contains("топор")) return stack.isIn(ItemTags.AXES);
        if (kw.contains("shovel") || kw.contains("лопат")) return stack.isIn(ItemTags.SHOVELS);
        if (kw.contains("food") || kw.contains("ед")) return stack.contains(DataComponentTypes.FOOD);
        if (kw.contains("wood") || kw.contains("log") || kw.contains("дерев")) return id.contains("log") || id.contains("planks");
        if (kw.contains("stone") || kw.contains("cobble") || kw.contains("камен") || kw.contains("булыж")) return id.contains("stone") || id.contains("cobblestone");
        if (kw.contains("coal") || kw.contains("угол") || kw.contains("угл")) return id.contains("coal");
        if (kw.contains("iron") || kw.contains("желез")) return id.contains("iron");
        if (kw.contains("diamond") || kw.contains("алмаз")) return id.contains("diamond");
        if (kw.contains("torch") || kw.contains("факел")) return id.contains("torch");
        if (kw.contains("crafting") || kw.contains("верстак")) return id.contains("crafting_table");
        if (kw.contains("furnace") || kw.contains("печ")) return id.contains("furnace");
        return id.contains(kw);
    }

    private void clearMiningState() {
        if (miningPos != null && this.getEntityWorld() instanceof ServerWorld sw) {
            sw.setBlockBreakingInfo(this.getId(), miningPos, -1);
        }
        miningPos = null;
        miningProgressTicks = 0;
    }

    private ServerPlayerEntity findOwner(ServerWorld world) {
        MinecraftServer server = world.getServer();
        if (server == null) return null;
        if (ownerUuid != null) {
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(ownerUuid);
            if (p != null && p.getEntityWorld() == world) return p;
        }
        List<ServerPlayerEntity> players = world.getPlayers();
        return players.isEmpty() ? null : players.get(0);
    }

    private void sayToOwner(ServerWorld world, String msg) {
        MinecraftServer server = world.getServer();
        if (server != null) {
            NpcManager.broadcastNpcChat(server, msg);
        }
    }
}
