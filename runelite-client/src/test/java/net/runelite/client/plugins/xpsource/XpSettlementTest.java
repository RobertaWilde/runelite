package net.runelite.client.plugins.xpsource;

import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Assert;
import org.junit.Test;

public class XpSettlementTest
{
	@Test
	public void testAdditiveThenMultiplicativeOrder()
	{
		// base 100, team bonus +25 (additive), double xp x2, item x1.5
		// (100 + 25) * 2 * 1.5 = 375
		XpSettlement settlement = new XpSettlement()
			.setBase(100)
			.addSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 25))
			.addSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0))
			.addSource(new XpSource("bonus_item", "Bonus item", XpSourceType.MULTIPLICATIVE, 1.5))
			.settle();

		assertEquals(375, settlement.getFinalXp());
		assertFalse(settlement.isCapped());

		List<XpBreakdownEntry> breakdown = settlement.getBreakdown();
		assertEquals(6, breakdown.size());
		assertOrder(breakdown,
			XpSourceType.BASE,
			XpSourceType.ADDITIVE,
			XpSourceType.MULTIPLICATIVE,
			XpSourceType.MULTIPLICATIVE,
			XpSourceType.CAP,
			XpSourceType.ROUNDING);
		assertEquals(100, breakdown.get(0).getAfter(), 0);
		assertEquals(125, breakdown.get(1).getAfter(), 0);
		assertEquals(250, breakdown.get(2).getAfter(), 0);
		assertEquals(375, breakdown.get(3).getAfter(), 0);
		assertEquals(375, breakdown.get(4).getAfter(), 0);
		assertEquals(375, breakdown.get(5).getAfter(), 0);
		for (int i = 0; i < breakdown.size(); ++i)
		{
			assertEquals(i, breakdown.get(i).getApplicationOrder());
		}
	}

	@Test
	public void testZeroMultiplicativeSourceForcesZero()
	{
		XpSettlement settlement = new XpSettlement()
			.setBase(100)
			.addSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 50))
			.addSource(new XpSource("dead_multiplier", "Zeroed factor", XpSourceType.MULTIPLICATIVE, 0.0))
			.addSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0))
			.settle();

		assertEquals(0, settlement.getFinalXp());
		assertEquals(1, settlement.getWarnings().size());
		assertTrue(settlement.getWarnings().get(0).contains("dead_multiplier"));
	}

	@Test
	public void testCapClampsBeforeRounding()
	{
		// (100 + 20) * 10 = 1200, capped to 500.5, then rounded half up to 501
		XpSettlement settlement = new XpSettlement(500.5)
			.setBase(100)
			.addSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 20))
			.addSource(new XpSource("event", "Event", XpSourceType.MULTIPLICATIVE, 10))
			.settle();

		assertTrue(settlement.isCapped());
		assertEquals(1200, settlement.getUncappedXp(), 0);
		assertEquals(500.5, settlement.getResult().getCap(), 0);
		assertEquals(501, settlement.getFinalXp());
		assertEquals(1, settlement.getWarnings().size());

		XpBreakdownEntry capEntry = settlement.getBreakdown().stream()
			.filter(entry -> entry.getType() == XpSourceType.CAP)
			.findFirst()
			.orElseThrow(AssertionError::new);
		assertEquals(XpSourceType.CAP, capEntry.getType());
		assertEquals(1200, capEntry.getBefore(), 0);
		assertEquals(500.5, capEntry.getAfter(), 0);
	}

	@Test
	public void testRoundingHappensOnceAtTheEnd()
	{
		// exact half boundary rounds up, with no intermediate rounding
		XpSettlement halfUp = new XpSettlement().setBase(100.5).settle();
		assertEquals(101, halfUp.getFinalXp());

		// chained factors accumulate without intermediate rounding:
		// 10 * 1.001 * 1.001 = 10.02001 -> 10
		XpSettlement chained = new XpSettlement()
			.setBase(10)
			.addSource(new XpSource("f1", "Factor 1", XpSourceType.MULTIPLICATIVE, 1.001))
			.addSource(new XpSource("f2", "Factor 2", XpSourceType.MULTIPLICATIVE, 1.001))
			.settle();
		assertEquals(10, chained.getFinalXp());
		assertEquals(10.02001, chained.getUncappedXp(), 1e-12);

		// below the half boundary rounds down
		assertEquals(0, new XpSettlement().setBase(0.49).settle().getFinalXp());
	}

	@Test
	public void testDuplicateSourceIsIgnored()
	{
		XpSettlement settlement = new XpSettlement()
			.setBase(100)
			.addSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0))
			.addSource(new XpSource("double_xp", "Double XP again", XpSourceType.MULTIPLICATIVE, 2.0))
			.addSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 10))
			.addSource(new XpSource("team", "Team bonus again", XpSourceType.ADDITIVE, 10))
			.settle();

		// duplicates must not stack: (100 + 10) * 2 = 220
		assertEquals(220, settlement.getFinalXp());
		assertTrue(settlement.hasSource("double_xp"));
		assertEquals(2, settlement.getWarnings().size());
		assertTrue(settlement.getWarnings().stream().allMatch(w -> w.startsWith("Duplicate source")));

		// only the first registration of each id appears in the breakdown
		long additiveCount = settlement.getBreakdown().stream()
			.filter(e -> e.getType() == XpSourceType.ADDITIVE)
			.count();
		long multiplicativeCount = settlement.getBreakdown().stream()
			.filter(e -> e.getType() == XpSourceType.MULTIPLICATIVE)
			.count();
		assertEquals(1, additiveCount);
		assertEquals(1, multiplicativeCount);
	}

	@Test
	public void testRemoveAndClearSources()
	{
		XpSettlement removal = new XpSettlement()
			.setBase(100)
			.addSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 10))
			.addSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0));

		removal.removeSource("team");
		assertFalse(removal.hasSource("team"));
		removal.settle();
		assertEquals(200, removal.getFinalXp());

		XpSettlement cleared = new XpSettlement()
			.setBase(100)
			.addSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 10))
			.clearSources()
			.settle();
		assertEquals(100, cleared.getFinalXp());
	}

	@Test
	public void testReusableSettlementKeepsFinalResultStable()
	{
		XpSettlement settlement = new XpSettlement()
			.setBase(100)
			.addSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0))
			.settle();

		long first = settlement.getFinalXp();
		settlement.settle();
		assertEquals(first, settlement.getFinalXp());
		assertEquals(0, settlement.getWarnings().size());

		XpSettlementResult result = settlement.getResult();
		assertSameResult(result, settlement.getResult());
	}

	@Test
	public void testFrozenSettlementRejectsMutation()
	{
		XpSettlement settlement = new XpSettlement().setBase(100).settle();
		assertThrows(IllegalStateException.class, () -> settlement.setBase(50));
		assertThrows(IllegalStateException.class,
			() -> settlement.addSource(new XpSource("x", "x", XpSourceType.ADDITIVE, 1)));
		assertThrows(IllegalStateException.class, () -> settlement.removeSource("x"));
		assertThrows(IllegalStateException.class, settlement::clearSources);
		assertThrows(IllegalStateException.class, new XpSettlement()::getFinalXp);
	}

	@Test
	public void testInvalidInputsRejected()
	{
		assertThrows(IllegalArgumentException.class, () -> new XpSettlement(-1));
		assertThrows(IllegalArgumentException.class, () -> new XpSettlement().setBase(-1));
		assertThrows(IllegalArgumentException.class, () -> new XpSettlement()
			.addSource("", "name", XpSourceType.ADDITIVE, 1));
		assertThrows(IllegalArgumentException.class, () -> new XpSettlement()
			.addSource("id", "name", XpSourceType.BASE, 1));
		assertThrows(IllegalArgumentException.class, () -> new XpSettlement()
			.addSource("id", "name", XpSourceType.MULTIPLICATIVE, -0.1));
		assertThrows(NullPointerException.class, () -> new XpSettlement().addSource(null));
	}

	@Test
	public void testNoCapLeavesLargeValuesUntouched()
	{
		XpSettlement settlement = new XpSettlement(XpSettlement.NO_CAP)
			.setBase(1_000_000)
			.addSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0))
			.settle();

		assertFalse(settlement.isCapped());
		assertEquals(2_000_000, settlement.getFinalXp());
	}

	private static void assertOrder(List<XpBreakdownEntry> breakdown, XpSourceType... types)
	{
		assertEquals(types.length, breakdown.size());
		for (int i = 0; i < types.length; ++i)
		{
			assertEquals(types[i], breakdown.get(i).getType());
		}
	}

	private static void assertSameResult(XpSettlementResult expected, XpSettlementResult actual)
	{
		assertEquals(expected.getXp(), actual.getXp());
		assertEquals(expected.getBreakdown().size(), actual.getBreakdown().size());
	}

	private static void assertThrows(Class<? extends Throwable> expected, ThrowingRunnable runnable)
	{
		try
		{
			runnable.run();
		}
		catch (Throwable thrown)
		{
			if (expected.isInstance(thrown))
			{
				return;
			}
			Assert.fail("expected " + expected.getName() + " but got " + thrown.getClass().getName());
		}
		Assert.fail("expected " + expected.getName() + " to be thrown");
	}

	@FunctionalInterface
	private interface ThrowingRunnable
	{
		void run() throws Throwable;
	}
}
