package com.rishi.cobbie;

import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.command.CobbieCommands;
import com.rishi.cobbie.command.SpawnCobbieCommand;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntities;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Common entrypoint: entity type, config, commands, and the two server-side pumps.
 *
 * <p>Chat handling and the tick pump live here rather than in a server entrypoint because Fabric
 * has no {@code ServerModInitializer} in this version; the registration itself is guarded so a
 * dedicated server missing the message API cannot stop the mod loading.
 */
public class Cobbie implements ModInitializer {
	public static final String MOD_ID = "cobbie";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static int ticksSinceMemorySave;
	/** Fabric's after-damage event omits the post-armor amount, so compare real health around the hit. */
	private static final Map<LivingEntity, DamageVitals> THORNS_BEFORE = new WeakHashMap<>();

	private record DamageVitals(float health, float absorption) {
		float total() {
			return health + absorption;
		}
	}

	@Override
	public void onInitialize() {
		CobbieEntities.register();          // entity type must exist before anything spawns one
		CobbieConfig.loadAndApply();        // reads config/cobbie.json; does no network I/O
		// Registered on both sides: the server sends it from mobInteract, the client draws from it.
		net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay()
				.register(com.rishi.cobbie.net.CobbiePanelPayload.TYPE,
						com.rishi.cobbie.net.CobbiePanelPayload.CODEC);
		// A line he said, for the listeners' own machines to speak. No audio crosses the wire.
		net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay()
				.register(com.rishi.cobbie.net.CobbieSpeechPayload.TYPE,
						com.rishi.cobbie.net.CobbieSpeechPayload.CODEC);
		SpawnCobbieCommand.register();
		CobbieCommands.register();
		net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register(
				(living, source) -> com.rishi.cobbie.lifecycle.RespawnController.onDeath(living, source));
		net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.ALLOW_DAMAGE.register(
				(living, source, amount) -> {
					if (source.is(DamageTypes.THORNS)) {
						THORNS_BEFORE.put(living, new DamageVitals(living.getHealth(), living.getAbsorptionAmount()));
					}
					return true;
				});
		net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.register(
				(living, source, damageTaken, originalAmount, blocked) -> {
					if (!source.is(DamageTypes.THORNS)) return;
					DamageVitals before = THORNS_BEFORE.remove(living);
					if (before == null || living.getHealth() + living.getAbsorptionAmount() >= before.total()) return;
					if (source.getEntity() instanceof CobbieEntity cobbie) {
						cobbie.narrate(living == cobbie ? "thorns hurt me" : "my thorns hurt");
					} else if (living instanceof CobbieEntity cobbie) {
						cobbie.narrate("thorns hurt me");
					}
				});
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			THORNS_BEFORE.clear();
			com.rishi.cobbie.lifecycle.RespawnController.startSession(server);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			THORNS_BEFORE.clear();
			com.rishi.cobbie.lifecycle.RespawnController.stopSession(server);
			// A ticket that outlives the server is a chunk that never unloads in the next session.
			com.rishi.cobbie.entity.CrossDimensionFollow.releaseAll(server);
		});
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_LOAD.register(
				com.rishi.cobbie.lifecycle.RespawnController::onEntityLoad);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_UNLOAD.register(
				com.rishi.cobbie.lifecycle.RespawnController::onEntityUnload);
		try {
			net.fabricmc.fabric.api.message.v1.ServerMessageEvents.CHAT_MESSAGE.register(
					(message, sender, params) -> CobbieBrain.handleChat(message, sender));
			ServerTickEvents.END_SERVER_TICK.register(server -> {
				CobbieBrain.onServerTick(server);
				com.rishi.cobbie.lifecycle.RespawnController.tick(server);
				// A companion whose chunk is unloaded does not tick, so a pending portal crossing has to
				// be driven from here rather than from his own tick.
				com.rishi.cobbie.entity.CrossDimensionFollow.tick(server);
				// Memory writes are batched, not per-message: 30s is invisible to the player and
				// keeps a chatty session from rewriting the file on every turn.
				if (++ticksSinceMemorySave >= 600) {
					ticksSinceMemorySave = 0;
					CobbieMemory.save();
				}
			});
			ServerTickEvents.END_SERVER_TICK.register(server -> { });
			LOGGER.info("Cobbie {} ready - say his name (◕‿◕)", version());
		} catch (Throwable t) {
			LOGGER.warn("Cobbie tick wiring unavailable on this side: {}", t.toString());
		}
	}

	/** The real version from the mod metadata, so the boot line can be trusted as evidence. */
	public static String version() {
		return FabricLoader.getInstance().getModContainer(MOD_ID)
				.map(container -> container.getMetadata().getVersion().getFriendlyString())
				.orElse("unknown");
	}
}
