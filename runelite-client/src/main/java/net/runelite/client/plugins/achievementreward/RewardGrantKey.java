package net.runelite.client.plugins.achievementreward;

import java.util.Objects;

/**
 * Stable identity of one achievement reward.
 *
 * <p>The device and session are deliberately excluded. Every device completing
 * the same achievement for the same account maps to the same key.</p>
 */
public final class RewardGrantKey
{
	static final int MAX_ID_LENGTH = 256;

	private final String accountId;
	private final String achievementId;

	private RewardGrantKey(String accountId, String achievementId)
	{
		this.accountId = accountId;
		this.achievementId = achievementId;
	}

	public static RewardGrantKey of(String accountId, String achievementId)
	{
		return new RewardGrantKey(
			requireId(accountId, "accountId"),
			requireId(achievementId, "achievementId"));
	}

	private static String requireId(String value, String name)
	{
		Objects.requireNonNull(value, name);
		if (value.isEmpty() || value.length() > MAX_ID_LENGTH)
		{
			throw new IllegalArgumentException(name + " must contain 1 to " + MAX_ID_LENGTH + " characters");
		}
		return value;
	}

	public String getAccountId()
	{
		return accountId;
	}

	public String getAchievementId()
	{
		return achievementId;
	}

	@Override
	public boolean equals(Object obj)
	{
		if (this == obj)
		{
			return true;
		}
		if (!(obj instanceof RewardGrantKey))
		{
			return false;
		}
		RewardGrantKey other = (RewardGrantKey) obj;
		return accountId.equals(other.accountId) && achievementId.equals(other.achievementId);
	}

	@Override
	public int hashCode()
	{
		return 31 * accountId.hashCode() + achievementId.hashCode();
	}

	@Override
	public String toString()
	{
		return accountId + '/' + achievementId;
	}
}
