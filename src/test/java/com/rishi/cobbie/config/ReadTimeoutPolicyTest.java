package com.rishi.cobbie.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A local model pays for its own load on the first request; a hosted one does not.
 *
 * <p>The number is from a measured failure, not a preference: {@code lfm2.5:8b} took 32.4 s to load
 * beside a running client while the default read timeout was 30 s, so Cobbie's first chat came back as
 * "the AI took too long to answer" and the model answered a moment later to nobody. A hosted endpoint
 * keeps the short timeout, because a hung hosted call must surface while the player is still looking.
 */
class ReadTimeoutPolicyTest {

	@Test
	void aLocalModelGetsEnoughRoomToLoad() {
		assertEquals(120, CobbieConfig.readTimeoutFor("ollama", 30));
		assertEquals(120, CobbieConfig.readTimeoutFor("ollama", 5));
	}

	@Test
	void anExplicitLongerTimeoutIsKept() {
		assertEquals(300, CobbieConfig.readTimeoutFor("ollama", 300));
	}

	@Test
	void aHostedEndpointKeepsItsConfiguredTimeout() {
		assertEquals(30, CobbieConfig.readTimeoutFor("openai", 30));
		assertEquals(12, CobbieConfig.readTimeoutFor("openai", 12));
	}
}
