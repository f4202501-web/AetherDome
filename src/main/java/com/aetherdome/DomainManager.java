package com.aetherdome;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
        public final int type;
        public final int radius = 15;
        public int ticksLeft = 700;
        public int animLayer = -15; // Анимация раскрытия от низа (-15) до верха (+15)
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
    public static final Set<BlockPos> PROTECTED_BLOCKS = new HashSet<>();
    private static final Map<UUID, Long> CD_ZH = new HashMap<>();
    private static final Map<UUID, Long> CD_E = new HashMap<>();

    public static boolean isProtected(BlockPos pos) {
        return PROTECTED_BLOCKS.contains(pos);
    }

    public static void toggleDomain(ServerPlayer player, int type) {
        UUID id = player.getUUID();
        if (DOMAINS.containsKey(id)) {
            collapseDomain(DOMAINS.remove(id));
            player.displayClientMessage(Component.literal("§7[Барьер развеян — пространство восстановлено]"), true);
            return;
        }

        ServerLevel level = (ServerLevel) player.level();
        BlockPos center = player.blockPosition();
        ActiveDomain dom = new ActiveDomain(id, level, center, type);
        DOMAINS.put(id, dom);

        level.playSound(null, center, SoundEvents.END_PORTAL_SPAWN, SoundSource.PLAYERS, 1.4f, 0.55f);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.getX(), center.getY() + 1, center.getZ(), 1, 0, 0, 0, 0);
        player.displayClientMessage(Component.literal("§5§lРАСШИРЕНИЕ ТЕРРИТОРИИ: §f" + getDomainTitle(type)), true);
    }

    private static void buildDomeLayer(ActiveDomain dom, int yLayer) {
        Block wallBlock = AetherDomeMod.DOME_BLOCKS[dom.type - 1];
        int r = dom.radius;
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                double dist = Math.sqrt(x * x + yLayer * yLayer + z * z);
                BlockPos p = dom.center.offset(x, yLayer, z);
                if (!dom.level.isInWorldBounds(p)) continue;

                boolean isShell = (dist >= r - 1.2 && dist <= r + 0.3);
                boolean isFloor = (yLayer == -1 && dist < r - 1.2 && dom.level.getBlockState(p).isAir());

                if (isShell || isFloor) {
                    if (!dom.savedBlocks.containsKey(p)) {
                        dom.savedBlocks.put(p, dom.level.getBlockState(p));
                        PROTECTED_BLOCKS.add(p);
                        dom.level.setBlock(p, wallBlock.defaultBlockState(), 3);
                        if ((x + z) % 4 == 0) {
                            dom.level.sendParticles(ParticleTypes.END_ROD, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 1, 0, 0, 0, 0.02);
                        }
                    }
                }
            }
        }
    }

    public static void collapseDomain(ActiveDomain dom) {
        if (dom == null) return;
        clearTempWalls(dom);
        for (Map.Entry<BlockPos, BlockState> entry : dom.savedBlocks.entrySet()) {
            PROTECTED_BLOCKS.remove(entry.getKey());
            dom.level.setBlock(entry.getKey(), entry.getValue(), 3);
        }
        for (LivingEntity e : dom.level.getEntitiesOfClass(LivingEntity.class, new AABB(dom.center).inflate(dom.radius + 4))) {
            AttributeInstance scale = e.getAttribute(Attributes.SCALE);
            if (scale != null) scale.setBaseValue(1.0);
        }
        dom.level.playSound(null, dom.center, SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1.2f, 0.6f);
    }

    private static void clearTempWalls(ActiveDomain dom) {
        for (BlockPos p : dom.tempWalls) {
            PROTECTED_BLOCKS.remove(p);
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

            // Плавная анимация раскрытия купола (по 2 слоя каждый тик = 0.75 сек на весь купол)
            if (dom.animLayer <= dom.radius) {
                buildDomeLayer(dom, dom.animLayer++);
                if (dom.animLayer <= dom.radius) buildDomeLayer(dom, dom.animLayer++);
                if (dom.animLayer % 4 == 0) {
                    dom.level.playSound(null, dom.center, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.2f, 0.6f + (dom.animLayer + 15) * 0.03f);
                }
            }

            dom.ticksLeft--;
            if (dom.ticksLeft <= 0) {
                collapseDomain(dom);
                it.remove();
                continue;
            }

            ServerPlayer owner = server.getPlayerList().getPlayer(dom.ownerId);
            AABB box = new AABB(dom.center).inflate(dom.radius - 1);
            List<LivingEntity> targets = dom.level.getEntitiesOfClass(LivingEntity.class, box, e -> !e.getUUID().equals(dom.ownerId) && e.isAlive());

            // Гарантированное попадание (Sure-Hit) каждые 1.5 секунды по ВСЕМ врагам внутри купола
            if (dom.ticksLeft % 30 == 0 && !targets.isEmpty()) {
                for (LivingEntity e : targets) {
                    e.hurt(dom.level.damageSources().magic(), 6.0f);
                    dom.level.sendParticles(ParticleTypes.ENCHANTED_HIT, e.getX(), e.getY() + 1.0, e.getZ(), 18, 0.4, 0.5, 0.4, 0.15);
                    dom.level.sendParticles(ParticleTypes.SONIC_BOOM, e.getX(), e.getY() + 1.0, e.getZ(), 1, 0, 0, 0, 0);
                }
            }

            applySpatialLaw(dom, owner, targets);
        }
    }

    private static void applySpatialLaw(ActiveDomain dom, ServerPlayer owner, List<LivingEntity> targets) {
        int t = dom.ticksLeft;
        switch (dom.type) {
            case 1:
                if (t % 45 == 0 && targets.size() >= 2) {
                    Vec3 firstPos = targets.get(0).position();
                    for (int i = 0; i < targets.size() - 1; i++) {
                        Vec3 next = targets.get(i + 1).position();
                        targets.get(i).teleportTo(next.x, next.y, next.z);
                    }
                    targets.get(targets.size() - 1).teleportTo(firstPos.x, firstPos.y, firstPos.z);
                    for (LivingEntity e : targets) {
                        e.hurt(dom.level.damageSources().magic(), 7.0f);
                        dom.level.sendParticles(ParticleTypes.PORTAL, e.getX(), e.getY() + 1, e.getZ(), 25, 0.4, 0.6, 0.4, 0.2);
                    }
                }
                break;

            case 2:
                for (LivingEntity e : targets) {
                    Vec3 v = e.getDeltaMovement();
                    if (v.horizontalDistance() > 0.03) {
                        Vec3 slide = v.normalize().scale(0.95);
                        e.setDeltaMovement(slide.x, v.y, slide.z);
                        e.hurtMarked = true;
                        if (e.horizontalCollision) {
                            e.setDeltaMovement(-slide.x * 1.3, 0.45, -slide.z * 1.3);
                            e.hurt(dom.level.damageSources().flyIntoWall(), 8.0f);
                        }
                    }
                }
                break;

            case 3:
                for (LivingEntity e : targets) {
                    Vec3 v = e.getDeltaMovement();
                    if (v.horizontalDistance() > 0.04) {
                        e.setDeltaMovement(-v.x * 1.25, v.y, -v.z * 1.25);
                        e.hurtMarked = true;
                    }
                    if (t % 25 == 0) {
                        e.hurt(dom.level.damageSources().magic(), 6.5f);
                        dom.level.sendParticles(ParticleTypes.SWEEP_ATTACK, e.getX(), e.getY() + 1.1, e.getZ(), 3, 0.3, 0.3, 0.3, 0.0);
                    }
                }
                break;

            case 4:
                if (targets.size() >= 2) {
                    Vec3 leaderVel = targets.get(0).getDeltaMovement();
                    for (int i = 1; i < targets.size(); i++) {
                        LivingEntity e = targets.get(i);
                        e.setDeltaMovement(leaderVel.x * 1.15, leaderVel.y, leaderVel.z * 1.15);
                        e.hurtMarked = true;
                        if (e.distanceTo(targets.get(0)) < 3.0 && t % 20 == 0) {
                            e.hurt(dom.level.damageSources().magic(), 9.0f);
                            dom.level.sendParticles(ParticleTypes.ELECTRIC_SPARK, e.getX(), e.getY() + 1, e.getZ(), 20, 0.5, 0.5, 0.5, 0.1);
                        }
                    }
                }
                break;

            case 5:
                if (t % 55 == 0) {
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
                                    PROTECTED_BLOCKS.add(wp);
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
                    if (t % 35 == 0) {
                        Vec3 past = dom.echoHistory.get(e.getUUID());
                        if (past != null) {
                            dom.level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, past.x, past.y + 1, past.z, 30, 0.4, 0.6, 0.4, 0.05);
                            e.teleportTo(past.x, past.y, past.z);
                            e.hurt(dom.level.damageSources().magic(), 8.5f);
                        }
                        dom.echoHistory.put(e.getUUID(), e.position());
                    }
                }
                break;

            case 7:
                Vec3 c = Vec3.atCenterOf(dom.center);
                for (LivingEntity e : targets) {
                    Vec3 rel = e.position().subtract(c);
                    Vec3 tangent = new Vec3(-rel.z, 0, rel.x).normalize().scale(0.5);
                    Vec3 pull = rel.normalize().scale(-0.15);
                    e.setDeltaMovement(tangent.x + pull.x, e.getDeltaMovement().y, tangent.z + pull.z);
                    e.hurtMarked = true;
                    if (t % 20 == 0) e.hurt(dom.level.damageSources().magic(), 5.5f);
                }
                break;

            case 8:
                if (t % 35 == 0) {
                    for (LivingEntity e : targets) {
                        AttributeInstance scale = e.getAttribute(Attributes.SCALE);
                        if (scale != null) {
                            double nextScale = scale.getBaseValue() > 1.2 ? 0.45 : 2.3;
                            scale.setBaseValue(nextScale);
                            e.hurt(dom.level.damageSources().magic(), 7.0f);
                            dom.level.sendParticles(ParticleTypes.WITCH, e.getX(), e.getY() + 1, e.getZ(), 22, 0.5, 0.5, 0.5, 0.1);
                        }
                    }
                }
                break;
        }
    }
    public static void triggerTechnique(ServerPlayer player, int type, boolean isTechE) {
        long now = System.currentTimeMillis();
        Map<UUID, Long> cdMap = isTechE ? CD_E : CD_ZH;
        if (now - cdMap.getOrDefault(player.getUUID(), 0L) < 1800L) {
            player.displayClientMessage(Component.literal("§cТехника перезаряжается..."), true);
            return;
        }
        cdMap.put(player.getUUID(), now);

        ServerLevel level = (ServerLevel) player.level();
        Vec3 look = player.getLookAngle();
        ActiveDomain activeDom = DOMAINS.get(player.getUUID());
        boolean insideOwnDomain = (activeDom != null && activeDom.center.closerThan(player.blockPosition(), activeDom.radius));

        // Если игрок внутри своего купола — Sure-Hit поражает ВСЕХ врагов внутри барьера!
        AABB searchBox = insideOwnDomain
            ? new AABB(activeDom.center).inflate(activeDom.radius - 1)
            : player.getBoundingBox().inflate(16);

        List<LivingEntity> near = level.getEntitiesOfClass(LivingEntity.class, searchBox, e -> e != player && e.isAlive());
        near.sort(Comparator.comparingDouble(e -> e.distanceToSqr(player)));
        LivingEntity target = near.isEmpty() ? null : near.get(0);

        if (!isTechE) { // Клавиша Ж — Мощная ударная техника (18 урона, 24 внутри купола)
            float dmg = insideOwnDomain ? 24.0f : 18.0f;
            List<LivingEntity> hitList = insideOwnDomain ? near : (target != null ? List.of(target) : List.of());

            for (LivingEntity hit : hitList) {
                if (type == 1 && hit == target) {
                    Vec3 behind = hit.position().subtract(hit.getLookAngle().scale(1.5));
                    player.teleportTo(behind.x, behind.y, behind.z);
                } else if (type == 4) {
                    Vec3 pull = player.position().subtract(hit.position()).normalize().scale(1.8);
                    hit.setDeltaMovement(pull.x, 0.45, pull.z);
                    hit.hurtMarked = true;
                } else {
                    Vec3 dir = insideOwnDomain ? hit.position().subtract(player.position()).normalize() : look;
                    hit.setDeltaMovement(dir.x * 2.1, 0.55, dir.z * 2.1);
                    hit.hurtMarked = true;
                }
                hit.hurt(level.damageSources().playerAttack(player), dmg);
                level.sendParticles(ParticleTypes.EXPLOSION, hit.getX(), hit.getY() + 1, hit.getZ(), 1, 0, 0, 0, 0);
                level.sendParticles(ParticleTypes.FLASH, hit.getX(), hit.getY() + 1, hit.getZ(), 1, 0, 0, 0, 0);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 1.0f, 1.2f);
        } else { // Клавиша Э — Контроль пространства и массовый удар (15 урона)
            if (type == 1 && target != null) {
                Vec3 pPos = player.position(), tPos = target.position();
                player.teleportTo(tPos.x, tPos.y, tPos.z);
                target.teleportTo(pPos.x, pPos.y, pPos.z);
                target.hurt(level.damageSources().magic(), 15.0f);
            } else if (type == 4) {
                Vec3 focus = player.position().add(look.scale(6));
                for (LivingEntity e : near) {
                    Vec3 pull = focus.subtract(e.position()).normalize().scale(1.5);
                    e.setDeltaMovement(pull.x, 0.4, pull.z);
                    e.hurtMarked = true;
                    e.hurt(level.damageSources().magic(), 15.0f);
                }
            } else if (type == 5 && target != null) {
                BlockPos bp = target.blockPosition();
                Block b = AetherDomeMod.DOME_BLOCKS[4];
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dz == 0) continue;
                        for (int dy = 0; dy <= 2; dy++) {
                            BlockPos wall = bp.offset(dx, dy, dz);
                            if (level.getBlockState(wall).isAir()) {
                                PROTECTED_BLOCKS.add(wall);
                                level.setBlock(wall, b.defaultBlockState(), 3);
                            }
                        }
                    }
                }
                target.hurt(level.damageSources().magic(), 15.0f);
            } else {
                for (LivingEntity e : near) {
                    e.setDeltaMovement(look.x * 2.2, 0.7, look.z * 2.2);
                    e.hurtMarked = true;
                    e.hurt(level.damageSources().magic(), 15.0f);
                }
            }
            level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 1.1f, 0.7f);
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
