package com.rishi.cobbie.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;

/**
 * His navigation, with a second rule on top of {@link GateAwareNavigation}: a route a standing body
 * cannot take is tried again with the crawling body.
 *
 * <p>The pathfinder sizes its search grid from the body it is asked about — {@code WalkNodeEvaluator}
 * reads {@code mob.getBbWidth()} and {@code getBbHeight()} once per search — so a one-block tunnel is
 * not a narrow route to a body that stands taller than that, it is no route at all. A companion who
 * reported "no path" at a gate-height gap, or at a tunnel the owner had just crawled through, was
 * answering a question about the wrong body.
 *
 * <p><b>A route that stops short is not a route.</b> The finder answers with the closest node it could
 * reach rather than with nothing, so a null check alone would never see this: the standing search comes
 * back with a path that ends at the tunnel mouth, which reads as success to every caller downstream. The
 * test is {@link Path#canReach()}, the path's own record of whether it arrived.
 *
 * <p><b>The finder and the verb share one answer.</b> The retry is not a second opinion: if the standing
 * route reaches the target it is used unchanged, and the crawling body is only worn when the standing
 * search did not arrive and the second search does. If the second search does not arrive either, he
 * stands back up and the standing answer is what is returned — a body left small for a route it cannot
 * walk is a smaller companion for no reason.
 *
 * <p>He stays small until the route is finished. Standing up halfway along a route cut for a short body
 * would leave him too tall for the part he has not walked yet; {@code CobbieEntity.crawlTick} stands him
 * up the moment there is no route left and the standing box fits where he is.
 */
final class CrawlAwareNavigation extends GateAwareNavigation {

	private final CobbieEntity cobbie;

	CrawlAwareNavigation(CobbieEntity cobbie, Level level) {
		super(cobbie, level);
		this.cobbie = cobbie;
	}

	@Override
	public Path createPath(BlockPos pos, int maxRange) {
		Path standing = super.createPath(pos, maxRange);
		if (reaches(standing)) return standing;
		if (!cobbie.crawl()) return standing;
		Path crawling = super.createPath(pos, maxRange);
		if (reaches(crawling)) return crawling;
		cobbie.standUp();
		return standing;
	}

	@Override
	public Path createPath(Entity entity, int maxRange) {
		Path standing = super.createPath(entity, maxRange);
		if (reaches(standing)) return standing;
		if (!cobbie.crawl()) return standing;
		Path crawling = super.createPath(entity, maxRange);
		if (reaches(crawling)) return crawling;
		cobbie.standUp();
		return standing;
	}

	/** Did the finder actually arrive, rather than hand back the closest it could reach? */
	private static boolean reaches(Path path) {
		return path != null && path.canReach();
	}
}
