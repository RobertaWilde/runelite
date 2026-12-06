package net.runelite.client.plugins.tradeescrow;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class TradeEscrowServiceTest
{
	private static final List<LockedItem> PARTY_A_ITEMS = Collections.singletonList(new LockedItem(4151, 1));
	private static final List<LockedItem> PARTY_B_ITEMS = Arrays.asList(
		new LockedItem(995, 1_000_000),
		new LockedItem(560, 500));

	@Test
	public void testLifecycle()
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(true);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);

		TradeEscrow locked = service.lockTrade("trade-1", "alice", "bob",
			PARTY_A_ITEMS, PARTY_B_ITEMS, 1_000);
		assertEquals(TradeStage.LOCKED, locked.getStage());
		assertEquals(1_100, locked.getTimeoutAt());
		assertEquals(PARTY_A_ITEMS, locked.getLockedItems("alice"));
		assertEquals(PARTY_B_ITEMS, locked.getLockedItems("bob"));

		assertEquals(TradeStage.LOCKED, service.confirm("trade-1", "alice").getTrade().getStage());
		assertEquals(TradeStage.CONFIRMED, service.confirm("trade-1", "bob").getTrade().getStage());
		assertEquals(TradeStage.SETTLED, service.settle("trade-1").getTrade().getStage());
		assertEquals(TradeStage.RELEASED, service.release("trade-1").getTrade().getStage());

		assertEquals(1, ledger.settleCalls.get());
		assertEquals(1, ledger.releaseCalls.get());
		assertEquals(0, ledger.rollbackCalls.get());
	}

	@Test
	public void testDisconnectRollsBackAndReturnsBothOffers()
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(true);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 10_000);
		service.confirm("trade-1", "alice");

		TradeTransitionResult result = service.disconnect("trade-1", "bob");

		assertTrue(result.isApplied());
		TradeEscrow trade = service.get("trade-1");
		assertNotNull(trade);
		assertEquals(TradeStage.ROLLED_BACK, trade.getStage());
		assertEquals(RollbackReason.DISCONNECTED, trade.getRollbackReason());
		assertEquals(PARTY_A_ITEMS, trade.getLockedItems("alice"));
		assertEquals(PARTY_B_ITEMS, trade.getLockedItems("bob"));
		assertEquals(1, ledger.rollbackCalls.get());
		assertEquals(0, ledger.settleCalls.get());
	}

	@Test
	public void testOnePartyConfirmsAndTheOtherCancels()
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(true);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 10_000);

		assertTrue(service.confirm("trade-1", "alice").isApplied());
		TradeTransitionResult result = service.cancel("trade-1", "bob");

		assertTrue(result.isApplied());
		TradeEscrow trade = result.getTrade();
		assertEquals(TradeStage.ROLLED_BACK, trade.getStage());
		assertEquals(RollbackReason.CANCELLED, trade.getRollbackReason());
		assertEquals(PARTY_A_ITEMS, trade.getLockedItems("alice"));
		assertEquals(PARTY_B_ITEMS, trade.getLockedItems("bob"));
		assertEquals(1, ledger.rollbackCalls.get());
		assertEquals(0, ledger.settleCalls.get());
	}

	@Test
	public void testSimultaneousCancelRollsBackExactlyOnce() throws Exception
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(true);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 10_000);

		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		try
		{
			Future<TradeTransitionResult> first = executor.submit(() ->
			{
				start.await();
				return service.cancel("trade-1", "alice");
			});
			Future<TradeTransitionResult> second = executor.submit(() ->
			{
				start.await();
				return service.cancel("trade-1", "bob");
			});

			start.countDown();
			List<TransitionStatus> statuses = new ArrayList<>();
			statuses.add(first.get(5, TimeUnit.SECONDS).getStatus());
			statuses.add(second.get(5, TimeUnit.SECONDS).getStatus());

			assertTrue(statuses.contains(TransitionStatus.APPLIED));
			assertTrue(statuses.contains(TransitionStatus.ALREADY_CLOSED));
			assertEquals(TradeStage.ROLLED_BACK, service.get("trade-1").getStage());
			assertEquals(RollbackReason.CANCELLED, service.get("trade-1").getRollbackReason());
			assertEquals(1, ledger.rollbackCalls.get());
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	@Test
	public void testSettlementFailureRollsBack()
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(false);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 10_000);
		service.confirm("trade-1", "alice");
		service.confirm("trade-1", "bob");

		TradeTransitionResult result = service.settle("trade-1");

		assertEquals(TransitionStatus.SETTLEMENT_FAILED, result.getStatus());
		assertFalse(result.isApplied());
		assertEquals(TradeStage.ROLLED_BACK, result.getTrade().getStage());
		assertEquals(RollbackReason.SETTLEMENT_FAILED, result.getTrade().getRollbackReason());
		assertEquals(1, ledger.settleCalls.get());
		assertEquals(1, ledger.rollbackCalls.get());
	}

	@Test
	public void testSettlementExceptionRollsBack()
	{
		MutableClock clock = new MutableClock(100);
		AtomicInteger rollbackCalls = new AtomicInteger();
		TradeEscrowLedger ledger = new TradeEscrowLedger()
		{
			@Override
			public boolean settle(TradeEscrow trade) throws Exception
			{
				throw new Exception("ledger unavailable");
			}

			@Override
			public void rollback(TradeEscrow trade)
			{
				rollbackCalls.incrementAndGet();
			}
		};
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 10_000);
		service.confirm("trade-1", "alice");
		service.confirm("trade-1", "bob");

		TradeTransitionResult result = service.settle("trade-1");

		assertEquals(TransitionStatus.SETTLEMENT_FAILED, result.getStatus());
		assertEquals(TradeStage.ROLLED_BACK, result.getTrade().getStage());
		assertEquals(1, rollbackCalls.get());
	}

	@Test
	public void testConfirmAtDeadlineExpires() throws Exception
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(true);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 1_000);

		clock.set(1_100);
		TradeTransitionResult result = service.confirm("trade-1", "alice");

		assertEquals(TransitionStatus.EXPIRED, result.getStatus());
		assertEquals(TradeStage.ROLLED_BACK, result.getTrade().getStage());
		assertEquals(RollbackReason.TIMEOUT, result.getTrade().getRollbackReason());
		assertEquals(1, ledger.rollbackCalls.get());
	}

	@Test
	public void testTimeoutAndConfirmRaceAlwaysChoosesRollback() throws Exception
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(true);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 1_000);
		clock.set(1_100);

		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		try
		{
			Future<TradeTransitionResult> confirm = executor.submit(() ->
			{
				start.await();
				return service.confirm("trade-1", "alice");
			});
			Future<Integer> timeout = executor.submit(() ->
			{
				start.await();
				return service.rollbackExpired(1_100);
			});

			start.countDown();
			TradeTransitionResult confirmResult = confirm.get(5, TimeUnit.SECONDS);
			int expired = timeout.get(5, TimeUnit.SECONDS);

			assertTrue(confirmResult.getStatus() == TransitionStatus.EXPIRED
				|| confirmResult.getStatus() == TransitionStatus.ALREADY_CLOSED);
			assertTrue(expired == 0 || expired == 1);
			assertEquals(TradeStage.ROLLED_BACK, service.get("trade-1").getStage());
			assertEquals(RollbackReason.TIMEOUT, service.get("trade-1").getRollbackReason());
			assertEquals(1, ledger.rollbackCalls.get());
			assertTrue(service.get("trade-1").getConfirmedParties().isEmpty());
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	@Test
	public void testTimeoutAfterBothConfirmRollsBackBeforeSettlement()
	{
		MutableClock clock = new MutableClock(100);
		RecordingLedger ledger = new RecordingLedger(true);
		TradeEscrowService service = new TradeEscrowService(ledger, clock);
		service.lockTrade("trade-1", "alice", "bob", PARTY_A_ITEMS, PARTY_B_ITEMS, 1_000);
		service.confirm("trade-1", "alice");
		service.confirm("trade-1", "bob");
		clock.set(1_100);

		TradeTransitionResult result = service.settle("trade-1");

		assertEquals(TransitionStatus.EXPIRED, result.getStatus());
		assertEquals(TradeStage.ROLLED_BACK, result.getTrade().getStage());
		assertEquals(RollbackReason.TIMEOUT, result.getTrade().getRollbackReason());
		assertEquals(0, ledger.settleCalls.get());
		assertEquals(1, ledger.rollbackCalls.get());
	}

	private static final class MutableClock implements java.util.function.LongSupplier
	{
		private final AtomicLong value;

		private MutableClock(long value)
		{
			this.value = new AtomicLong(value);
		}

		@Override
		public long getAsLong()
		{
			return value.get();
		}

		private void set(long value)
		{
			this.value.set(value);
		}
	}

	private static final class RecordingLedger implements TradeEscrowLedger
	{
		private final boolean settleResult;
		private final AtomicInteger settleCalls = new AtomicInteger();
		private final AtomicInteger rollbackCalls = new AtomicInteger();
		private final AtomicInteger releaseCalls = new AtomicInteger();

		private RecordingLedger(boolean settleResult)
		{
			this.settleResult = settleResult;
		}

		@Override
		public boolean settle(TradeEscrow trade)
		{
			settleCalls.incrementAndGet();
			return settleResult;
		}

		@Override
		public void rollback(TradeEscrow trade)
		{
			rollbackCalls.incrementAndGet();
		}

		@Override
		public void release(TradeEscrow trade)
		{
			releaseCalls.incrementAndGet();
		}
	}
}
