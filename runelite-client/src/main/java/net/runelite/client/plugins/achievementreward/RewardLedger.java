package net.runelite.client.plugins.achievementreward;

/**
 * Ledger boundary for the actual player balance update.
 *
 * <p>{@link #creditOnce(RewardGrantKey, long, long)} must atomically insert a
 * unique ledger row and apply the balance change in one transaction. Replaying
 * the same key is a no-op. This idempotency is what makes recovery after a
 * process crash safe: the grant row may be replayed, but the balance cannot be
 * credited twice.</p>
 */
public interface RewardLedger
{
	/**
	 * @return {@code true} when this call inserted the ledger entry and applied
	 * the reward, or {@code false} when the key was already present
	 */
	boolean creditOnce(RewardGrantKey key, long amount, long now) throws Exception;

	boolean contains(RewardGrantKey key);
}
