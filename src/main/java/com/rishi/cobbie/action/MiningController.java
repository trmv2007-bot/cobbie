package com.rishi.cobbie.action;

import net.minecraft.core.BlockPos;

/** Server-thread mining progress. The world supplies the vanilla per-tick delta. */
public final class MiningController {

    public enum Status { IDLE, MINING, COMPLETE, CANCELLED }

    public record Snapshot(BlockPos target, float progress, int crackStage, Status status) {}

    public record Tick(float progress, int crackStage, boolean complete) {}

    private BlockPos target;
    private float progress;
    private int crackStage;
    private Status status = Status.IDLE;

    public void begin(BlockPos target) {
        if (target == null) throw new IllegalArgumentException("mining target is required");
        this.target = target.immutable();
        this.progress = 0.0F;
        this.crackStage = 0;
        this.status = Status.MINING;
    }

    public Tick advance(float progressThisTick) {
        if (status != Status.MINING || target == null) {
            throw new IllegalStateException("no mining session is active");
        }
        if (progressThisTick > 0.0F) {
            progress = Math.min(1.0F, progress + progressThisTick);
        }
        crackStage = Math.min(9, (int) (progress * 10.0F));
        if (progress >= 1.0F) status = Status.COMPLETE;
        return new Tick(progress, crackStage, status == Status.COMPLETE);
    }

    public void cancel() {
        target = null;
        progress = 0.0F;
        crackStage = 0;
        status = Status.CANCELLED;
    }

    public Snapshot snapshot() {
        return new Snapshot(target, progress, crackStage, status);
    }
}
