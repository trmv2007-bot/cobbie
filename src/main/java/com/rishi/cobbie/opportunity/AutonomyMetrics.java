package com.rishi.cobbie.opportunity;

import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.task.TaskPlan;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

public final class AutonomyMetrics {

	public enum Activity {
		HUNT, COLLECT, TIDY, GATHER, RETURN, PROTECT, FIGHT, FARM, BUILD, HELP, FIND, INTERACT, TRADE, OTHER;

		public String label() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	public record ActivityCounts(int offered, int chosen, int started, int completed,
			int failed, int cancelled, int expired) {
		ActivityCounts offer() {
			return new ActivityCounts(offered + 1, chosen, started, completed, failed, cancelled, expired);
		}

		ActivityCounts choose() {
			return new ActivityCounts(offered, chosen + 1, started, completed, failed, cancelled, expired);
		}

		ActivityCounts start() {
			return new ActivityCounts(offered, chosen, started + 1, completed, failed, cancelled, expired);
		}

		ActivityCounts finish(TaskPlan.Status status) {
			return switch (status) {
				case COMPLETED -> new ActivityCounts(offered, chosen, started, completed + 1, failed, cancelled, expired);
				case FAILED -> new ActivityCounts(offered, chosen, started, completed, failed + 1, cancelled, expired);
				case CANCELLED -> new ActivityCounts(offered, chosen, started, completed, failed, cancelled + 1, expired);
				case EXPIRED -> new ActivityCounts(offered, chosen, started, completed, failed, cancelled, expired + 1);
				default -> this;
			};
		}
	}

	public record Snapshot(long startedAtMillis, long elapsedMillis, int offerCycles, int nothingOffered,
			int choices, int waits, int rejected, int refusedStarts, int started, int completed, int failed,
			int cancelled, int expired, int ownerInterruptions, long activeMillis,
			Map<Activity, ActivityCounts> activities) {
		public Snapshot {
			EnumMap<Activity, ActivityCounts> copy = new EnumMap<>(Activity.class);
			for (Activity activity : Activity.values()) {
				copy.put(activity, activities == null ? new ActivityCounts(0, 0, 0, 0, 0, 0, 0)
						: activities.getOrDefault(activity, new ActivityCounts(0, 0, 0, 0, 0, 0, 0)));
			}
			activities = Collections.unmodifiableMap(copy);
		}

		public double completionRate() {
			return started == 0 ? 0.0 : completed / (double) started;
		}

		public double waitRate() {
			int decisions = choices + waits + rejected;
			return decisions == 0 ? 0.0 : (waits + rejected) / (double) decisions;
		}

		public double ownerInterruptionRate() {
			return started == 0 ? 0.0 : ownerInterruptions / (double) started;
		}

		public double activePresenceRate() {
			return elapsedMillis <= 0 ? 0.0 : activeMillis / (double) elapsedMillis;
		}
	}

	private final long startedAtMillis;
	private final EnumMap<Activity, ActivityCounts> activities = new EnumMap<>(Activity.class);
	private int offerCycles;
	private int nothingOffered;
	private int choices;
	private int waits;
	private int rejected;
	private int refusedStarts;
	private int started;
	private int completed;
	private int failed;
	private int cancelled;
	private int expired;
	private int ownerInterruptions;
	private long activeMillis;
	private long activePlanId;
	private Activity activeActivity;
	private long activeStartedAtMillis;

	public AutonomyMetrics() {
		this(System.currentTimeMillis());
	}

	public AutonomyMetrics(long startedAtMillis) {
		this.startedAtMillis = startedAtMillis;
		for (Activity activity : Activity.values()) {
			activities.put(activity, new ActivityCounts(0, 0, 0, 0, 0, 0, 0));
		}
	}

	public static Activity classify(Opportunity opportunity) {
		if (opportunity == null) return Activity.OTHER;
		return switch (opportunity.kind()) {
			case RETURN -> Activity.RETURN;
			case PROTECT -> Activity.PROTECT;
			case FIGHT -> Activity.FIGHT;
			case FARM -> Activity.FARM;
			case BUILD -> Activity.BUILD;
			case HELP -> Activity.HELP;
			case FIND -> Activity.FIND;
			case INTERACT -> Activity.INTERACT;
			case TRADE -> Activity.TRADE;
			case MINE -> opportunity.request().startsWith("clearing the rubble") ? Activity.TIDY : Activity.GATHER;
			case REPLENISH -> opportunity.steps().stream()
					.anyMatch(step -> ActionVocabulary.ATTACK.equals(step.action())) ? Activity.HUNT : Activity.COLLECT;
			default -> Activity.OTHER;
		};
	}

	public void offered(Shortlist shortlist, long nowMillis) {
		if (shortlist == null || shortlist.isEmpty()) return;
		offerCycles++;
		for (Opportunity opportunity : shortlist.items()) {
			Activity activity = classify(opportunity);
			activities.put(activity, activities.get(activity).offer());
		}
	}

	public void nothingOffered(long nowMillis) {
		nothingOffered++;
	}

	public void chosen(Opportunity opportunity, long nowMillis) {
		choices++;
		Activity activity = classify(opportunity);
		activities.put(activity, activities.get(activity).choose());
	}

	public void waited(OpportunitySelector.Origin origin, long nowMillis) {
		if (origin == OpportunitySelector.Origin.MODEL_REJECTED) waits++;
		else rejected++;
	}

	public void refusedStart(long nowMillis) {
		refusedStarts++;
	}

	public void started(long planId, Activity activity, long nowMillis) {
		if (planId <= 0 || activePlanId != 0) return;
		activePlanId = planId;
		activeActivity = activity == null ? Activity.OTHER : activity;
		activeStartedAtMillis = nowMillis;
		started++;
		activities.put(activeActivity, activities.get(activeActivity).start());
	}

	public void settled(long planId, TaskPlan.Status status, long nowMillis) {
		finish(planId, status, nowMillis, false);
	}

	public void ownerInterrupted(long planId, long nowMillis) {
		finish(planId, TaskPlan.Status.CANCELLED, nowMillis, true);
	}

	public Snapshot snapshot(long nowMillis) {
		long inFlight = activePlanId == 0 ? 0L : Math.max(0L, nowMillis - activeStartedAtMillis);
		return new Snapshot(startedAtMillis, Math.max(0L, nowMillis - startedAtMillis), offerCycles,
				nothingOffered, choices, waits, rejected, refusedStarts, started, completed, failed, cancelled,
				expired, ownerInterruptions, activeMillis + inFlight, activities);
	}

	private void finish(long planId, TaskPlan.Status status, long nowMillis, boolean ownerInterrupted) {
		if (planId <= 0 || planId != activePlanId || status == null) return;
		if (status != TaskPlan.Status.COMPLETED && status != TaskPlan.Status.FAILED
				&& status != TaskPlan.Status.CANCELLED && status != TaskPlan.Status.EXPIRED) return;
		activeMillis += Math.max(0L, nowMillis - activeStartedAtMillis);
		Activity activity = activeActivity;
		activePlanId = 0;
		activeActivity = null;
		activeStartedAtMillis = 0L;
		activities.put(activity, activities.get(activity).finish(status));
		switch (status) {
			case COMPLETED -> completed++;
			case FAILED -> failed++;
			case CANCELLED -> cancelled++;
			case EXPIRED -> expired++;
			default -> {
			}
		}
		if (ownerInterrupted) ownerInterruptions++;
	}
}
