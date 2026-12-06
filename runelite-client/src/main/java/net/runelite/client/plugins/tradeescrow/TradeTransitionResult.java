package net.runelite.client.plugins.tradeescrow;

import javax.annotation.Nullable;

/**
 * Outcome of a stage transition and a snapshot of the row after the attempt.
 */
public final class TradeTransitionResult
{
	private final TransitionStatus status;
	@Nullable
	private final TradeEscrow trade;

	private TradeTransitionResult(TransitionStatus status, @Nullable TradeEscrow trade)
	{
		this.status = status;
		this.trade = trade;
	}

	static TradeTransitionResult applied(TradeEscrow trade)
	{
		return new TradeTransitionResult(TransitionStatus.APPLIED, trade);
	}

	static TradeTransitionResult rejected(TransitionStatus status, @Nullable TradeEscrow trade)
	{
		return new TradeTransitionResult(status, trade);
	}

	public TransitionStatus getStatus()
	{
		return status;
	}

	@Nullable
	public TradeEscrow getTrade()
	{
		return trade;
	}

	public boolean isApplied()
	{
		return status == TransitionStatus.APPLIED;
	}
}
