package net.runelite.client.plugins.achievementreward;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import javax.annotation.Nullable;

/**
 * Thread-safe reference implementation of the reward grant table.
 *
 * <p>The unique-key semantics of {@link ConcurrentMap#putIfAbsent} model the
 * database constraint required by production storage. A successful claim
 * never replaces the reward amount recorded by the first device.</p>
 */
public final class RewardGrantTable implements RewardGrantStore
{
	private final ConcurrentMap<RewardGrantKey, RewardGrantRecord> rows = new ConcurrentHashMap<>();

	@Override
	public RewardGrantRecord createOrGet(RewardGrantKey key, long rewardAmount, long now)
	{
		Objects.requireNonNull(key, "key");
		if (rewardAmount <= 0)
		{
			throw new IllegalArgumentException("rewardAmount must be positive");
		}

		RewardGrantRecord candidate = new RewardGrantRecord(
			key,
			rewardAmount,
			RewardGrantStatus.PENDING,
			now,
			now);
		RewardGrantRecord existing = rows.putIfAbsent(key, candidate);
		return existing == null ? candidate : existing;
	}

	@Override
	@Nullable
	public RewardGrantRecord find(RewardGrantKey key)
	{
		return rows.get(Objects.requireNonNull(key, "key"));
	}

	@Override
	public boolean markGranted(RewardGrantKey key, long now)
	{
		Objects.requireNonNull(key, "key");
		return rows.computeIfPresent(key, (ignored, row) -> row.markGranted(now)) != null;
	}

	@Override
	public List<RewardGrantRecord> findPending(int limit)
	{
		List<RewardGrantRecord> pending = new ArrayList<>();
		for (RewardGrantRecord row : rows.values())
		{
			if (row.getStatus() == RewardGrantStatus.PENDING)
			{
				pending.add(row);
				if (limit > 0 && pending.size() >= limit)
				{
					break;
				}
			}
		}
		return pending;
	}

	public int size()
	{
		return rows.size();
	}

	public void clear()
	{
		rows.clear();
	}
}
