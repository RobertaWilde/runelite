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
 * Mutable storage representation of a trade escrow row. All mutation happens
 * while holding the row monitor in {@link TradeEscrowService}.
 */
final class TradeEscrowRecord
{
	private final String tradeId;
	private final String partyA;
	private final String partyB;
	private final Map<String, List<LockedItem>> lockedItems;
	private final long createdAt;
	private final long timeoutAt;
	private final Set<String> confirmedParties = new LinkedHashSet<>();

	private volatile TradeStage stage = TradeStage.LOCKED;
	@Nullable
	private RollbackReason rollbackReason;
	private long updatedAt;

	TradeEscrowRecord(
		String tradeId,
		String partyA,
		String partyB,
		Map<String, List<LockedItem>> lockedItems,
		long timeoutAt,
		long createdAt)
	{
		this.tradeId = tradeId;
		this.partyA = partyA;
		this.partyB = partyB;
		this.lockedItems = copyItems(lockedItems);
		this.createdAt = createdAt;
		this.timeoutAt = timeoutAt;
		this.updatedAt = createdAt;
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

	String getTradeId()
	{
		return tradeId;
	}

	String getPartyA()
	{
		return partyA;
	}

	String getPartyB()
	{
		return partyB;
	}

	Map<String, List<LockedItem>> getLockedItems()
	{
		return lockedItems;
	}

	long getTimeoutAt()
	{
		return timeoutAt;
	}

	long getCreatedAt()
	{
		return createdAt;
	}

	TradeStage getStage()
	{
		return stage;
	}

	void setStage(TradeStage stage)
	{
		this.stage = stage;
	}

	Set<String> getConfirmedParties()
	{
		return confirmedParties;
	}

	@Nullable
	RollbackReason getRollbackReason()
	{
		return rollbackReason;
	}

	void setRollbackReason(@Nullable RollbackReason rollbackReason)
	{
		this.rollbackReason = rollbackReason;
	}

	long getUpdatedAt()
	{
		return updatedAt;
	}

	void setUpdatedAt(long updatedAt)
	{
		this.updatedAt = updatedAt;
	}

	boolean isParty(String party)
	{
		return partyA.equals(party) || partyB.equals(party);
	}

	TradeEscrow snapshot()
	{
		return new TradeEscrow(
			tradeId,
			partyA,
			partyB,
			lockedItems,
			stage,
			timeoutAt,
			confirmedParties,
			rollbackReason,
			updatedAt);
	}
}
