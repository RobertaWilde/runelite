package net.runelite.client.plugins.tradeescrow;

/**
 * Final settlement operations for an escrowed trade.
 *
 * <p>{@link #settle(TradeEscrow)} must be atomic and idempotent. Returning
 * {@code false} or throwing an exception means that no balances were changed.
 * {@link #rollback(TradeEscrow)} returns the locked items to their original
 * owners. {@link #release(TradeEscrow)} makes the settled items available to
 * their new owners.</p>
 */
public interface TradeEscrowLedger
{
	boolean settle(TradeEscrow trade) throws Exception;

	default void rollback(TradeEscrow trade)
	{
	}

	default void release(TradeEscrow trade)
	{
	}
}
