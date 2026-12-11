package net.runelite.client.plugins.achievementreward;

/**
 * Result category of a reward grant request.
 */
public enum RewardGrantOutcome
{
	/**
	 * This request inserted the ledger entry and granted the reward.
	 */
	GRANTED,

	/**
	 * The unique ledger entry already existed; no balance change was made.
	 */
	ALREADY_GRANTED,

	/**
	 * The request is durably claimed as pending, but the ledger could not be
	 * confirmed. Reconciliation will safely finish it.
	 */
	DEFERRED
}
