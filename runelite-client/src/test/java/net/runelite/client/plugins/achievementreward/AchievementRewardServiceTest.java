package net.runelite.client.plugins.achievementreward;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class AchievementRewardServiceTest
{
	private static final long HOUR_MILLIS = TimeUnit.HOURS.toMillis(1);
	private static final long DAY_MILLIS = TimeUnit.DAYS.toMillis(1);

	@Test
	public void testConcurrentDevicesGrantExactlyOnce() throws Exception
	{
		RewardGrantTable table = new RewardGrantTable();
		InMemoryRewardLedger ledger = new InMemoryRewardLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);
		int requests = 32;
		ExecutorService executor = Executors.newFixedThreadPool(requests);
		CountDownLatch ready = new CountDownLatch(requests);
		CountDownLatch start = new CountDownLatch(1);
		AtomicInteger granted = new AtomicInteger();
		AtomicInteger alreadyGranted = new AtomicInteger();
		AtomicInteger deferred = new AtomicInteger();

		try
		{
			List<Future<?>> futures = new ArrayList<>();
			for (int device = 0; device < requests; device++)
			{
				futures.add(executor.submit(() ->
				{
					ready.countDown();
					start.await();
					RewardGrantResult result = service.grant("account-1", "achievement-1", 750);
					switch (result.getOutcome())
					{
						case GRANTED:
							granted.incrementAndGet();
							break;
						case ALREADY_GRANTED:
							alreadyGranted.incrementAndGet();
							break;
						case DEFERRED:
							deferred.incrementAndGet();
							break;
					}
					return null;
				}));
			}

			assertTrue(ready.await(5, TimeUnit.SECONDS));
			start.countDown();
			for (Future<?> future : futures)
			{
				future.get(5, TimeUnit.SECONDS);
			}
		}
		finally
		{
			executor.shutdownNow();
		}

		assertEquals(1, granted.get());
		assertEquals(requests - 1, alreadyGranted.get());
		assertEquals(0, deferred.get());
		assertEquals(750, ledger.getBalance("account-1"));
		assertEquals(1, ledger.entryCount());
		assertEquals(1, table.size());
		assertEquals(RewardGrantStatus.GRANTED,
			table.find(RewardGrantKey.of("account-1", "achievement-1")).getStatus());
	}

	@Test
	public void testCrashAfterLedgerCommitReconcilesWithoutDoubleGrant()
	{
		RewardGrantTable table = new RewardGrantTable();
		SwitchableLedger ledger = new SwitchableLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);
		ledger.failAfterCredit = true;

		RewardGrantResult interrupted = service.grant("account-2", "achievement-2", 500);

		assertEquals(RewardGrantOutcome.DEFERRED, interrupted.getOutcome());
		assertEquals(500, ledger.getBalance("account-2"));
		assertEquals(1, ledger.entryCount());
		assertEquals(1, table.findPending(0).size());

		ledger.failAfterCredit = false;
		AchievementRewardService restarted = new AchievementRewardService(table, ledger);
		RewardReconciliationReport report = restarted.reconcile();

		assertEquals(1, report.getExamined());
		assertEquals(0, report.getNewlyCredited());
		assertEquals(1, report.getAlreadyCredited());
		assertEquals(0, report.getStillPending());
		assertTrue(report.isClean());
		assertEquals(500, ledger.getBalance("account-2"));
		assertEquals(1, ledger.entryCount());

		RewardGrantResult retry = restarted.grant("account-2", "achievement-2", 500);
		assertEquals(RewardGrantOutcome.ALREADY_GRANTED, retry.getOutcome());
		assertEquals(500, ledger.getBalance("account-2"));
	}

	@Test
	public void testCrashBeforeLedgerCommitReconcilesExactlyOnce()
	{
		RewardGrantTable table = new RewardGrantTable();
		SwitchableLedger ledger = new SwitchableLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);
		ledger.failBeforeCredit = true;

		RewardGrantResult interrupted = service.grant("account-3", "achievement-3", 300);

		assertEquals(RewardGrantOutcome.DEFERRED, interrupted.getOutcome());
		assertEquals(0, ledger.getBalance("account-3"));
		assertEquals(1, table.findPending(0).size());

		ledger.failBeforeCredit = false;
		RewardReconciliationReport report = service.reconcile();

		assertEquals(1, report.getNewlyCredited());
		assertEquals(0, report.getStillPending());
		assertEquals(300, ledger.getBalance("account-3"));
		assertEquals(1, ledger.entryCount());

		rewardGrant(service, "account-3", "achievement-3", RewardGrantOutcome.ALREADY_GRANTED);
		assertEquals(300, ledger.getBalance("account-3"));
	}

	@Test
	public void testReconciliationBatchesAreIdempotent()
	{
		RewardGrantTable table = new RewardGrantTable();
		SwitchableLedger ledger = new SwitchableLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);
		ledger.failBeforeCredit = true;
		for (int i = 0; i < 10; i++)
		{
			service.grant("account-" + i, "achievement", 100);
		}
		assertEquals(10, table.findPending(0).size());

		ledger.failBeforeCredit = false;
		RewardReconciliationReport first = service.reconcile(4);
		assertEquals(4, first.getExamined());
		assertEquals(4, first.getNewlyCredited());
		assertEquals(6, table.findPending(0).size());

		RewardReconciliationReport second = service.reconcile(4);
		assertEquals(4, second.getNewlyCredited());
		assertEquals(2, table.findPending(0).size());

		RewardReconciliationReport third = service.reconcile();
		assertEquals(2, third.getNewlyCredited());
		assertTrue(service.reconcile().isClean());
		assertEquals(0, table.findPending(0).size());

		for (int i = 0; i < 10; i++)
		{
			assertEquals(100, ledger.getBalance("account-" + i));
		}
		assertEquals(10, ledger.entryCount());
	}

	@Test
	public void testSevenDaysOfRepeatedCompletionsNeverDuplicate()
	{
		AtomicLong now = new AtomicLong(1_800_000_000_000L);
		RewardGrantTable table = new RewardGrantTable();
		InMemoryRewardLedger ledger = new InMemoryRewardLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger, now::get);
		RewardGrantKey key = RewardGrantKey.of("account-week", "weekly-achievement");
		AtomicInteger grants = new AtomicInteger();

		RewardGrantResult first = service.grant(key, 1_200);
		assertEquals(RewardGrantOutcome.GRANTED, first.getOutcome());
		grants.incrementAndGet();

		for (int hour = 1; hour <= 7 * 24; hour++)
		{
			now.addAndGet(HOUR_MILLIS);
			RewardGrantResult result = service.grant(key, 1_200);
			assertEquals(RewardGrantOutcome.ALREADY_GRANTED, result.getOutcome());
		}

		assertEquals(1, grants.get());
		assertEquals(1, table.size());
		assertEquals(1, ledger.entryCount());
		assertEquals(1_200, ledger.getBalance("account-week"));
		assertTrue(service.reconcile().isClean());

		now.addAndGet(DAY_MILLIS);
		rewardGrant(service, "account-week", "weekly-achievement", RewardGrantOutcome.ALREADY_GRANTED);
		assertEquals(1_200, ledger.getBalance("account-week"));
	}

	@Test
	public void testDifferentAccountsEachReceiveOneReward()
	{
		RewardGrantTable table = new RewardGrantTable();
		InMemoryRewardLedger ledger = new InMemoryRewardLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);

		for (int account = 0; account < 100; account++)
		{
			rewardGrant(service, "account-" + account, "shared-achievement", RewardGrantOutcome.GRANTED);
			rewardGrant(service, "account-" + account, "shared-achievement", RewardGrantOutcome.ALREADY_GRANTED);
		}

		assertEquals(100, table.size());
		assertEquals(100, ledger.entryCount());
		for (int account = 0; account < 100; account++)
		{
			assertEquals(100, ledger.getBalance("account-" + account));
		}
	}

	@Test
	public void testFirstRecordedRewardAmountWins()
	{
		RewardGrantTable table = new RewardGrantTable();
		InMemoryRewardLedger ledger = new InMemoryRewardLedger();
		AchievementRewardService service = new AchievementRewardService(table, ledger);

		rewardGrant(service, "account-amount", "achievement-amount", RewardGrantOutcome.GRANTED);
		RewardGrantResult replay = service.grant("account-amount", "achievement-amount", 999_999);

		assertEquals(RewardGrantOutcome.ALREADY_GRANTED, replay.getOutcome());
		assertEquals(100, replay.getRewardAmount());
		assertEquals(100, ledger.getBalance("account-amount"));
		RewardGrantRecord row = service.getGrant("account-amount", "achievement-amount");
		assertNotNull(row);
		assertEquals(100, row.getRewardAmount());
		assertEquals(RewardGrantStatus.GRANTED, row.getStatus());
	}

	private static void rewardGrant(
		AchievementRewardService service,
		String accountId,
		String achievementId,
		RewardGrantOutcome expected)
	{
		RewardGrantResult result = service.grant(accountId, achievementId, 100);
		assertEquals(expected, result.getOutcome());
	}

	private static final class SwitchableLedger implements RewardLedger
	{
		private final InMemoryRewardLedger delegate = new InMemoryRewardLedger();
		private volatile boolean failBeforeCredit;
		private volatile boolean failAfterCredit;

		@Override
		public boolean creditOnce(RewardGrantKey key, long amount, long now) throws Exception
		{
			if (failBeforeCredit)
			{
				throw new IOException("ledger unavailable before credit");
			}

			boolean credited = delegate.creditOnce(key, amount, now);
			if (failAfterCredit)
			{
				throw new IOException("ledger interrupted after credit");
			}
			return credited;
		}

		@Override
		public boolean contains(RewardGrantKey key)
		{
			return delegate.contains(key);
		}

		private long getBalance(String accountId)
		{
			return delegate.getBalance(accountId);
		}

		private int entryCount()
		{
			return delegate.entryCount();
		}
	}
}
