package net.runelite.client.plugins.tradeescrow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Coordinates two-phase escrow for player trades.
 *
 * <p>Every transition is performed while holding only the affected row's
 * monitor, so the 10,000-trade target does not require a global lock. The
 * timeout is an absolute instant and is checked again after the row lock is
 * acquired, making timeout and confirmation racing on the same trade
 * linearizable.</p>
 *
 * <p>Invariants are validated before and after every stage advance. Settlement
 * failure and timeout both transition to {@link TradeStage#ROLLED_BACK}, which
 * is the release path back to the original owners.</p>
 */
public final class TradeEscrowService
{
	private static final Logger log = LoggerFactory.getLogger(TradeEscrowService.class);
	private static final TradeEscrowLedger NOOP_LEDGER = trade -> true;

	private final TradeEscrowTable table = new TradeEscrowTable();
	private final TradeEscrowLedger ledger;
	private final LongSupplier clock;

	public TradeEscrowService()
	{
		this(NOOP_LEDGER, System::currentTimeMillis);
	}

	public TradeEscrowService(TradeEscrowLedger ledger)
	{
		this(ledger, System::currentTimeMillis);
	}

	public TradeEscrowService(TradeEscrowLedger ledger, LongSupplier clock)
	{
		this.ledger = Objects.requireNonNull(ledger, "ledger");
		this.clock = Objects.requireNonNull(clock, "clock");
	}

	/**
	 * Create a trade row in {@link TradeStage#LOCKED}.
	 *
	 * @param timeoutMillis maximum time the items may stay locked
	 */
	public TradeEscrow lockTrade(
		String tradeId,
		String partyA,
		String partyB,
		List<LockedItem> partyAItems,
		List<LockedItem> partyBItems,
		long timeoutMillis)
	{
		validateParties(tradeId, partyA, partyB);
		if (timeoutMillis <= 0)
		{
			throw new IllegalArgumentException("timeoutMillis must be positive");
		}

		Map<String, List<LockedItem>> items = new LinkedHashMap<>();
		items.put(partyA, copyAndValidateItems(partyAItems, "partyAItems"));
		items.put(partyB, copyAndValidateItems(partyBItems, "partyBItems"));

		long now = clock.getAsLong();
		long timeoutAt;
		try
		{
			timeoutAt = Math.addExact(now, timeoutMillis);
		}
		catch (ArithmeticException ex)
		{
			throw new IllegalArgumentException("timeout is too large", ex);
		}

		TradeEscrowRecord record = new TradeEscrowRecord(
			tradeId,
			partyA,
			partyB,
			items,
			timeoutAt,
			now);
		validateRecord(record);

		if (!table.putIfAbsent(record))
		{
			throw new IllegalStateException("Duplicate trade id: " + tradeId);
		}

		synchronized (record)
		{
			return record.snapshot();
		}
	}

	/**
	 * Record one party's confirmation. The row advances to
	 * {@link TradeStage#CONFIRMED} only after both parties confirm.
	 */
	public TradeTransitionResult confirm(String tradeId, String party)
	{
		TradeEscrowRecord record = table.getRecord(tradeId);
		if (record == null)
		{
			return TradeTransitionResult.rejected(TransitionStatus.NOT_FOUND, null);
		}

		synchronized (record)
		{
			TradeEscrow trade = record.snapshot();
			if (!record.isParty(party))
			{
				return TradeTransitionResult.rejected(TransitionStatus.NOT_A_PARTY, trade);
			}
			if (record.getStage().isTerminal())
			{
				return TradeTransitionResult.rejected(TransitionStatus.ALREADY_CLOSED, trade);
			}
			if (record.getStage() != TradeStage.LOCKED)
			{
				if (record.getConfirmedParties().contains(party))
				{
					return TradeTransitionResult.rejected(TransitionStatus.ALREADY_CONFIRMED, trade);
				}
				return TradeTransitionResult.rejected(TransitionStatus.INVALID_STAGE, trade);
			}

			long now = clock.getAsLong();
			if (expired(record, now))
			{
				rollbackLocked(record, RollbackReason.TIMEOUT, now);
				return TradeTransitionResult.rejected(TransitionStatus.EXPIRED, record.snapshot());
			}

			validateRecord(record);
			if (record.getConfirmedParties().contains(party))
			{
				return TradeTransitionResult.rejected(TransitionStatus.ALREADY_CONFIRMED, trade);
			}

			record.getConfirmedParties().add(party);
			if (record.getConfirmedParties().contains(record.getPartyA())
				&& record.getConfirmedParties().contains(record.getPartyB()))
			{
				record.setStage(TradeStage.CONFIRMED);
			}
			record.setUpdatedAt(now);
			validateRecord(record);
			return TradeTransitionResult.applied(record.snapshot());
		}
	}

	/**
	 * Commit both sides of the trade to the ledger.
	 */
	public TradeTransitionResult settle(String tradeId)
	{
		TradeEscrowRecord record = table.getRecord(tradeId);
		if (record == null)
		{
			return TradeTransitionResult.rejected(TransitionStatus.NOT_FOUND, null);
		}

		synchronized (record)
		{
			TradeEscrow trade = record.snapshot();
			if (record.getStage().isTerminal())
			{
				return TradeTransitionResult.rejected(TransitionStatus.ALREADY_CLOSED, trade);
			}
			if (record.getStage() != TradeStage.CONFIRMED)
			{
				return TradeTransitionResult.rejected(TransitionStatus.INVALID_STAGE, trade);
			}

			long now = clock.getAsLong();
			if (expired(record, now))
			{
				rollbackLocked(record, RollbackReason.TIMEOUT, now);
				return TradeTransitionResult.rejected(TransitionStatus.EXPIRED, record.snapshot());
			}

			validateRecord(record);
			boolean settled;
			try
			{
				settled = ledger.settle(trade);
			}
			catch (Exception ex)
			{
				log.warn("Settlement failed for trade {}", tradeId, ex);
				settled = false;
			}

			if (!settled)
			{
				rollbackLocked(record, RollbackReason.SETTLEMENT_FAILED, now);
				return TradeTransitionResult.rejected(TransitionStatus.SETTLEMENT_FAILED, record.snapshot());
			}

			record.setStage(TradeStage.SETTLED);
			record.setUpdatedAt(now);
			validateRecord(record);
			return TradeTransitionResult.applied(record.snapshot());
		}
	}

	/**
	 * Deliver the settled items and mark the escrow terminal.
	 *
	 * <p>A timeout is not applied after settlement: once the ledger commit
	 * succeeds, release is the retryable recovery path rather than a candidate
	 * for rollback.</p>
	 */
	public TradeTransitionResult release(String tradeId)
	{
		TradeEscrowRecord record = table.getRecord(tradeId);
		if (record == null)
		{
			return TradeTransitionResult.rejected(TransitionStatus.NOT_FOUND, null);
		}

		synchronized (record)
		{
			TradeEscrow trade = record.snapshot();
			if (record.getStage().isTerminal())
			{
				return TradeTransitionResult.rejected(TransitionStatus.ALREADY_CLOSED, trade);
			}
			if (record.getStage() != TradeStage.SETTLED)
			{
				return TradeTransitionResult.rejected(TransitionStatus.INVALID_STAGE, trade);
			}

			validateRecord(record);
			try
			{
				ledger.release(trade);
			}
			catch (RuntimeException ex)
			{
				log.warn("Release failed for trade {}", tradeId, ex);
				return TradeTransitionResult.rejected(TransitionStatus.RELEASE_FAILED, trade);
			}

			record.setStage(TradeStage.RELEASED);
			record.setUpdatedAt(clock.getAsLong());
			validateRecord(record);
			return TradeTransitionResult.applied(record.snapshot());
		}
	}

	/**
	 * Cancel a trade before settlement. Both parties' items are returned.
	 */
	public TradeTransitionResult cancel(String tradeId, String party)
	{
		return rollbackByParty(tradeId, party, RollbackReason.CANCELLED);
	}

	/**
	 * Roll back a trade because a party disconnected.
	 */
	public TradeTransitionResult disconnect(String tradeId, String party)
	{
		return rollbackByParty(tradeId, party, RollbackReason.DISCONNECTED);
	}

	private TradeTransitionResult rollbackByParty(String tradeId, String party, RollbackReason reason)
	{
		TradeEscrowRecord record = table.getRecord(tradeId);
		if (record == null)
		{
			return TradeTransitionResult.rejected(TransitionStatus.NOT_FOUND, null);
		}

		synchronized (record)
		{
			TradeEscrow trade = record.snapshot();
			if (!record.isParty(party))
			{
				return TradeTransitionResult.rejected(TransitionStatus.NOT_A_PARTY, trade);
			}
			if (record.getStage().isTerminal())
			{
				return TradeTransitionResult.rejected(TransitionStatus.ALREADY_CLOSED, trade);
			}
			if (record.getStage() == TradeStage.SETTLED)
			{
				return TradeTransitionResult.rejected(TransitionStatus.INVALID_STAGE, trade);
			}

			long now = clock.getAsLong();
			validateRecord(record);
			boolean timedOut = expired(record, now);
			rollbackLocked(record, timedOut ? RollbackReason.TIMEOUT : reason, now);
			if (timedOut)
			{
				return TradeTransitionResult.rejected(TransitionStatus.EXPIRED, record.snapshot());
			}
			return TradeTransitionResult.applied(record.snapshot());
		}
	}

	/**
	 * Roll back every unsettled trade whose timeout has elapsed.
	 *
	 * @return number of trades rolled back
	 */
	public int rollbackExpired()
	{
		return rollbackExpired(clock.getAsLong());
	}

	public int rollbackExpired(long now)
	{
		int rolledBack = 0;
		for (TradeEscrowRecord record : table.records())
		{
			if (!record.getStage().isBeforeSettlement() || now < record.getTimeoutAt())
			{
				continue;
			}

			synchronized (record)
			{
				if (record.getStage().isBeforeSettlement() && expired(record, now))
				{
					validateRecord(record);
					rollbackLocked(record, RollbackReason.TIMEOUT, now);
					rolledBack++;
				}
			}
		}
		return rolledBack;
	}

	public TradeEscrow get(String tradeId)
	{
		return table.get(tradeId);
	}

	public int size()
	{
		return table.size();
	}

	@Nullable
	public TradeEscrow row(String tradeId)
	{
		return table.get(tradeId);
	}

	public List<TradeEscrow> snapshot()
	{
		List<TradeEscrow> result = new ArrayList<>();
		for (TradeEscrowRecord record : table.records())
		{
			synchronized (record)
			{
				result.add(record.snapshot());
			}
		}
		return Collections.unmodifiableList(result);
	}

	private void rollbackLocked(TradeEscrowRecord record, RollbackReason reason, long now)
	{
		record.setStage(TradeStage.ROLLED_BACK);
		record.setRollbackReason(reason);
		record.setUpdatedAt(now);
		validateRecord(record);

		try
		{
			ledger.rollback(record.snapshot());
		}
		catch (RuntimeException ex)
		{
			log.warn("Rollback callback failed for trade {}", record.getTradeId(), ex);
		}
	}

	private static boolean expired(TradeEscrowRecord record, long now)
	{
		return now >= record.getTimeoutAt();
	}

	private static List<LockedItem> copyAndValidateItems(List<LockedItem> items, String name)
	{
		if (items == null)
		{
			throw new IllegalArgumentException(name + " must not be null");
		}

		List<LockedItem> copy = new ArrayList<>(items.size());
		for (LockedItem item : items)
		{
			if (item == null)
			{
				throw new IllegalArgumentException(name + " must not contain null");
			}
			copy.add(item);
		}
		return copy;
	}

	private static void validateParties(String tradeId, String partyA, String partyB)
	{
		if (tradeId == null || tradeId.trim().isEmpty())
		{
			throw new IllegalArgumentException("tradeId must not be blank");
		}
		if (partyA == null || partyA.trim().isEmpty())
		{
			throw new IllegalArgumentException("partyA must not be blank");
		}
		if (partyB == null || partyB.trim().isEmpty())
		{
			throw new IllegalArgumentException("partyB must not be blank");
		}
		if (partyA.equals(partyB))
		{
			throw new IllegalArgumentException("parties must be distinct");
		}
	}

	private static void validateRecord(TradeEscrowRecord record)
	{
		validateParties(record.getTradeId(), record.getPartyA(), record.getPartyB());
		if (record.getTimeoutAt() <= record.getCreatedAt())
		{
			throw new IllegalStateException("timeout must be after row creation");
		}

		Map<String, List<LockedItem>> items = record.getLockedItems();
		if (!items.containsKey(record.getPartyA()) || !items.containsKey(record.getPartyB())
			|| items.size() != 2)
		{
			throw new IllegalStateException("locked items must be present for both parties");
		}
		for (Map.Entry<String, List<LockedItem>> entry : items.entrySet())
		{
			List<LockedItem> partyItems = entry.getValue();
			if (partyItems == null)
			{
				throw new IllegalStateException("locked item list must not be null");
			}
			for (LockedItem item : partyItems)
			{
				if (item == null)
				{
					throw new IllegalStateException("locked item must not be null");
				}
			}
		}

		Set<String> confirmed = record.getConfirmedParties();
		for (String party : confirmed)
		{
			if (!record.isParty(party))
			{
				throw new IllegalStateException("confirmed party is not a trade party");
			}
		}

		TradeStage stage = record.getStage();
		if (stage == TradeStage.CONFIRMED || stage == TradeStage.SETTLED || stage == TradeStage.RELEASED)
		{
			Set<String> expected = new LinkedHashSet<>();
			expected.add(record.getPartyA());
			expected.add(record.getPartyB());
			if (!confirmed.equals(expected))
			{
				throw new IllegalStateException(stage + " requires both parties to confirm");
			}
		}

		if (stage == TradeStage.ROLLED_BACK && record.getRollbackReason() == null)
		{
			throw new IllegalStateException("rolled back trade requires a reason");
		}
		if (stage != TradeStage.ROLLED_BACK && record.getRollbackReason() != null)
		{
			throw new IllegalStateException("rollback reason on non-rolled-back trade");
		}
	}
}
