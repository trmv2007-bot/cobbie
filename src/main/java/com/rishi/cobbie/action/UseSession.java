package com.rishi.cobbie.action;

public final class UseSession {

    public enum Status { IDLE, USING, READY, RELEASED, CANCELLED }

    public record Tick(int elapsedTicks, int remainingTicks, boolean release) {}

    private Status status = Status.IDLE;
    private int durationTicks;
    private int chargeTicks;
    private int elapsedTicks;

    public void start(int durationTicks, int chargeTicks) {
        if (durationTicks <= 0) throw new IllegalArgumentException("use duration must be positive");
        if (chargeTicks <= 0 || chargeTicks > durationTicks) {
            throw new IllegalArgumentException("charge target is outside the use duration");
        }
        this.durationTicks = durationTicks;
        this.chargeTicks = chargeTicks;
        this.elapsedTicks = 0;
        this.status = Status.USING;
    }

    public Tick tick() {
        if (status != Status.USING) {
            return new Tick(elapsedTicks, Math.max(0, durationTicks - elapsedTicks), status == Status.READY);
        }
        elapsedTicks++;
        int remaining = Math.max(0, durationTicks - elapsedTicks);
        if (elapsedTicks >= chargeTicks) status = Status.READY;
        return new Tick(elapsedTicks, remaining, status == Status.READY);
    }

    public void release() {
        if (status != Status.READY) throw new IllegalStateException("use is not ready to release");
        status = Status.RELEASED;
    }

    public void cancel() {
        durationTicks = 0;
        chargeTicks = 0;
        elapsedTicks = 0;
        status = Status.CANCELLED;
    }

    public Status status() {
        return status;
    }

    public int elapsedTicks() {
        return elapsedTicks;
    }
}
