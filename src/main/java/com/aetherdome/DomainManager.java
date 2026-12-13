package com.aetherdome;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class DomainManager {
    public static class ActiveDomain {
        public final UUID ownerId;
        public final ServerLevel level;
        public final BlockPos center;
        public final int type; // 1..8
        public final int radius = 14;
        public int ticksLeft = 600; // 30 секунд
        public final Map<BlockPos, BlockState> savedBlocks = new HashMap<>();
        public final List<BlockPos> tempWalls = new ArrayList<>();
        public final Map<UUID, Vec3> echoHistory = new HashMap<>();

        public ActiveDomain(UUID ownerId, ServerLevel level, BlockPos center, int type) {
            this.ownerId = ownerId;
            this.level = level;
            this.center = center;
            this.type = type;
        }
    }

    public static final Map<UUID, ActiveDomain> DOMAINS = new HashMap<>();
    private static final Map<UUID, Long> CD_R = new HashMap<>();
    private static final Map<UUID, Long> CD_G = new HashMap<>();

    public static void toggleDomain(ServerPlayer player, int type) {
        UUID id = player.getUUID();
        if (DOMAINS.containsKey(id)) {
            collapseDomain(DOMAINS.remove(id));
            player.displayClientMessage(Component.literal("§7[Барьер развеян — пространство восстановлено]"), true);
            return;
        }

        ServerLevel level = player.serverLevel();
        BlockPos center = player.blockPosition();
        ActiveDomain dom = new ActiveDomain(id, level, center, type);
        Block wallBlock = AetherDomeMod.DOME_BLOCKS[type - 1];

        int r = dom.radius;
        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r; y++) {
                for (int z = -r; z <= r; z++) {
                    double dist = Math.sqrt(x * x + y * y + z * z);
                    BlockPos p = center.offset(x, y, z);
                    if (!level.isInWorldBounds(p)) continue;

                    if (dist >= r - 1.2 && dist <= r + 0.3) {
                        dom.savedBlocks.put(p, level.getBlockState(p));
                        level.setBlock(p, wallBlock.defaultBlockState(), 3);
                    } else if (y == -1 && dist < r - 1.2 && level.getBlockState(p).isAir()) {
                        dom.savedBlocks.put(p, level.getBlockState(p));
                        level.setBlock(p, wallBlock.defaultBlockState(), 3);
                    }
                }
            }
        }

        DOMAINS.put(id, dom);
        level.playSound(null, center, SoundEvents.END_PORTAL_SPAWN, SoundSource.PLAYERS, 1.2f, 0.7f);
        player.displayClientMessage(Component.literal("§d§lРАСШИРЕНИЕ ТЕРРИТОРИИ: §f" + getDomainTitle(type)), true);
    }

    public static void collapseDomain(ActiveDomain dom) {
        if (dom == null) return;
        clearTempWalls(dom);
        for (Map.Entry<BlockPos, BlockState> entry : dom.savedBlocks.entrySet()) {
            dom.level.setBlock(entry.getKey(), entry.getValue(), 3);
        }
        for (LivingEntity e : dom.level.getEntitiesOfClass(LivingEntity.class, new AABB(dom.center).inflate(dom.radius + 4))) {
            AttributeInstance scale = e.getAttribute(Attributes.SCALE);
            if (scale != null) scale.setBaseValue(1.0);
        }
        dom.level.playSound(null, dom.center, SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 1.0f, 0.6f);
    }

    private static void clearTempWalls(ActiveDomain dom) {
        for (BlockPos p : dom.tempWalls) {
            if (dom.savedBlocks.containsKey(p)) {
                dom.level.setBlock(p, dom.savedBlocks.remove(p), 3);
            } else {
                dom.level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
            }
        }
        dom.tempWalls.clear();
    }
    public static void tickServer(MinecraftServer server) {
        Iterator<Map.Entry<UUID, ActiveDomain>> it = DOMAINS.entrySet().iterator();
        while (it.hasNext()) {
            ActiveDomain dom = it.next().getValue();
            dom.ticksLeft--;
            if (dom.ticksLeft <= 0) {
                collapseDomain(dom);
                it.remove();
                continue;
            }

            ServerPlayer owner = server.getPlayerList().getPlayer(dom.ownerId);
            AABB box = new AABB(dom.center).inflate(dom.radius - 1);
            List<LivingEntity> targets = dom.level.getEntitiesOfClass(LivingEntity.class, box, e -> !e.getUUID().equals(dom.ownerId) && e.isAlive());

            applySpatialLaw(dom, owner, targets);
        }
    }

    private static void applySpatialLaw(ActiveDomain dom, ServerPlayer owner, List<LivingEntity> targets) {
        int t = dom.ticksLeft;
        switch (dom.type) {
            case 1:
                if (t % 50 == 0 && targets.size() >= 2) {
                    Vec3 firstPos = targets.get(0).position();
                    for (int i = 0; i < targets.size() - 1; i++) {
                        Vec3 next = targets.get(i + 1).position();
                        targets.get(i).teleportTo(next.x, next.y, next.z);
                    }
                    targets.get(targets.size() - 1).teleportTo(firstPos.x, firstPos.y, firstPos.z);
                    for (LivingEntity e : targets) {
                        e.hurt(dom.level.damageSources().magic(), 4.0f);
                        dom.level.sendParticles(ParticleTypes.PORTAL, e.getX(), e.getY() + 1, e.getZ(), 20, 0.4, 0.6, 0.4, 0.2);
                    }
                }
                break;

            case 2:
                for (LivingEntity e : targets) {
                    Vec3 v = e.getDeltaMovement();
                    if (v.horizontalDistance() > 0.03) {
                        Vec3 slide = v.normalize().scale(0.85);
                        e.setDeltaMovement(slide.x, v.y, slide.z);
                        e.hurtMarked = true;
                        if (e.horizontalCollision) {
                            e.setDeltaMovement(-slide.x * 1.2, 0.4, -slide.z * 1.2);
                            e.hurt(dom.level.damageSources().flyIntoWall(), 3.5f);
                        }
                    }
                }
                break;

            case 3:
                for (LivingEntity e : targets) {
                    Vec3 v = e.getDeltaMovement();
                    if (v.horizontalDistance() > 0.04) {
                        e.setDeltaMovement(-v.x * 1.15, v.y, -v.z * 1.15);
                        e.hurtMarked = true;
                    }
                    if (t % 30 == 0) {
                        e.hurt(dom.level.damageSources().magic(), 3.0f);
                        dom.level.sendParticles(ParticleTypes.SWEEP_ATTACK, e.getX(), e.getY() + 1.1, e.getZ(), 2, 0.3, 0.3, 0.3, 0.0);
                    }
                }
                break;

            case 4:
                if (targets.size() >= 2) {
                    Vec3 leaderVel = targets.get(0).getDeltaMovement();
                    for (int i = 1; i < targets.size(); i++) {
                        LivingEntity e = targets.get(i);
                        e.setDeltaMovement(leaderVel.x * 1.1, leaderVel.y, leaderVel.z * 1.1);
                        e.hurtMarked = true;
                        if (e.distanceTo(targets.get(0)) < 2.5 && t % 20 == 0) {
                            e.hurt(dom.level.damageSources().magic(), 4.5f);
                            dom.level.sendParticles(ParticleTypes.ELECTRIC_SPARK, e.getX(), e.getY() + 1, e.getZ(), 15, 0.5, 0.5, 0.5, 0.1);
                        }
                    }
                }
                break;

            case 5:
                if (t % 60 == 0) {
                    clearTempWalls(dom);
                    Block b = AetherDomeMod.DOME_BLOCKS[4];
                    Random rnd = new Random();
                    for (int k = 0; k < 5; k++) {
                        int ox = rnd.nextInt(14) - 7, oz = rnd.nextInt(14) - 7;
                        for (int dy = 0; dy < 3; dy++) {
                            for (int dl = -2; dl <= 2; dl++) {
                                BlockPos wp = dom.center.offset(ox + dl, dy, oz);
                                if (dom.level.getBlockState(wp).isAir()) {
                                    dom.savedBlocks.put(wp, Blocks.AIR.defaultBlockState());
                                    dom.level.setBlock(wp, b.defaultBlockState(), 3);
                                    dom.tempWalls.add(wp);
                                }
                            }
                        }
                    }
                }
                break;

            case 6:
                for (LivingEntity e : targets) {
                    if (t % 40 == 0) {
                        Vec3 past = dom.echoHistory.get(e.getUUID());
                        if (past != null) {
                            dom.level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, past.x, past.y + 1, past.z, 25, 0.4, 0.6, 0.4, 0.05);
                            e.teleportTo(past.x, past.y, past.z);
                            e.hurt(dom.level.damageSources().magic(), 4.0f);
                        }
                        dom.echoHistory.put(e.getUUID(), e.position());
                    }
                }
                break;

            case 7:
                Vec3 c = Vec3.atCenterOf(dom.center);
                for (LivingEntity e : targets) {
                    Vec3 rel = e.position().subtract(c);
                    Vec3 tangent = new Vec3(-rel.z, 0, rel.x).normalize().scale(0.45);
                    Vec3 pull = rel.normalize().scale(-0.12);
                    e.setDeltaMovement(tangent.x + pull.x, e.getDeltaMovement().y, tangent.z + pull.z);
                    e.hurtMarked = true;
                    if (t % 25 == 0) e.hurt(dom.level.damageSources().magic(), 2.5f);
                }
                break;

            case 8:
                if (t % 40 == 0) {
                    for (LivingEntity e : targets) {
                        AttributeInstance scale = e.getAttribute(Attributes.SCALE);
                        if (scale != null) {
                            double nextScale = scale.getBaseValue() > 1.2 ? 0.45 : 2.2;
                            scale.setBaseValue(nextScale);
                            e.hurt(dom.level.damageSources().magic(), 3.0f);
                            dom.level.sendParticles(ParticleTypes.WITCH, e.getX(), e.getY() + 1, e.getZ(), 18, 0.5, 0.5, 0.5, 0.1);
                        }
                    }
                }
                break;
        }
    }
    public static void triggerTechnique(ServerPlayer player, int type, boolean isTechG) {
        long now = System.currentTimeMillis();
        Map<UUID, Long> cdMap = isTechG ? CD_G : CD_R;
        if (now - cdMap.getOrDefault(player.getUUID(), 0L) < 2500L) {
            player.displayClientMessage(Component.literal("§cТехника перезаряжается..."), true);
            return;
        }
        cdMap.put(player.getUUID(), now);

        ServerLevel level = player.serverLevel();
        Vec3 look = player.getLookAngle();
        List<LivingEntity> near = level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(14), e -> e != player && e.isAlive());
        near.sort(Comparator.comparingDouble(e -> e.distanceToSqr(player)));
        LivingEntity target = near.isEmpty() ? null : near.get(0);

        if (!isTechG) {
            if (target != null) {
                if (type == 1) {
                    Vec3 behind = target.position().subtract(target.getLookAngle().scale(1.5));
                    player.teleportTo(behind.x, behind.y, behind.z);
                } else if (type == 4) {
                    Vec3 pull = player.position().subtract(target.position()).normalize().scale(1.6);
                    target.setDeltaMovement(pull.x, 0.4, pull.z);
                    target.hurtMarked = true;
                } else {
                    target.setDeltaMovement(look.x * 1.8, 0.5, look.z * 1.8);
                    target.hurtMarked = true;
                }
                target.hurt(level.damageSources().playerAttack(player), 7.5f);
                level.sendParticles(ParticleTypes.EXPLOSION, target.getX(), target.getY() + 1, target.getZ(), 1, 0, 0, 0, 0);
                level.playSound(null, player.blockPosition(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 0.8f, 1.4f);
            }
        } else {
            if (type == 1 && target != null) {
                Vec3 pPos = player.position(), tPos = target.position();
                player.teleportTo(tPos.x, tPos.y, tPos.z);
                target.teleportTo(pPos.x, pPos.y, pPos.z);
            } else if (type == 4) {
                Vec3 focus = player.position().add(look.scale(6));
                for (LivingEntity e : near) {
                    Vec3 pull = focus.subtract(e.position()).normalize().scale(1.3);
                    e.setDeltaMovement(pull.x, 0.35, pull.z);
                    e.hurtMarked = true;
                }
            } else if (type == 5 && target != null) {
                BlockPos bp = target.blockPosition();
                Block b = AetherDomeMod.DOME_BLOCKS[4];
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0) continue;
                        for (int dy = 0; dy <= 2; dy++) {
                            BlockPos wall = bp.offset(dx, dy, dz);
                            if (level.getBlockState(wall).isAir()) level.setBlock(wall, b.defaultBlockState(), 3);
                        }
                    }
                }
            } else {
                for (LivingEntity e : near) {
                    e.setDeltaMovement(look.x * 2.0, 0.65, look.z * 2.0);
                    e.hurtMarked = true;
                    e.hurt(level.damageSources().magic(), 5.0f);
                }
            }
            level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 1.0f, 0.8f);
        }
    }

    public static String getDomainTitle(int type) {
        return switch (type) {
            case 1 -> "Сфера Перестановки Мест";
            case 2 -> "Купол Векторного Захвата";
            case 3 -> "Зеркальный Разлом";
            case 4 -> "Поле Гравитационных Нитей";
            case 5 -> "Арена Фантомных Стен";
            case 6 -> "Купол Эха Действий";
            case 7 -> "Орбитальный Вихрь";
            default -> "Сфера Искажения Масштаба";
        };
    }
}
