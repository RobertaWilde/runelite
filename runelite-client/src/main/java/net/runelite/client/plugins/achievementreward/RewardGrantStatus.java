package net.runelite.client.plugins.achievementreward;

/**
 * Durable state of a reward grant.
 */
public enum RewardGrantStatus
{
	/**
	 * A grant row exists, but the ledger has not been confirmed as committed.
	 * Rows in this state are safe to replay through reconciliation.
	 */
	PENDING,

	/**
	 * The unique ledger entry exists and the reward has been applied once.
	 */
	GRANTED
}
