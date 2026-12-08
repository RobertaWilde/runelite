/*
 * Copyright (c) 2026, RuneLite
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */

package net.runelite.client.server.ratelimit;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-authoritative enforcement of skill cooldowns and per-day usage
 * limits.
 * <p>
 * Every decision is derived solely from the injected {@link ServerClock},
 * which reads the server's own clocks. No request parameter carries a
 * timestamp, therefore a player changing the local time on their machine has
 * no effect: cooldowns are measured with a monotonic clock that ignores
 * wall-clock changes, and daily resets follow the server calendar.
 * <p>
 * State is kept in a {@link ConcurrentHashMap} keyed by player and resource,
 * and the check-and-record step runs inside a short critical section on a
 * striped lock so that concurrent requests for the same resource are
 * serialized while distinct resources never block each other. The lock is
 * only held while reading and updating in-memory fields, which keeps the
 * per-request cost constant and free of I/O or other blocking operations.
 */
public final class RateLimitService
{
	/** Number of stripes used to reduce contention across unrelated keys. */
	private static final int LOCK_STRIPES = 64;

	private static final long NANOS_PER_MILLI = 1_000_000L;
	private static final long MILLIS_PER_DAY = 86_400_000L;

	private final ServerClock clock;
	private final Map<UsageKey, UsageState> usages = new ConcurrentHashMap<>();
	private final Object[] locks;

	/**
	 * Creates a service backed by the production server clock.
	 */
	public RateLimitService()
	{
		this(ServerClock.system());
	}

	/**
	 * Creates a service backed by the supplied clock. The alternate
	 * constructor exists for deterministic tests; production code uses the
	 * server clock.
	 *
	 * @param clock server-owned time source, never derived from client input
	 */
	public RateLimitService(ServerClock clock)
	{
		this.clock = Objects.requireNonNull(clock);
		this.locks = new Object[LOCK_STRIPES];
		for (int stripe = 0; stripe < locks.length; stripe++)
		{
			locks[stripe] = new Object();
		}
	}

	/**
	 * Atomically checks the cooldown and daily limit and, only when both
	 * pass, records the usage. A rejected request never mutates any state.
	 *
	 * @param playerId        stable identifier of the requesting player
	 * @param resourceId      identifier of the skill or reward being used
	 * @param cooldownMillis  minimum interval between two allowed uses
	 * @param dailyLimit      maximum number of allowed uses per server day
	 * @return the decision; never {@code null}
	 */
	public RateLimitDecision tryAcquire(String playerId, String resourceId, long cooldownMillis, int dailyLimit)
	{
		if (playerId == null || resourceId == null)
		{
			throw new IllegalArgumentException("playerId and resourceId are required");
		}
		if (cooldownMillis < 0 || dailyLimit <= 0)
		{
			throw new IllegalArgumentException("cooldownMillis must be non-negative and dailyLimit positive");
		}

		UsageKey key = new UsageKey(playerId, resourceId);
		synchronized (lockFor(key))
		{
			long nowNanos = clock.nanoTime();
			UsageState state = usages.get(key);

			if (state != null && nowNanos - state.lastUseNanos < cooldownMillis * NANOS_PER_MILLI)
			{
				return RateLimitDecision.COOLDOWN_ACTIVE;
			}

			long today = currentDayEpoch();
			int usedToday = state == null || state.dayEpoch != today ? 0 : state.usesToday;
			if (usedToday >= dailyLimit)
			{
				return RateLimitDecision.DAILY_LIMIT_REACHED;
			}

			if (state == null)
			{
				state = new UsageState();
				usages.put(key, state);
			}
			state.lastUseNanos = nowNanos;
			state.dayEpoch = today;
			state.usesToday = usedToday + 1;
			return RateLimitDecision.ALLOWED;
		}
	}

	/**
	 * Non-mutating check reporting whether a request would currently pass.
	 * It takes the same striped lock to guarantee it never observes a
	 * half-applied concurrent update, and records nothing.
	 *
	 * @param playerId        stable identifier of the requesting player
	 * @param resourceId      identifier of the skill or reward being used
	 * @param cooldownMillis  minimum interval between two allowed uses
	 * @param dailyLimit      maximum number of allowed uses per server day
	 * @return the decision that {@link #tryAcquire} would return
	 */
	public RateLimitDecision peek(String playerId, String resourceId, long cooldownMillis, int dailyLimit)
	{
		if (playerId == null || resourceId == null)
		{
			throw new IllegalArgumentException("playerId and resourceId are required");
		}
		if (cooldownMillis < 0 || dailyLimit <= 0)
		{
			throw new IllegalArgumentException("cooldownMillis must be non-negative and dailyLimit positive");
		}

		UsageKey key = new UsageKey(playerId, resourceId);
		synchronized (lockFor(key))
		{
			long nowNanos = clock.nanoTime();
			UsageState state = usages.get(key);

			if (state != null && nowNanos - state.lastUseNanos < cooldownMillis * NANOS_PER_MILLI)
			{
				return RateLimitDecision.COOLDOWN_ACTIVE;
			}

			long today = currentDayEpoch();
			int usedToday = state == null || state.dayEpoch != today ? 0 : state.usesToday;
			return usedToday >= dailyLimit ? RateLimitDecision.DAILY_LIMIT_REACHED : RateLimitDecision.ALLOWED;
		}
	}

	/**
	 * Removes all recorded state. Intended for tests and scheduled cleanup of
	 * abandoned player records.
	 */
	public void clear()
	{
		usages.clear();
	}

	private Object lockFor(UsageKey key)
	{
		return locks[(key.hashCode() & Integer.MAX_VALUE) % locks.length];
	}

	private long currentDayEpoch()
	{
		return Math.floorDiv(clock.epochMillis(), MILLIS_PER_DAY) * MILLIS_PER_DAY;
	}

	private static final class UsageKey
	{
		private final String playerId;
		private final String resourceId;

		private UsageKey(String playerId, String resourceId)
		{
			this.playerId = playerId;
			this.resourceId = resourceId;
		}

		@Override
		public boolean equals(Object obj)
		{
			if (this == obj)
			{
				return true;
			}
			if (!(obj instanceof UsageKey))
			{
				return false;
			}
			UsageKey other = (UsageKey) obj;
			return playerId.equals(other.playerId) && resourceId.equals(other.resourceId);
		}

		@Override
		public int hashCode()
		{
			return 31 * playerId.hashCode() + resourceId.hashCode();
		}
	}

	private static final class UsageState
	{
		private volatile long lastUseNanos;
		private volatile long dayEpoch;
		private volatile int usesToday;
	}
}
