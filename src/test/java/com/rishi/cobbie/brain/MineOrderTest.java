package com.rishi.cobbie.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The kind noun in an owner's mine order, lifted out so the world can find the block. */
class MineOrderTest {

	@Test
	void theSessionOrdersNameTheirKind() {
		assertEquals("logs", MineOrder.kind("mine some logs for me"));
		assertEquals("wood", MineOrder.kind("mine wood for me"));
	}

	@Test
	void namedBlocksKeepTheirKindWords() {
		assertEquals("oak logs", MineOrder.kind("mine some oak logs for me"));
		assertEquals("iron ore", MineOrder.kind("cobbie mine iron ore"));
		assertEquals("stone", MineOrder.kind("mine the stone in front of me"));
		assertEquals("oak logs", MineOrder.kind("mine 3 oak logs please"));
	}

	@Test
	void questionsAndNonMineOrdersHaveNoMineKind() {
		assertNull(MineOrder.kind("what do u have?"));
		assertNull(MineOrder.kind("scan the location and tell me if u find any caves"));
		assertNull(MineOrder.kind("hello"));
		assertNull(MineOrder.kind("cobbie bring me 16 iron"));
		assertNull(MineOrder.kind("cobbie harvest the wheat"));
	}

	@Test
	void aDeicticBlockIsNotAKind() {
		assertNull(MineOrder.kind("cobbie dig that block"));
		assertNull(MineOrder.kind("mine something"));
	}
}
