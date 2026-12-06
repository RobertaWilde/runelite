package net.runelite.client.plugins.tradeescrow;

/**
 * Result of attempting to advance an escrow stage.
 */
public enum TransitionStatus
{
	APPLIED,
	ALREADY_CONFIRMED,
	ALREADY_CLOSED,
	EXPIRED,
	SETTLEMENT_FAILED,
	RELEASE_FAILED,
	NOT_FOUND,
	NOT_A_PARTY,
	INVALID_STAGE
}
