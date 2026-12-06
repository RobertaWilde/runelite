package net.runelite.client.plugins.tradeescrow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TradeEscrowPerformanceTest
{
	private static final int TRADE_COUNT = 10_000;
	private static final int THREAD_COUNT = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));
	private static final long MAX_PHASE_ADVANCE_MILLIS = 200;
	private static final List<LockedItem> BUYER_ITEMS = Collections.singletonList(new LockedItem(995, 1));
	private static final List<LockedItem> SELLER_ITEMS = Collections.singletonList(new LockedItem(4151, 1));

	@Test
	public void testTenThousandConcurrentTradesAdvanceWithinBudget() throws Exception
	{
		warmUp();

		TradeEscrowService service = new TradeEscrowService();
		for (int i = 0; i < TRADE_COUNT; i++)
		{
			service.lockTrade("trade-" + i, "buyer-" + i, "seller-" + i,
				BUYER_ITEMS, SELLER_ITEMS, 60_000);
		}

		ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
		CountDownLatch ready = new CountDownLatch(THREAD_COUNT);
		CountDownLatch start = new CountDownLatch(1);
		AtomicBoolean failed = new AtomicBoolean();
		List<Future<?>> futures = new ArrayList<>();
		try
		{
			for (int thread = 0; thread < THREAD_COUNT; thread++)
			{
				final int partition = thread;
				futures.add(executor.submit(() ->
				{
					ready.countDown();
					try
					{
						start.await();
					}
					catch (InterruptedException ex)
					{
						Thread.currentThread().interrupt();
						failed.set(true);
						return;
					}
					for (int i = partition; i < TRADE_COUNT; i += THREAD_COUNT)
					{
						String tradeId = "trade-" + i;
						if (!service.confirm(tradeId, "buyer-" + i).isApplied()
							|| !service.confirm(tradeId, "seller-" + i).isApplied()
							|| !service.settle(tradeId).isApplied()
							|| !service.release(tradeId).isApplied())
						{
							failed.set(true);
						}
					}
				}));
			}

			assertTrue("workers did not start", ready.await(5, TimeUnit.SECONDS));
			long started = System.nanoTime();
			start.countDown();
			for (Future<?> future : futures)
			{
				future.get(30, TimeUnit.SECONDS);
			}
			long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

			assertFalse("a transition was rejected", failed.get());
			assertTrue("10k trades took " + elapsedMillis + "ms", elapsedMillis < MAX_PHASE_ADVANCE_MILLIS);
			assertTrue(service.snapshot().stream().allMatch(trade -> trade.getStage() == TradeStage.RELEASED));
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	private static void warmUp() throws Exception
	{
		TradeEscrowService service = new TradeEscrowService();
		for (int i = 0; i < 256; i++)
		{
			String tradeId = "warmup-" + i;
			service.lockTrade(tradeId, "buyer", "seller", BUYER_ITEMS, SELLER_ITEMS, 60_000);
			service.confirm(tradeId, "buyer");
			service.confirm(tradeId, "seller");
			service.settle(tradeId);
			service.release(tradeId);
		}
	}
}
