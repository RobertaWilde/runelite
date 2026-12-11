package net.runelite.client.plugins.achievementreward;

/**
 * Immutable snapshot of one reward grant row.
 */
public final class RewardGrantRecord
{
	private final RewardGrantKey key;
	private final long rewardAmount;
	private final RewardGrantStatus status;
	private final long createdAt;
	private final long updatedAt;

	RewardGrantRecord(
		RewardGrantKey key,
		long rewardAmount,
		RewardGrantStatus status,
		long createdAt,
		long updatedAt)
	{
		this.key = key;
		this.rewardAmount = rewardAmount;
		this.status = status;
		this.createdAt = createdAt;
		this.updatedAt = updatedAt;
	}

	public RewardGrantKey getKey()
	{
		return key;
	}

	public long getRewardAmount()
	{
		return rewardAmount;
	}

	public RewardGrantStatus getStatus()
	{
		return status;
	}

	public long getCreatedAt()
	{
		return createdAt;
	}

	public long getUpdatedAt()
	{
		return updatedAt;
	}

	RewardGrantRecord markGranted(long now)
	{
		if (status == RewardGrantStatus.GRANTED)
		{
			return this;
		}
		return new RewardGrantRecord(key, rewardAmount, RewardGrantStatus.GRANTED, createdAt, now);
	}
}
