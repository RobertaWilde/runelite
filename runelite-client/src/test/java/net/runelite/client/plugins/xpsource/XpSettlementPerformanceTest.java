package net.runelite.client.plugins.xpsource;

import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * Performance gate: 100,000 settlements must complete within 50 ms on the hot path.
 * The settled instance is reused, so {@link XpSettlement#settle()} performs no allocation.
 */
public class XpSettlementPerformanceTest
{
	private static final int ITERATIONS = 100_000;
	private static final long BUDGET_MILLIS = 50;

	@Test
	public void test100kSettlementsUnder50Millis()
	{
		XpSettlement settlement = new XpSettlement(200_000_000)
			.setBase(120)
			.addSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 30))
			.addSource(new XpSource("pulse", "Pulse bonus", XpSourceType.ADDITIVE, 12))
			.addSource(new XpSource("double_xp", "Double XP event", XpSourceType.MULTIPLICATIVE, 2.0))
			.addSource(new XpSource("bonus_item", "Bonus item", XpSourceType.MULTIPLICATIVE, 1.1))
			.settle();

		// JIT warmup, identical workload to the measured loop.
		for (int i = 0; i < ITERATIONS; ++i)
		{
			settlement.settle();
		}

		long start = System.nanoTime();
		long sink = 0;
		for (int i = 0; i < ITERATIONS; ++i)
		{
			sink += settlement.settle().getFinalXp();
		}
		long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

		assertTrue("100k settlements took " + elapsedMillis + " ms (budget 50 ms), sink=" + sink,
			elapsedMillis <= BUDGET_MILLIS);
	}
}
