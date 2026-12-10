package com.rishi.cobbie.entity;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who owns whom, answered without asking the world where anybody is standing.
 *
 * <h2>Why this exists</h2>
 * Every owner command used to find the companion by searching the owner's own level for a loaded
 * entity. Past the owner's ticking distance a body is still in the level but the search's premise is
 * not: his chunk can be unloaded entirely, and a companion in another dimension was never in that
 * search at all. The owner then got "spawn me with /spawncobbie first" about a companion who existed
 * and was alive — a wrong answer to a person, and the most expensive one this mod can give.
 *
 * <p>The link is written where ownership is decided (spawn, claim, load from disk) and removed where
 * the body leaves the world. A static table is enough because a server is one process; it is
 * rewritten by the first companion to load after a restart.
 */
public final class CompanionLink {

	private static final Map<UUID, UUID> BY_OWNER = new ConcurrentHashMap<>();

	private CompanionLink() {
	}

	/** Record this companion as its owner's. Called wherever ownership is set or read from disk. */
	public static void link(CobbieEntity cobbie) {
		UUID owner = cobbie.getOwner();
		if (owner != null) BY_OWNER.put(owner, cobbie.getUUID());
	}

	/** The body left the world: it died, was removed, or was replaced. */
	public static void unlink(CobbieEntity cobbie) {
		UUID owner = cobbie.getOwner();
		if (owner != null) BY_OWNER.remove(owner, cobbie.getUUID());
	}

	/** Does this player have a companion recorded anywhere? */
	public static boolean has(UUID owner) {
		return owner != null && BY_OWNER.containsKey(owner);
	}

	/** The recorded companion's id, or null. */
	public static UUID companionOf(UUID owner) {
		return owner == null ? null : BY_OWNER.get(owner);
	}

	/**
	 * His companion in any loaded level, alive.
	 *
	 * <p>This is the lookup that has to work at five hundred blocks: his chunk can be loaded there
	 * while the owner's level search still finds him, and it can be unloaded, in which case
	 * {@link #wake} is the next step rather than a claim that he does not exist.
	 */
	public static CobbieEntity findLoaded(MinecraftServer server, UUID owner) {
		UUID id = companionOf(owner);
		if (id == null) return null;
		for (ServerLevel level : server.getAllLevels()) {
			Entity entity = level.getEntity(id);
			if (entity instanceof CobbieEntity cobbie && !cobbie.isRemoved() && cobbie.isAlive()) {
				return cobbie;
			}
		}
		return null;
	}

	/** How many owners have a companion recorded; for a test to read the table back. */
	public static int size() {
		return BY_OWNER.size();
	}

	/** Forget everything, for a test teardown between worlds. */
	public static void clear() {
		BY_OWNER.clear();
	}
}
