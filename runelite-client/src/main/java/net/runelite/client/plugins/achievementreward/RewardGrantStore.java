package net.runelite.client.plugins.achievementreward;

import java.util.List;
import javax.annotation.Nullable;

/**
 * Persistence boundary for reward grant rows.
 *
 * <p>A production implementation must enforce a unique constraint on
 * {@link RewardGrantKey}. The create operation must therefore be an atomic
 * insert-or-read, not a read followed by an insert.</p>
 */
public interface RewardGrantStore
{
	/**
	 * Atomically inserts a {@link RewardGrantStatus#PENDING} row or returns the
	 * row that already owns the key.
	 */
	RewardGrantRecord createOrGet(RewardGrantKey key, long rewardAmount, long now);

	@Nullable
	RewardGrantRecord find(RewardGrantKey key);

	/**
	 * Atomically changes a pending row to granted.
	 *
	 * @return {@code true} when the row exists and is granted
	 */
	boolean markGranted(RewardGrantKey key, long now);

	/**
	 * Returns pending rows for reconciliation.
	 *
	 * @param limit maximum number of rows, or a non-positive value for no limit
	 */
	List<RewardGrantRecord> findPending(int limit);
}
