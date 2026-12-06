package net.runelite.client.plugins.tradeescrow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;

/**
 * Immutable snapshot of one row in the trade escrow table.
 *
 * <p>The row contains the trade id, both parties, the items locked by each
 * party, the current stage and the absolute timeout instant. Confirmation and
 * rollback metadata are kept for auditing.</p>
 */
public final class TradeEscrow
{
	private final String tradeId;
	private final String partyA;
	private final String partyB;
	private final Map<String, List<LockedItem>> lockedItems;
	private final TradeStage stage;
	private final long timeoutAt;
	private final Set<String> confirmedParties;
	@Nullable
	private final RollbackReason rollbackReason;
	private final long updatedAt;

	TradeEscrow(
		String tradeId,
		String partyA,
		String partyB,
		Map<String, List<LockedItem>> lockedItems,
		TradeStage stage,
		long timeoutAt,
		Set<String> confirmedParties,
		@Nullable RollbackReason rollbackReason,
		long updatedAt)
	{
		this.tradeId = tradeId;
		this.partyA = partyA;
		this.partyB = partyB;
		this.lockedItems = copyItems(lockedItems);
		this.stage = stage;
		this.timeoutAt = timeoutAt;
		this.confirmedParties = Collections.unmodifiableSet(new LinkedHashSet<>(confirmedParties));
		this.rollbackReason = rollbackReason;
		this.updatedAt = updatedAt;
	}

	private static Map<String, List<LockedItem>> copyItems(Map<String, List<LockedItem>> items)
	{
		Map<String, List<LockedItem>> copy = new LinkedHashMap<>();
		for (Map.Entry<String, List<LockedItem>> entry : items.entrySet())
		{
			copy.put(entry.getKey(), Collections.unmodifiableList(new ArrayList<>(entry.getValue())));
		}
		return Collections.unmodifiableMap(copy);
	}

	public String getTradeId()
	{
		return tradeId;
	}

	public String getPartyA()
	{
		return partyA;
	}

	public String getPartyB()
	{
		return partyB;
	}

	/**
	 * Get the items locked by a party.
	 */
	public List<LockedItem> getLockedItems(String party)
	{
		if (!isParty(party))
		{
			throw new IllegalArgumentException("Unknown party: " + party);
		}

		return lockedItems.get(party);
	}

	/**
	 * Get a read-only map of party to locked items.
	 */
	public Map<String, List<LockedItem>> getLockedItems()
	{
		return lockedItems;
	}

	public TradeStage getStage()
	{
		return stage;
	}

	public long getTimeoutAt()
	{
		return timeoutAt;
	}

	public Set<String> getConfirmedParties()
	{
		return confirmedParties;
	}

	@Nullable
	public RollbackReason getRollbackReason()
	{
		return rollbackReason;
	}

	public long getUpdatedAt()
	{
		return updatedAt;
	}

	public boolean isParty(String party)
	{
		return partyA.equals(party) || partyB.equals(party);
	}

	public String getCounterparty(String party)
	{
		if (partyA.equals(party))
		{
			return partyB;
		}
		if (partyB.equals(party))
		{
			return partyA;
		}
		throw new IllegalArgumentException("Unknown party: " + party);
	}
}
