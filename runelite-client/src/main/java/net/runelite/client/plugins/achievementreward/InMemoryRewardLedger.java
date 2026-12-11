package net.runelite.client.plugins.achievementreward;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory ledger used by tests and as a compact reference implementation.
 *
 * <p>The entry insert and balance update happen under a per-key stripe lock,
 * making the pair atomic within this process. A persistent implementation must
 * perform the same two writes in one database transaction.</p>
 */
public class InMemoryRewardLedger implements RewardLedger
{
	private static final int LOCK_STRIPES = 64;

	private final ConcurrentMap<RewardGrantKey, Long> entries = new ConcurrentHashMap<>();
	private final ConcurrentMap<String, AtomicLong> balances = new ConcurrentHashMap<>();
	private final Object[] locks = new Object[LOCK_STRIPES];

	public InMemoryRewardLedger()
	{
		for (int i = 0; i < locks.length; i++)
		{
			locks[i] = new Object();
		}
	}

	@Override
	public boolean creditOnce(RewardGrantKey key, long amount, long now)
	{
		Objects.requireNonNull(key, "key");
		if (amount <= 0)
		{
			throw new IllegalArgumentException("amount must be positive");
		}

		synchronized (lockFor(key))
		{
			if (entries.containsKey(key))
			{
				return false;
			}

			entries.put(key, amount);
			balances.computeIfAbsent(key.getAccountId(), ignored -> new AtomicLong())
				.addAndGet(amount);
			return true;
		}
	}

	@Override
	public boolean contains(RewardGrantKey key)
	{
		return entries.containsKey(Objects.requireNonNull(key, "key"));
	}

	public long getBalance(String accountId)
	{
		AtomicLong balance = balances.get(Objects.requireNonNull(accountId, "accountId"));
		return balance == null ? 0 : balance.get();
	}

	public int entryCount()
	{
		return entries.size();
	}

	public long getCreditedAmount(RewardGrantKey key)
	{
		Long amount = entries.get(Objects.requireNonNull(key, "key"));
		return amount == null ? 0 : amount;
	}

	public void clear()
	{
		entries.clear();
		balances.clear();
	}

	private Object lockFor(RewardGrantKey key)
	{
		return locks[(key.hashCode() & Integer.MAX_VALUE) % locks.length];
	}
}
