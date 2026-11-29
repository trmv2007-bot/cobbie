package com.rishi.cobbie.lifecycle;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.entity.CobbieEntities;
import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;

public final class RespawnController {
    private static final int DELAY_TICKS = 40;
    private static final Queue<Pending> PENDING = new ArrayDeque<>();
    private static final CompanionRegistry LIVING = new CompanionRegistry();
    private static MinecraftServer session;

    private record Pending(UUID owner, String name, int level, float progress, long dueTick) {}

    private RespawnController() {}

    public static void onDeath(LivingEntity dead, DamageSource source) {
        if (!(dead instanceof CobbieEntity cobbie) || cobbie.getOwner() == null) return;
        MinecraftServer server = cobbie.level().getServer();
        ensureSession(server);
        UUID owner = cobbie.getOwner();
        LIVING.unregister(owner, cobbie.getUUID());
        String name = cobbie.companionName();
        int level = cobbie.experienceLevel();
        float progress = cobbie.experienceProgress();
        long due = server.getTickCount() + DELAY_TICKS;
        PENDING.removeIf(p -> p.owner.equals(owner));
        PENDING.add(new Pending(owner, name, level, progress, due));
    }

    public static void tick(MinecraftServer server) {
        ensureSession(server);
        int size = PENDING.size();
        for (int i = 0; i < size; i++) {
            Pending pending = PENDING.poll();
            if (pending == null) break;
            ServerPlayer owner = server.getPlayerList().getPlayer(pending.owner);
            if (owner == null || server.getTickCount() < pending.dueTick) {
                PENDING.add(pending);
                continue;
            }
            if (hasLiving(server, pending.owner)) continue;
            ServerLevel level = owner.level();
            CobbieEntity fresh = CobbieEntities.COBBIE.create(level, EntitySpawnReason.COMMAND);
            if (fresh == null) {
                PENDING.add(pending);
                continue;
            }
            fresh.setOwner(pending.owner);
            fresh.setExperience(pending.level, pending.progress);
            String refusal = fresh.renameTo(pending.name);
            if (refusal != null) {
                fresh.discard();
                PENDING.add(pending);
                continue;
            }
            Vec3 at = owner.position();
            fresh.setPos(at.x + 2.0, at.y, at.z + 2.0);
            fresh.startFollowing();
            if (!level.addFreshEntity(fresh)) {
                fresh.discard();
                PENDING.add(pending);
                continue;
            }
            LIVING.register(pending.owner, fresh.getUUID());
            Cobbie.LOGGER.info("Cobbie respawned for {} as {}", pending.owner, pending.name);
        }
    }

    private static boolean hasLiving(MinecraftServer server, UUID owner) {
        if (LIVING.hasLiving(owner)) return true;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof CobbieEntity cobbie && cobbie.isAlive()
                        && !cobbie.isRemoved() && owner.equals(cobbie.getOwner())) {
                    return true;
                }
            }
        }
        return false;
    }

    public static void startSession(MinecraftServer server) {
        if (session == server) return;
        PENDING.clear();
        LIVING.clear();
        session = server;
    }

    public static void stopSession(MinecraftServer server) {
        if (session != server) return;
        PENDING.clear();
        LIVING.clear();
        session = null;
    }

    public static void onEntityLoad(Entity entity, ServerLevel level) {
        if (!(entity instanceof CobbieEntity cobbie) || cobbie.getOwner() == null || cobbie.isRemoved()) return;
        ensureSession(level.getServer());
        LIVING.register(cobbie.getOwner(), cobbie.getUUID());
    }

    public static void onEntityUnload(Entity entity, ServerLevel level) {
        if (!(entity instanceof CobbieEntity cobbie) || cobbie.getOwner() == null) return;
        if (session != level.getServer()) return;
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (!isTerminalRemoval(reason)) return;
        LIVING.unregister(cobbie.getOwner(), cobbie.getUUID());
    }

    static boolean isTerminalRemoval(Entity.RemovalReason reason) {
        return reason != null && reason.shouldDestroy();
    }

    private static void ensureSession(MinecraftServer server) {
        if (session != server) startSession(server);
    }
}
