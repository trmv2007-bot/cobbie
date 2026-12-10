package com.rishi.cobbie.entity;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.config.CobbieConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The two cases where a companion has to be kept alive by force: you crossed a portal and he has
 * not, and you are in the same world but far enough away that his chunk is loaded without being
 * simulated.
 *
 * <h2>Why this exists</h2>
 * A player leaving a level releases its entity-ticking chunks. A companion standing in the overworld
 * is then still in the world and still saved, but he is <em>not ticking</em> — and nothing decides to
 * walk anywhere inside a tick that never happens. Walking to a portal cannot fix that from the entity
 * side, so the chunk has to be held open for as long as the walk is pending.
 *
 * <p>The same is true inside one dimension. A body five hundred blocks from the only player stands in
 * a chunk that is loaded but no longer simulated: the loaded-set still answers for him, his own tick
 * does not run, and so the follow loop, the separation return and the recall distance are all dead at
 * once. "Same world means no ticket" was a false premise — the follow loop only runs when the body
 * ticks.
 *
 * <h2>What bounds it</h2>
 * <ul>
 *   <li><b>A reason.</b> A same-world ticket is held only while a return is actually owed: the owner
 *       is in his dimension, he is farther than {@code separation_limit_blocks}, and his chunk is not
 *       entity-ticking already. Every one of those is read off the world, never assumed, and the
 *       ticket is released the moment any of them stops being true — he is home, the owner left the
 *       dimension or logged off, or he was told to stay.</li>
 *   <li><b>A deadline.</b> Thirty seconds for a portal crossing, ten minutes for a walk home across a
 *       long distance. Past it the ticket is released and he says he could not get back, rather than
 *       holding a chunk open forever.</li>
 *   <li><b>Every exit.</b> Crossing, dying, being removed, the owner coming back, and server stop all
 *       release it, not just the happy path.</li>
 *   <li><b>Not persisted.</b> The ticket is our own type with no {@link TicketType#FLAG_PERSIST}, so a
 *       crash cannot leave a chunk held open across a restart the way a forced chunk can.</li>
 * </ul>
 *
 * <h2>The level, read from the jar rather than remembered</h2>
 * {@code ChunkLevel.byStatus(FULL)} is 33, {@code BLOCK_TICKING} is 32 and {@code ENTITY_TICKING} is
 * 31, and {@code ChunkLevel.isEntityTicking(level)} is {@code level <= 31}. A ticket's level is the
 * status level minus the radius it was added with, so radius 2 is the level that makes a body tick;
 * radius 1 or 0 loads the chunk or ticks its blocks and leaves the body frozen. That distinction is
 * the whole bug, so the level is named here instead of copied from a comment.
 *
 * <h2>Two tables, because they answer different questions</h2>
 * {@link #SEEN} is where a companion was the last time anything saw him, and it survives everything
 * including being told to stay: it is the only fact available about a body whose chunk is unloaded, and
 * the server tick and the chat lookup both need it. {@link #WATCHES} is a return that is owed right now
 * and the chunk ticket being held for it. Keeping them apart is what makes "come here" work on a body
 * whose chunk is gone: the whereabouts outlive the ticket.
 */
public final class CrossDimensionFollow {

	/** How long a pending crossing may hold a chunk open. */
	private static final int TICKET_TICKS = 600; // thirty seconds

	/**
	 * How long a same-world return may hold a chunk open. A walk home across five hundred blocks is
	 * thousands of ticks at a mob's pace, and the exact exits above are what normally release the
	 * ticket; this is the backstop for a return that cannot arrive (a wall, a lava lake, an owner who
	 * left the game in a way that kept them online).
	 */
	private static final int RETURN_TICKET_TICKS = 12000; // ten minutes

	/**
	 * The radius that makes a body tick: {@code ChunkLevel.byStatus(FULL)} is 33 and a radius of 2
	 * takes the ticket to 31, which is {@code ENTITY_TICKING}. See the class javadoc.
	 */
	private static final int TICKING_RADIUS = 2;

	/**
	 * Our own ticket type: it loads, it simulates, and it keeps the dimension awake, and it is
	 * <em>not</em> persisted, so nothing about it can survive a restart as a chunk that never unloads.
	 */
	private static final TicketType TICKING = new TicketType(TicketType.NO_TIMEOUT,
			TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);

	/** Where a companion was the last time anything saw him, and whether he was following. */
	private record Seen(UUID owner, ResourceKey<Level> level, BlockPos at, boolean following) {
	}

	/** Where a ticket of ours is: the dimension and the packed chunk it was taken on. */
	private record Held(ResourceKey<Level> level, long chunk) {
	}

	/** A return that is owed right now: its deadline, whether he has been told, and the ticket held. */
	private record Watch(long expiresAt, boolean told, Held held) {
		Watch withDeadline(long tick) {
			return new Watch(tick, told, held);
		}

		Watch withTold(boolean value) {
			return new Watch(expiresAt, value, held);
		}

		Watch withHeld(Held value) {
			return new Watch(expiresAt, told, value);
		}
	}

	private static final Map<UUID, Seen> SEEN = new HashMap<>();
	private static final Map<UUID, Watch> WATCHES = new HashMap<>();

	private CrossDimensionFollow() {
	}

	/**
	 * Remember where a companion was. Called from his own tick while he still has one, and from the
	 * server thread's scan for every body in a loaded level: once he is inert nothing in his own tick
	 * runs, which is exactly the state that has to be escaped.
	 */
	public static synchronized void seen(Entity entity) {
		if (!(entity instanceof CobbieEntity cobbie)) return;
		if (cobbie.getOwner() == null) return;
		SEEN.put(cobbie.getUUID(), new Seen(cobbie.getOwner(), cobbie.level().dimension(),
				cobbie.blockPosition().immutable(), cobbie.isFollowing()));
	}

	/** Called from his own tick, whenever he is ticking: this is what makes him findable later. */
	public static synchronized void remember(CobbieEntity cobbie) {
		seen(cobbie);
	}

	/** Called once per server tick, from outside any entity tick. */
	public static synchronized void tick(MinecraftServer server) {
		if (server.getTickCount() % 20 == 0) {
			for (ServerLevel level : server.getAllLevels()) {
				for (Entity entity : level.getAllEntities()) {
					seen(entity);
				}
			}
		}
		if (SEEN.isEmpty() && WATCHES.isEmpty()) return;
		Set<UUID> known = new HashSet<>(SEEN.keySet());
		known.addAll(WATCHES.keySet());
		for (UUID cobbieId : known) {
			decide(server, cobbieId);
		}
	}

	/** One companion, one server tick: is a chunk owed to him, and if so is this the right chunk? */
	private static void decide(MinecraftServer server, UUID cobbieId) {
		Seen seen = SEEN.get(cobbieId);
		if (seen == null) {
			drop(server, cobbieId);            // nothing knows where he is: hold nothing for him
			return;
		}
		ServerPlayer owner = server.getPlayerList().getPlayer(seen.owner());
		ServerLevel hisLevel = server.getLevel(seen.level());
		if (owner == null || hisLevel == null) {
			drop(server, cobbieId);            // owner offline: nothing to follow
			return;
		}
		if (!seen.following()) {
			drop(server, cobbieId);            // told to stay: no return is owed
			return;
		}

		Watch watch = WATCHES.computeIfAbsent(cobbieId, id -> new Watch(-1, false, null));
		Entity found = hisLevel.getEntity(cobbieId);
		boolean inSameWorld = owner.level().dimension().equals(seen.level())
				|| (found != null && found.level().dimension().equals(owner.level().dimension()));
		long now = server.getTickCount();
		if (inSameWorld) {
			// A body in the owner's world is not automatically a body that ticks: past the owner's
			// ticking distance his chunk is loaded and not simulated, and nothing in his own tick runs
			// to bring him home. The hold is owed only while he is outside the separation limit.
			double distSq = distanceSq(owner, found, seen.at());
			int limit = CobbieConfig.getSeparationLimitBlocks();
			if (distSq <= (double) limit * limit) {
				drop(server, cobbieId);        // he is home: nothing is owed
				return;
			}
			if (watch.expiresAt() < 0) {
				watch = watch.withDeadline(now + RETURN_TICKET_TICKS);
				WATCHES.put(cobbieId, watch);
			}
			if (now > watch.expiresAt()) {
				drop(server, cobbieId);
				tell(owner, "I could not walk back to you from " + Math.round(Math.sqrt(distSq))
						+ " blocks away. Come and get me, or call me from closer.");
				Cobbie.LOGGER.info("Cobbie: stopped holding his chunk open after {} ticks at {} blocks",
						RETURN_TICKET_TICKS, Math.round(Math.sqrt(distSq)));
				return;
			}
			hold(server, hisLevel, found, seen, cobbieId, watch, distSq);
			return;
		}

		// Another dimension: he walks to a portal, which cannot happen from inside a tick that does
		// not run either, so the same ticket carries the crossing.
		if (watch.expiresAt() < 0) {
			watch = watch.withDeadline(now + TICKET_TICKS);
			WATCHES.put(cobbieId, watch);
		}
		if (now > watch.expiresAt()) {
			drop(server, cobbieId);
			tell(owner, "I could not get through to you — I am still on this side. Come back, or"
					+ " leave a portal where I can reach it.");
			return;
		}
		if (found == null && !watch.told()) {
			watch = watch.withTold(true);
			WATCHES.put(cobbieId, watch);
			Cobbie.LOGGER.info("Cobbie: holding his chunk open while the owner is in another dimension");
		}
		hold(server, hisLevel, found, seen, cobbieId, watch, -1);
	}

	/**
	 * Hold a chunk in his own dimension entity-ticking, and move the hold with him as he walks.
	 *
	 * <p>The ticket has to follow him: he walks out of the chunk he froze in within a few seconds, and
	 * a ticket left behind would let him go inert in the next one. His own tick is what reports the new
	 * position, so the hold only moves while the hold is working.
	 */
	private static void hold(MinecraftServer server, ServerLevel hisLevel, Entity found, Seen seen,
							 UUID cobbieId, Watch watch, double distSq) {
		// His own position when he is in the level; otherwise where he was last seen, which is the
		// only fact available about a body whose chunk has been unloaded.
		BlockPos at = found != null ? found.blockPosition().immutable() : seen.at();
		long chunk = ChunkPos.pack(at.getX() >> 4, at.getZ() >> 4);
		if (watch.held() == null) {
			// The read is only honest before the ticket exists: once it is added, the game answers "yes,
			// this chunk ticks" because of the ticket, and releasing on that answer makes the ticket
			// flicker on and off every tick while the body never gets a whole tick to walk in.
			if (hisLevel.isPositionEntityTicking(at)) return;
			takeTicket(hisLevel, seen, cobbieId, watch, chunk, distSq);
			return;
		}
		if (watch.held().chunk() != chunk || !watch.held().level().equals(seen.level())) {
			// He walked into another chunk. A ticket left behind would let him go inert in the next one.
			release(server, watch);
			takeTicket(hisLevel, seen, cobbieId, watch, chunk, distSq);
		}
	}

	private static void takeTicket(ServerLevel level, Seen seen, UUID cobbieId, Watch watch, long chunk,
								   double distSq) {
		level.getChunkSource().addTicketWithRadius(TICKING, ChunkPos.unpack(chunk), TICKING_RADIUS);
		WATCHES.put(cobbieId, watch.withHeld(new Held(seen.level(), chunk)));
		Cobbie.LOGGER.info("Cobbie: holding his chunk ticking{} blocks from his owner",
				distSq < 0 ? " across a dimension," : " " + Math.round(Math.sqrt(distSq)));
	}

	/** Release everything, for a server stop or a test teardown. */
	public static synchronized void releaseAll(MinecraftServer server) {
		for (Watch watch : WATCHES.values()) {
			release(server, watch);
		}
		WATCHES.clear();
		SEEN.clear();
	}

	/** Forget one companion: it died, was removed, or was replaced. */
	public static synchronized void forget(UUID cobbieId, MinecraftServer server) {
		drop(server, cobbieId);
		SEEN.remove(cobbieId);
	}

	/** Where he was last seen: his dimension and the block he stood on, or null. */
	public record Whereabouts(ResourceKey<Level> level, BlockPos at) {
	}

	public static synchronized Whereabouts whereabouts(UUID cobbieId) {
		Seen seen = SEEN.get(cobbieId);
		return seen == null ? null : new Whereabouts(seen.level(), seen.at());
	}

	/**
	 * Bring a companion who is not loaded back into the level, so a command addressed to him can
	 * actually reach him.
	 *
	 * <p>His last known chunk gets the same ticking ticket the return uses, and then one chunk is
	 * loaded on this thread — the blocking load vanilla does for a portal or a teleport. The ticket is
	 * recorded against him, so the server tick owns it from here: it follows him home and is released
	 * on every exit, including "he stopped following", where it is dropped without his tick running.
	 *
	 * @return the body, or null when he is not where the table says he is
	 */
	public static synchronized CobbieEntity wake(MinecraftServer server, UUID cobbieId) {
		Whereabouts where = whereabouts(cobbieId);
		if (where == null) return null;
		ServerLevel level = server.getLevel(where.level());
		if (level == null) return null;
		ChunkPos chunk = ChunkPos.containing(where.at());
		level.getChunkSource().addTicketWithRadius(TICKING, chunk, TICKING_RADIUS);
		level.getChunk(chunk.getMinBlockX() >> 4, chunk.getMinBlockZ() >> 4, ChunkStatus.FULL, true);
		Entity entity = level.getEntity(cobbieId);
		if (!(entity instanceof CobbieEntity cobbie) || cobbie.isRemoved() || !cobbie.isAlive()) {
			level.getChunkSource().removeTicketWithRadius(TICKING, chunk, TICKING_RADIUS);
			return null;
		}
		Watch watch = WATCHES.getOrDefault(cobbieId, new Watch(-1, false, null));
		WATCHES.put(cobbieId, watch.withHeld(new Held(where.level(), chunk.pack())));
		seen(cobbie);
		return cobbie;
	}

	/** The chunk the server tick is holding open for him, or null: read back, never assumed. */
	public static synchronized BlockPos heldChunk(UUID cobbieId) {
		Watch watch = WATCHES.get(cobbieId);
		if (watch == null || watch.held() == null) return null;
		ChunkPos chunk = ChunkPos.unpack(watch.held().chunk());
		return new BlockPos(chunk.getMinBlockX(), 0, chunk.getMinBlockZ());
	}

	/** How many chunks he is holding entity-ticking right now; zero when nothing is owed. */
	public static synchronized int pending() {
		int held = 0;
		for (Watch watch : WATCHES.values()) {
			if (watch.held() != null) held++;
		}
		return held;
	}

	private static double distanceSq(ServerPlayer owner, Entity found, BlockPos lastSeen) {
		return found != null
				? owner.distanceToSqr(found)
				: owner.distanceToSqr(lastSeen.getX() + 0.5, lastSeen.getY(), lastSeen.getZ() + 0.5);
	}

	private static void drop(MinecraftServer server, UUID cobbieId) {
		Watch watch = WATCHES.remove(cobbieId);
		if (watch != null) release(server, watch);
	}

	private static void release(MinecraftServer server, Watch watch) {
		if (watch.held() == null) return;
		ServerLevel level = server == null ? null : server.getLevel(watch.held().level());
		if (level == null) return;
		level.getChunkSource().removeTicketWithRadius(TICKING, ChunkPos.unpack(watch.held().chunk()),
				TICKING_RADIUS);
	}

	private static void tell(ServerPlayer owner, String line) {
		owner.sendSystemMessage(net.minecraft.network.chat.Component.literal("§e[Cobbie] §f" + line));
	}
}
