package net.runelite.client.plugins.achievementreward;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLongArray;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AchievementRewardPerformanceTest
{
	private static final int GRANT_COUNT = 10_000;
	private static final int THREAD_COUNT = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));
	private static final long MAX_P99_MILLIS = 100;

	@Test
	public void testTenThousandConcurrentGrantsMeetP99() throws Exception
	{
		warmUp();
		RewardGrantTable table = new RewardGrantTable();
		InMemoryRewardLedger ledger = new InMemoryRewardLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);
		AtomicLongArray latencies = new AtomicLongArray(GRANT_COUNT);
		AtomicBoolean failed = new AtomicBoolean();
		ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
		CountDownLatch ready = new CountDownLatch(THREAD_COUNT);
		CountDownLatch start = new CountDownLatch(1);

		try
		{
			List<Future<?>> futures = new ArrayList<>();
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

					for (int i = partition; i < GRANT_COUNT; i += THREAD_COUNT)
					{
						long started = System.nanoTime();
						RewardGrantResult result = service.grant("account-" + i, "achievement-" + i, 100);
						latencies.set(i, System.nanoTime() - started);
						if (result.getOutcome() != RewardGrantOutcome.GRANTED)
						{
							failed.set(true);
						}
					}
				}));
			}

			assertTrue("workers did not start", ready.await(5, TimeUnit.SECONDS));
			start.countDown();
			for (Future<?> future : futures)
			{
				future.get(30, TimeUnit.SECONDS);
			}
		}
		finally
		{
			executor.shutdownNow();
		}

		assertFalse("a unique grant was not applied", failed.get());
		long p99Nanos = percentile(latencies, 0.99);
		assertTrue("P99 was " + TimeUnit.NANOSECONDS.toMillis(p99Nanos) + "ms",
			p99Nanos < TimeUnit.MILLISECONDS.toNanos(MAX_P99_MILLIS));
		assertEquals(GRANT_COUNT, table.size());
		assertEquals(GRANT_COUNT, ledger.entryCount());
	}

	@Test
	public void testHotDuplicateKeyConcurrencyMeetsP99() throws Exception
	{
		warmUp();
		RewardGrantTable table = new RewardGrantTable();
		InMemoryRewardLedger ledger = new InMemoryRewardLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);
		AtomicLongArray latencies = new AtomicLongArray(GRANT_COUNT);
		AtomicBoolean failed = new AtomicBoolean();
		ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
		CountDownLatch ready = new CountDownLatch(THREAD_COUNT);
		CountDownLatch start = new CountDownLatch(1);

		try
		{
			List<Future<?>> futures = new ArrayList<>();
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

					for (int i = partition; i < GRANT_COUNT; i += THREAD_COUNT)
					{
						long started = System.nanoTime();
						RewardGrantResult result = service.grant("account-hot", "achievement-hot", 100);
						latencies.set(i, System.nanoTime() - started);
						if (!result.isGranted())
						{
							failed.set(true);
						}
					}
				}));
			}

			assertTrue("workers did not start", ready.await(5, TimeUnit.SECONDS));
			start.countDown();
			for (Future<?> future : futures)
			{
				future.get(30, TimeUnit.SECONDS);
			}
		}
		finally
		{
			executor.shutdownNow();
		}

		assertFalse("a duplicate grant was deferred", failed.get());
		long p99Nanos = percentile(latencies, 0.99);
		assertTrue("P99 was " + TimeUnit.NANOSECONDS.toMillis(p99Nanos) + "ms",
			p99Nanos < TimeUnit.MILLISECONDS.toNanos(MAX_P99_MILLIS));
		assertEquals(1, table.size());
		assertEquals(1, ledger.entryCount());
		assertEquals(100, ledger.getBalance("account-hot"));
	}

	private static long percentile(AtomicLongArray latencies, double percentile)
	{
		long[] values = new long[latencies.length()];
		for (int i = 0; i < values.length; i++)
		{
			values[i] = latencies.get(i);
		}
		Arrays.sort(values);
		int index = (int) Math.ceil(values.length * percentile) - 1;
		return values[Math.max(0, index)];
	}

	private static void warmUp()
	{
		AchievementRewardService service = new AchievementRewardService();
		for (int i = 0; i < 512; i++)
		{
			service.grant("warmup-account-" + i, "warmup-achievement-" + i, 1);
		}
	}
}
