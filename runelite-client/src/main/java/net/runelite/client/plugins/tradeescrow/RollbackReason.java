package net.runelite.client.plugins.tradeescrow;

/**
 * Why an escrowed trade was rolled back.
 */
public enum RollbackReason
{
	TIMEOUT,
	CANCELLED,
	DISCONNECTED,
	SETTLEMENT_FAILED
}
