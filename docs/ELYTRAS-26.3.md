# Can a mob glide in 26.3? The jar's answer

Read from `minecraft-merged.jar` (26.3, unobfuscated) with Vineflower 1.12.0 on 2026-12-10. Every
claim below is a line of that decompile, named by class and method, not a memory of an older version.

## The capability map was wrong

`docs/PLAYER-CAPABILITIES.md` row 192 said:

> **no.** `isFallFlying` is player state and there is no glide physics for a mob.

Both halves are false in 26.3. `isFallFlying()` is declared in `LivingEntity`, and the glide physics
is `LivingEntity`'s own travel branch, which every `PathfinderMob` inherits.

## What the jar actually says

**The flag is `Entity`'s, and a subclass may set it.**

```java
// Entity.java
protected static final int FLAG_FALL_FLYING = 7;

protected boolean getSharedFlag(final @Entity.Flags int flag) { ... }
protected void setSharedFlag(final @Entity.Flags int flag, final boolean value) { ... }
```

`Player.startFallFlying()` is one statement:

```java
// Player.java
public void startFallFlying() {
   this.setSharedFlag(7, true);
}
```

The start *check* is not player-only either — `Player.tryToStartFallFlying` only adds one term:

```java
// Player.java
public boolean tryToStartFallFlying() {
   if (!this.isFallFlying() && this.canGlide() && !this.isInLiquid()) {
      this.startFallFlying();
      return true;
   } else {
      return false;
   }
}
```

**`LivingEntity` owns the whole model.**

```java
// LivingEntity.java
public void travel(final Vec3 input) {
   if (this.shouldTravelInFluid(this.level().getFluidState(this.blockPosition()))) {
      this.travelInFluid(input);
   } else if (this.isFallFlying()) {
      this.travelFallFlying(input);
   } else {
      this.travelInAir(input);
   }
}

public boolean isFallFlying() {
   return this.getSharedFlag(7);
}

protected boolean canGlide() {
   if (!this.onGround() && !this.isPassenger() && !this.hasEffect(MobEffects.LEVITATION)) {
      for (EquipmentSlot slot : EquipmentSlot.VALUES) {
         if (canGlideUsing(this.getItemBySlot(slot), slot)) {
            return true;
         }
      }
      return false;
   } else {
      return false;
   }
}

public static boolean canGlideUsing(final ItemStack itemStack, final EquipmentSlot slot) {
   if (!itemStack.has(DataComponents.GLIDER)) {
      return false;
   }
   Equippable equippable = itemStack.get(DataComponents.EQUIPPABLE);
   return equippable != null && slot == equippable.slot() && !itemStack.nextDamageWillBreak();
}
```

`Player.canGlide()` is `!this.abilities.flying && super.canGlide()` — the only player-specific term is
creative flight, which is not a gate on mobs.

**The flight model is `LivingEntity`'s, and it steers from `getLookAngle()`.**

```java
// LivingEntity.java
private void travelFallFlying(final Vec3 input) {
   if (this.onClimbable()) {
      this.travelInAir(input);
      this.stopFallFlying();
   } else {
      Vec3 lastMovement = this.getDeltaMovement();
      double lastSpeed = lastMovement.horizontalDistance();
      this.setDeltaMovement(this.updateFallFlyingMovement(lastMovement));
      this.move(MoverType.SELF, this.getDeltaMovement());
      if (!this.level().isClientSide()) {
         double newSpeed = this.getDeltaMovement().horizontalDistance();
         this.handleFallFlyingCollisions(lastSpeed, newSpeed);
      }
   }
}
```

`updateFallFlyingMovement` reads `this.getLookAngle()`; for every entity that is
`calculateViewVector(this.getXRot(), this.getYRot())`. There is no player argument and no player state.
The input vector is ignored entirely: steering is rotation, exactly as it is for a player.

**The durability path is `LivingEntity`'s.**

```java
// LivingEntity.java
protected void updateFallFlying() {
   this.checkFallDistanceAccumulation();
   if (!this.level().isClientSide()) {
      if (!this.canGlide()) {
         this.setSharedFlag(7, false);
         return;
      }
      int checkFallFlyTicks = this.fallFlyTicks + 1;
      if (checkFallFlyTicks % 10 == 0) {
         int freeFallInterval = checkFallFlyTicks / 10;
         if (freeFallInterval % 2 == 0) {
            List<EquipmentSlot> slotsWithGliders = EquipmentSlot.VALUES.stream()
               .filter(slot -> canGlideUsing(this.getItemBySlot(slot), slot)).toList();
            EquipmentSlot slotToDamage = Util.getRandom(slotsWithGliders, this.random);
            this.getItemBySlot(slotToDamage).hurtAndBreak(1, this, slotToDamage);
         }
         this.gameEvent(GameEvent.ELYTRA_GLIDE);
      }
   }
}
```

One damage point every 20 glide ticks, and the flag is cleared by the game the moment `canGlide()` is
false (ground, liquid-less, no glider, `nextDamageWillBreak()`).

**Landing is the game's own figure.** `checkFallDistanceAccumulation` clamps `fallDistance` to 1.0
whenever vertical speed is above -0.5, so a shallow landing costs nothing; a dive accumulates the real
distance and `causeFallDamage` charges `calculateFallDamage`:

```java
// LivingEntity.java
public void checkFallDistanceAccumulation() {
   if (this.getDeltaMovement().y() > -0.5 && this.fallDistance > 1.0) {
      this.fallDistance = 1.0;
   }
}

private double calculateFallPower(final double fallDistance) {
   return fallDistance + 1.0E-6 - this.getAttributeValue(Attributes.SAFE_FALL_DISTANCE);
}
```

**A mob can be the firework's owner.** The constructor takes a `LivingEntity` and the boost is applied
by the projectile's own tick:

```java
// FireworkRocketEntity.java
public FireworkRocketEntity(final Level level, final ItemStack sourceItemStack, final LivingEntity stuckTo) {
   this(level, stuckTo, stuckTo.getX(), stuckTo.getY(), stuckTo.getZ(), sourceItemStack);
   this.entityData.set(DATA_ATTACHED_TO_TARGET, OptionalInt.of(stuckTo.getId()));
   this.attachedToEntity = stuckTo;
}

public void tick() {
   ...
   if (this.attachedToEntity.isFallFlying()) {
      Vec3 lookAngle = this.attachedToEntity.getLookAngle();
      double power = 1.5;
      double powerAdd = 0.1;
      Vec3 movement = this.attachedToEntity.getDeltaMovement();
      this.attachedToEntity.setDeltaMovement(movement.add(
         lookAngle.x * 0.1 + (lookAngle.x * 1.5 - movement.x) * 0.5,
         lookAngle.y * 0.1 + (lookAngle.y * 1.5 - movement.y) * 0.5,
         lookAngle.z * 0.1 + (lookAngle.z * 1.5 - movement.z) * 0.5));
      ...
   }
   ...
   this.life++;
   if (this.life > this.lifetime && this.level() instanceof ServerLevel level) { ... }
}
```

Lifetime is `10 * (1 + flightDuration) + random(6) + random(7)`; a default rocket is 20-32 ticks.

## The answer

**Scope of this finding.** It is a statement about the server-side movement path for one `PathfinderMob`
(Cobbie), proved in a live client gametest. Client-side wing rendering, multiplayer tracking, and every
other mob subclass were not exercised and are not claimed here.

**Yes.** A `PathfinderMob` can glide: the flag, the travel branch, the steering input, the durability
and the landing damage are all `LivingEntity` code. The only `Player` code is the one-line starter and
the creative-flight exception.

The map row is corrected in the same commit, with the quoted API above, and the in-game class
`CobbieElytraTest` proves it against a live server.
