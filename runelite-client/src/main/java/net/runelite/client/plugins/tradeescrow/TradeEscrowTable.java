package net.runelite.client.plugins.tradeescrow;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import javax.annotation.Nullable;

/**
 * In-memory trade escrow table.
 *
 * <p>Rows are keyed by trade id. Each row stores both parties, the items locked
 * by each party, the current stage and the absolute timeout instant. A
 * concurrent map plus a monitor per row gives independent trades independent
 * lock domains, which keeps unrelated transitions from serializing.</p>
 */
public final class TradeEscrowTable
{
	private final ConcurrentMap<String, TradeEscrowRecord> rows = new ConcurrentHashMap<>();

	boolean putIfAbsent(TradeEscrowRecord row)
	{
		return rows.putIfAbsent(row.getTradeId(), row) == null;
	}

	@Nullable
	TradeEscrowRecord getRecord(String tradeId)
	{
		return rows.get(tradeId);
	}

	@Nullable
	public TradeEscrow get(String tradeId)
	{
		TradeEscrowRecord record = rows.get(tradeId);
		if (record == null)
		{
			return null;
		}

		synchronized (record)
		{
			return record.snapshot();
		}
	}

	public int size()
	{
		return rows.size();
	}

	List<TradeEscrowRecord> records()
	{
		return new ArrayList<>(rows.values());
	}
}
