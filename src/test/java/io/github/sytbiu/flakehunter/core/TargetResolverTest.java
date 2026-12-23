package io.github.sytbiu.flakehunter.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class TargetResolverTest {

	private final TestId plain = new TestId("u1", "com.shop.CheckoutTest", "addsUp", "", "addsUp()");
	private final TestId intOverload = new TestId("u2", "com.shop.CheckoutTest", "limit", "int", "limit(int)");
	private final TestId stringOverload = new TestId("u3", "com.shop.CheckoutTest", "limit", "java.lang.String", "limit(String)");
	private final TestId nested = new TestId("u4", "com.shop.CartTest$WhenEmpty", "isFree", "", "isFree()");
	private final TestId otherPackage = new TestId("u5", "com.admin.CheckoutTest", "addsUp", "", "addsUp()");
	private final List<TestId> tests = List.of(plain, intOverload, stringOverload, nested, otherPackage);

	@Test
	void acceptsTheUsualSpellings() {
		assertEquals(plain, TargetResolver.resolve("com.shop.CheckoutTest#addsUp", tests));
		assertEquals(plain, TargetResolver.resolve("shop.CheckoutTest.addsUp", tests));
		assertEquals(nested, TargetResolver.resolve("CartTest$WhenEmpty#isFree", tests));
		assertEquals(nested, TargetResolver.resolve("CartTest.WhenEmpty#isFree", tests));
		assertEquals(nested, TargetResolver.resolve("WhenEmpty#isFree", tests));
		assertEquals(intOverload, TargetResolver.resolve("CheckoutTest#limit(int)", tests));
		assertEquals(stringOverload, TargetResolver.resolve("CheckoutTest#limit(String)", tests));
		assertEquals(stringOverload, TargetResolver.resolve("CheckoutTest#limit(java.lang.String)", tests));
	}

	@Test
	void ambiguousNamesAreRefusedWithTheCandidates() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> TargetResolver.resolve("CheckoutTest#addsUp", tests));
		assertTrue(e.getMessage().contains("com.shop.CheckoutTest#addsUp"));
		assertTrue(e.getMessage().contains("com.admin.CheckoutTest#addsUp"));
		assertThrows(IllegalArgumentException.class, () -> TargetResolver.resolve("CheckoutTest#limit", tests));
	}

	@Test
	void unknownNamesSuggestSimilarOnes() {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> TargetResolver.resolve("CheckoutTest#add", tests));
		assertTrue(e.getMessage().contains("Similar"), e.getMessage());
	}

	@Test
	void doesNotMatchAClassNameSuffixInsideAWord() {
		assertThrows(IllegalArgumentException.class, () -> TargetResolver.resolve("outTest#addsUp", tests));
	}

}
