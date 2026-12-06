package net.runelite.client.plugins.tradeescrow;

/**
 * Lifecycle of an escrowed trade.
 *
 * <p>Items are locked during {@link #LOCKED} and stay locked through
 * {@link #CONFIRMED} and {@link #SETTLED}. They are only released from escrow
 * in {@link #RELEASED}, or returned to their original owners in
 * {@link #ROLLED_BACK}.</p>
 */
public enum TradeStage
{
	LOCKED,
	CONFIRMED,
	SETTLED,
	RELEASED,
	ROLLED_BACK;

	public boolean isTerminal()
	{
		return this == RELEASED || this == ROLLED_BACK;
	}

	public boolean isBeforeSettlement()
	{
		return this == LOCKED || this == CONFIRMED;
	}

	public boolean isCommitted()
	{
		return this == SETTLED || this == RELEASED;
	}
}
