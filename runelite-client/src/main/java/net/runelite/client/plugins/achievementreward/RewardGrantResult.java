package net.runelite.client.plugins.achievementreward;

import javax.annotation.Nullable;

/**
 * Outcome of one grant call.
 */
public final class RewardGrantResult
{
	private final RewardGrantKey key;
	private final long rewardAmount;
	private final RewardGrantOutcome outcome;
	@Nullable
	private final String detail;

	private RewardGrantResult(
		RewardGrantKey key,
		long rewardAmount,
		RewardGrantOutcome outcome,
		@Nullable String detail)
	{
		this.key = key;
		this.rewardAmount = rewardAmount;
		this.outcome = outcome;
		this.detail = detail;
	}

	static RewardGrantResult granted(RewardGrantKey key, long rewardAmount)
	{
		return new RewardGrantResult(key, rewardAmount, RewardGrantOutcome.GRANTED, null);
	}

	static RewardGrantResult alreadyGranted(RewardGrantKey key, long rewardAmount)
	{
		return new RewardGrantResult(key, rewardAmount, RewardGrantOutcome.ALREADY_GRANTED, null);
	}

	static RewardGrantResult deferred(RewardGrantKey key, long rewardAmount, @Nullable String detail)
	{
		return new RewardGrantResult(key, rewardAmount, RewardGrantOutcome.DEFERRED, detail);
	}

	public RewardGrantKey getKey()
	{
		return key;
	}

	public long getRewardAmount()
	{
		return rewardAmount;
	}

	public RewardGrantOutcome getOutcome()
	{
		return outcome;
	}

	@Nullable
	public String getDetail()
	{
		return detail;
	}

	/**
	 * @return whether the reward is known to have been granted exactly once
	 */
	public boolean isGranted()
	{
		return outcome == RewardGrantOutcome.GRANTED || outcome == RewardGrantOutcome.ALREADY_GRANTED;
	}

	public boolean isDeferred()
	{
		return outcome == RewardGrantOutcome.DEFERRED;
	}
}
