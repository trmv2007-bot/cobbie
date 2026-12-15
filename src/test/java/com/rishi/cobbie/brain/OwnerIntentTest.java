package com.rishi.cobbie.brain;

import com.rishi.cobbie.brain.OwnerIntent.Kind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The gate that keeps a question from being treated as a failed order. The four lines are Rishi's
 * first real session with Spark, read out of logs/latest.log on 2026-12-15.
 */
class OwnerIntentTest {

	@Test
	void theQuestionsFromTheSessionAreQuestions() {
		assertEquals(Kind.QUESTION, OwnerIntent.classify("what do u have?"));
		assertEquals(Kind.QUESTION,
				OwnerIntent.classify("scan the location and tell me if u find any caves"));
	}

	@Test
	void theOrdersFromTheSessionAreOrders() {
		assertEquals(Kind.ORDER, OwnerIntent.classify("mine some logs for me"));
		assertEquals(Kind.ORDER, OwnerIntent.classify("mine wood for me"));
	}

	@Test
	void aGreetingIsTalkNotAFailedOrder() {
		assertEquals(Kind.TALK, OwnerIntent.classify("hello"));
		assertEquals(Kind.TALK, OwnerIntent.classify("thanks"));
		assertEquals(Kind.TALK, OwnerIntent.classify("good morning"));
	}

	@Test
	void politeRequestsAreOrdersAndInformationAsksAreQuestions() {
		assertEquals(Kind.ORDER, OwnerIntent.classify("cobbie could you find me some unobtainium"));
		assertEquals(Kind.ORDER, OwnerIntent.classify("cobbie put a torch down here"));
		assertEquals(Kind.QUESTION, OwnerIntent.classify("is there coal nearby?"));
		assertEquals(Kind.QUESTION, OwnerIntent.classify("tell me what you see"));
		assertEquals(Kind.QUESTION, OwnerIntent.classify("do you have any wood"));
	}

	@Test
	void theGateIsCaseAndPunctuationTolerant() {
		assertEquals(Kind.QUESTION, OwnerIntent.classify("WHAT DO U HAVE"));
		assertEquals(Kind.TALK, OwnerIntent.classify("Hello, Cobbie!"));
		assertEquals(Kind.TALK, OwnerIntent.classify("   "));
	}
}
