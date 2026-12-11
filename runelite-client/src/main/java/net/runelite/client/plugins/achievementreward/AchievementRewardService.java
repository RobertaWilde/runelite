package net.runelite.client.plugins.achievementreward;

import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Idempotent achievement reward issuance.
 *
 * <p>A grant is identified by {@link RewardGrantKey}, which contains the
 * account and achievement but no device or session identity. Even if several
 * clients complete the achievement at the same instant, only the first request
 * can create the row. Every request then converges on one unique ledger entry.</p>
 *
 * <p>The write path is deliberately a small saga:</p>
 * <ol>
 *     <li>Atomically insert a {@link RewardGrantStatus#PENDING} row.</li>
 *     <li>Insert the unique ledger entry and apply the balance atomically.</li>
 *     <li>Advance the grant row to {@link RewardGrantStatus#GRANTED}.</li>
 * </ol>
 *
 * <p>A crash before step 2 or 3 leaves a pending row. A crash after step 2 but
 * before step 3 leaves both a pending row and a ledger entry. In both cases
 * {@link #reconcile(int)} safely replays the ledger operation; the ledger's
 * unique key prevents a second balance change.</p>
 */
public final class AchievementRewardService
{
	private static final Logger log = LoggerFactory.getLogger(AchievementRewardService.class);

	private final RewardGrantStore store;
	private final RewardLedger ledger;
	private final LongSupplier clock;

	public AchievementRewardService()
	{
		this(new RewardGrantTable(), new InMemoryRewardLedger(), System::currentTimeMillis);
	}

	public AchievementRewardService(RewardGrantStore store, RewardLedger ledger)
	{
		this(store, ledger, System::currentTimeMillis);
	}

	public AchievementRewardService(RewardGrantStore store, RewardLedger ledger, LongSupplier clock)
	{
		this.store = Objects.requireNonNull(store, "store");
		this.ledger = Objects.requireNonNull(ledger, "ledger");
		this.clock = Objects.requireNonNull(clock, "clock");
	}

	/**
	 * Grants an achievement reward at most once for the account.
	 *
	 * @param accountId     stable account identifier, never a device identifier
	 * @param achievementId stable achievement identifier
	 * @param rewardAmount positive reward amount; only the first sender's amount
	 *                     is retained if callers race
	 */
	public RewardGrantResult grant(String accountId, String achievementId, long rewardAmount)
	{
		return grant(RewardGrantKey.of(accountId, achievementId), rewardAmount);
	}

	public RewardGrantResult grant(RewardGrantKey key, long rewardAmount)
	{
		Objects.requireNonNull(key, "key");
		if (rewardAmount <= 0)
		{
			throw new IllegalArgumentException("rewardAmount must be positive");
		}

		RewardGrantRecord row = store.createOrGet(key, rewardAmount, clock.getAsLong());
		if (row.getStatus() == RewardGrantStatus.GRANTED)
		{
			return RewardGrantResult.alreadyGranted(key, row.getRewardAmount());
		}

		return completePending(row);
	}

	/**
	 * Replays all pending rows. Safe to call from a scheduled recovery job and
	 * safe to run concurrently with normal grant requests.
	 */
	public RewardReconciliationReport reconcile()
	{
		return reconcile(0);
	}

	/**
	 * Replays a bounded batch of pending rows.
	 *
	 * @param limit maximum rows to inspect, or zero for all pending rows
	 */
	public RewardReconciliationReport reconcile(int limit)
	{
		if (limit < 0)
		{
			throw new IllegalArgumentException("limit must be non-negative");
		}

		List<RewardGrantRecord> pending = store.findPending(limit);
		int newlyCredited = 0;
		int alreadyCredited = 0;
		int stillPending = 0;

		for (RewardGrantRecord row : pending)
		{
			RewardGrantResult result = completePending(row);
			switch (result.getOutcome())
			{
				case GRANTED:
					newlyCredited++;
					break;
				case ALREADY_GRANTED:
					alreadyCredited++;
					break;
				case DEFERRED:
					stillPending++;
					break;
			}
		}

		return new RewardReconciliationReport(
			pending.size(),
			newlyCredited,
			alreadyCredited,
			stillPending);
	}

	@Nullable
	public RewardGrantRecord getGrant(String accountId, String achievementId)
	{
		return store.find(RewardGrantKey.of(accountId, achievementId));
	}

	private RewardGrantResult completePending(RewardGrantRecord row)
	{
		RewardGrantKey key = row.getKey();
		long now = clock.getAsLong();
		try
		{
			boolean creditedNow = ledger.creditOnce(key, row.getRewardAmount(), now);
			if (!store.markGranted(key, now))
			{
				log.error("Reward grant row disappeared before completion: {}", key);
				return RewardGrantResult.deferred(key, row.getRewardAmount(), "grant row disappeared");
			}

			return creditedNow
				? RewardGrantResult.granted(key, row.getRewardAmount())
				: RewardGrantResult.alreadyGranted(key, row.getRewardAmount());
		}
		catch (Exception ex)
		{
			log.warn("Reward ledger unavailable for {}; grant remains pending", key, ex);
			return RewardGrantResult.deferred(key, row.getRewardAmount(), ex.getMessage());
		}
	}
}
