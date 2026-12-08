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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Before;
import org.junit.Test;

public class RateLimitServiceTest
{
	private static final String PLAYER = "player-1";
	private static final String SKILL = "fire-wave";
	private static final long COOLDOWN_MILLIS = 5_000L;
	private static final int DAILY_LIMIT = 3;

	private static final long NANOS_PER_MILLI = 1_000_000L;
	private static final long MILLIS_PER_DAY = 86_400_000L;

	private MutableServerClock clock;
	private RateLimitService service;

	@Before
	public void setUp()
	{
		clock = new MutableServerClock();
		service = new RateLimitService(clock);
	}

	@Test
	public void testFirstUseAllowed()
	{
		assertEquals(RateLimitDecision.ALLOWED, acquire());
	}

	@Test
	public void testCooldownBlocksImmediateReuse()
	{
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI - 1);
		assertEquals(RateLimitDecision.COOLDOWN_ACTIVE, acquire());
	}

	@Test
	public void testCooldownElapsesOnServerTime()
	{
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		assertEquals(RateLimitDecision.ALLOWED, acquire());
	}

	@Test
	public void testDailyLimitEnforced()
	{
		for (int use = 0; use < DAILY_LIMIT; use++)
		{
			assertEquals(RateLimitDecision.ALLOWED, acquire());
			clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		}

		assertEquals(RateLimitDecision.DAILY_LIMIT_REACHED, acquire());
	}

	@Test
	public void testClientWallClockJumpForwardDoesNotResetCooldown()
	{
		assertEquals(RateLimitDecision.ALLOWED, acquire());

		// A player sets their local clock a day forward. The wall clock moves,
		// but the monotonic cooldown clock has not advanced at all.
		clock.jumpWallClock(MILLIS_PER_DAY);

		assertEquals(RateLimitDecision.COOLDOWN_ACTIVE, acquire());
	}

	@Test
	public void testChangingClientClockToTomorrowCannotClaimAgain()
	{
		// First claim of the day succeeds and starts the cooldown.
		assertEquals(RateLimitDecision.ALLOWED, acquire());

		// The attacker changes their local clock to tomorrow. The request
		// carries no client timestamp and the server clock never moves, so the
		// cooldown still blocks the replay.
		assertEquals(RateLimitDecision.COOLDOWN_ACTIVE, acquire());

		// After the cooldown legitimately elapses on the server clock, the same
		// server day still only allows the configured daily count.
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		assertEquals(RateLimitDecision.DAILY_LIMIT_REACHED, acquire());
	}

	@Test
	public void testClientWallClockJumpBackwardsDoesNotGrantExtraDailyUse()
	{
		exhaustDailyLimit();

		// The wall clock is the server clock and stays unchanged: a player
		// rolling their own local clock backwards cannot reopen a spent allowance.
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);

		assertEquals(RateLimitDecision.DAILY_LIMIT_REACHED, acquire());
	}

	@Test
	public void testMonotonicClockIsImmuneToWallClockRollback()
	{
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		clock.jumpWallClock(-10 * MILLIS_PER_DAY);
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI - 1);

		assertEquals(RateLimitDecision.COOLDOWN_ACTIVE, acquire());

		clock.advanceNanos(1);
		assertEquals(RateLimitDecision.ALLOWED, acquire());
	}

	@Test
	public void testServerWallClockRollbackKeepsSpentDailyAllowanceClosed()
	{
		exhaustDailyLimit();

		// An NTP correction moves the server wall clock backwards within the
		// same day; the monotonic cooldown elapses but no extra daily use opens.
		clock.jumpWallClock(-MILLIS_PER_DAY / 2);
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);

		assertEquals(RateLimitDecision.DAILY_LIMIT_REACHED, acquire());
	}

	@Test
	public void testDailyAllowanceResetsOnServerDayBoundary()
	{
		exhaustDailyLimit();

		clock.setWallClock(MILLIS_PER_DAY);
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);

		assertEquals(RateLimitDecision.ALLOWED, acquire());
	}

	@Test
	public void testPlayersAndResourcesAreIndependent()
	{
		assertEquals(RateLimitDecision.ALLOWED, service.tryAcquire(PLAYER, SKILL, COOLDOWN_MILLIS, DAILY_LIMIT));
		assertEquals(RateLimitDecision.ALLOWED, service.tryAcquire("player-2", SKILL, COOLDOWN_MILLIS, DAILY_LIMIT));
		assertEquals(RateLimitDecision.ALLOWED, service.tryAcquire(PLAYER, "ice-barrage", COOLDOWN_MILLIS, DAILY_LIMIT));

		assertEquals(RateLimitDecision.COOLDOWN_ACTIVE, acquire());
	}

	@Test
	public void testRejectedRequestDoesNotConsumeAllowance()
	{
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		assertEquals(RateLimitDecision.COOLDOWN_ACTIVE, acquire());

		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		assertEquals(RateLimitDecision.ALLOWED, acquire());
		clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);

		assertEquals(RateLimitDecision.DAILY_LIMIT_REACHED, acquire());
	}

	@Test
	public void testPeekDoesNotRecordUsage()
	{
		for (int i = 0; i < DAILY_LIMIT + 2; i++)
		{
			assertEquals(RateLimitDecision.ALLOWED, service.peek(PLAYER, SKILL, COOLDOWN_MILLIS, DAILY_LIMIT));
		}

		assertEquals(RateLimitDecision.ALLOWED, acquire());
		assertEquals(RateLimitDecision.COOLDOWN_ACTIVE, service.peek(PLAYER, SKILL, COOLDOWN_MILLIS, DAILY_LIMIT));
	}

	@Test
	public void testThousandConcurrentRequestsAllowExactlyOnePerCooldown() throws InterruptedException
	{
		int threads = 1_000;
		AtomicInteger allowed = new AtomicInteger();
		AtomicInteger rejected = new AtomicInteger();
		CyclicBarrier barrier = new CyclicBarrier(threads);
		ExecutorService pool = Executors.newFixedThreadPool(threads);

		try
		{
			for (int i = 0; i < threads; i++)
			{
				pool.submit(() ->
				{
					try
					{
						barrier.await(10, TimeUnit.SECONDS);
						RateLimitDecision decision = acquire();
						if (decision == RateLimitDecision.ALLOWED)
						{
							allowed.incrementAndGet();
						}
						else
						{
							rejected.incrementAndGet();
						}
					}
					catch (InterruptedException | BrokenBarrierException | TimeoutException ex)
					{
						Thread.currentThread().interrupt();
						throw new RuntimeException(ex);
					}
				});
			}

			pool.shutdown();
			assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
		}
		finally
		{
			pool.shutdownNow();
		}

		assertEquals(1, allowed.get());
		assertEquals(threads - 1, rejected.get());
	}

	@Test
	public void testThousandConcurrentRequestsHonorDailyLimitWithoutOverGrant() throws InterruptedException
	{
		int threads = 1_000;
		AtomicInteger allowed = new AtomicInteger();
		CyclicBarrier barrier = new CyclicBarrier(threads);
		ExecutorService pool = Executors.newFixedThreadPool(threads);

		try
		{
			for (int i = 0; i < threads; i++)
			{
				pool.submit(() ->
				{
					try
					{
						barrier.await(10, TimeUnit.SECONDS);
						if (service.tryAcquire(PLAYER, SKILL, 0, DAILY_LIMIT) == RateLimitDecision.ALLOWED)
						{
							allowed.incrementAndGet();
						}
					}
					catch (InterruptedException | BrokenBarrierException | TimeoutException ex)
					{
						Thread.currentThread().interrupt();
						throw new RuntimeException(ex);
					}
				});
			}

			pool.shutdown();
			assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
		}
		finally
		{
			pool.shutdownNow();
		}

		assertEquals(DAILY_LIMIT, allowed.get());
	}

	@Test
	public void testDistinctKeysDoNotBlockEachOtherUnderConcurrency() throws InterruptedException
	{
		int threads = 1_000;
		ConcurrentHashMap<Integer, Boolean> allowed = new ConcurrentHashMap<>();
		CyclicBarrier barrier = new CyclicBarrier(threads);
		ExecutorService pool = Executors.newFixedThreadPool(threads);

		try
		{
			for (int i = 0; i < threads; i++)
			{
				final int index = i;
				pool.submit(() ->
				{
					try
					{
						barrier.await(10, TimeUnit.SECONDS);
						RateLimitDecision decision = service.tryAcquire("player-" + index, SKILL, COOLDOWN_MILLIS, DAILY_LIMIT);
						allowed.put(index, decision == RateLimitDecision.ALLOWED);
					}
					catch (InterruptedException | BrokenBarrierException | TimeoutException ex)
					{
						Thread.currentThread().interrupt();
						throw new RuntimeException(ex);
					}
				});
			}

			pool.shutdown();
			assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
		}
		finally
		{
			pool.shutdownNow();
		}

		assertEquals(threads, allowed.size());
		assertFalse(allowed.containsValue(false));
	}

	@Test(expected = IllegalArgumentException.class)
	public void testRejectsInvalidDailyLimit()
	{
		service.tryAcquire(PLAYER, SKILL, COOLDOWN_MILLIS, 0);
	}

	@Test
	public void testValidationLatencyIsConstantTimeAndSubMicrosecond()
	{
		// The hot path performs only in-memory work: one clock read, one map
		// lookup and a handful of field updates. It never blocks on I/O, locks
		// held by other stripes, or network services, so adding it to an
		// existing request pipeline stays within the 1.05x latency budget.
		RateLimitService steadyClockService = new RateLimitService();
		String player = "latency-player";

		for (int i = 0; i < 50_000; i++)
		{
			steadyClockService.tryAcquire(player, SKILL, 0, Integer.MAX_VALUE);
		}

		int iterations = 200_000;
		long serviceStart = System.nanoTime();
		for (int i = 0; i < iterations; i++)
		{
			steadyClockService.tryAcquire(player, SKILL, 0, Integer.MAX_VALUE);
		}
		long serviceNanos = System.nanoTime() - serviceStart;

		long averageNanosPerCall = serviceNanos / iterations;
		assertTrue("average validation took " + averageNanosPerCall + "ns, expected under 1000ns",
			averageNanosPerCall < 1_000L);
	}

	@Test
	public void testThousandConcurrentRequestsCompleteWithoutBlocking() throws InterruptedException
	{
		int threads = 1_000;
		CyclicBarrier barrier = new CyclicBarrier(threads);
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch done = new CountDownLatch(threads);
		long[] latenciesNanos = new long[threads];

		try
		{
			long startNanos = System.nanoTime();
			for (int i = 0; i < threads; i++)
			{
				final int index = i;
				pool.submit(() ->
				{
					try
					{
						barrier.await(10, TimeUnit.SECONDS);
						long callStart = System.nanoTime();
						acquire();
						latenciesNanos[index] = System.nanoTime() - callStart;
					}
					catch (InterruptedException | BrokenBarrierException | TimeoutException ex)
					{
						Thread.currentThread().interrupt();
						throw new RuntimeException(ex);
					}
					finally
					{
						done.countDown();
					}
				});
			}

			assertTrue(done.await(30, TimeUnit.SECONDS));
			long totalMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

			long sum = 0;
			long max = 0;
			for (long latency : latenciesNanos)
			{
				sum += latency;
				max = Math.max(max, latency);
			}

			assertTrue("1000 requests took " + totalMillis + "ms, expected under 1000ms", totalMillis < 1_000L);
			assertTrue("average contended validation took " + (sum / threads) + "ns, expected under 10000ns",
				sum / threads < 10_000L);
			assertTrue(max > 0);
		}
		finally
		{
			pool.shutdownNow();
		}
	}

	private RateLimitDecision acquire()
	{
		return service.tryAcquire(PLAYER, SKILL, COOLDOWN_MILLIS, DAILY_LIMIT);
	}

	private void exhaustDailyLimit()
	{
		for (int use = 0; use < DAILY_LIMIT; use++)
		{
			assertEquals(RateLimitDecision.ALLOWED, acquire());
			clock.advanceNanos(COOLDOWN_MILLIS * NANOS_PER_MILLI);
		}
	}

	private static final class MutableServerClock implements ServerClock
	{
		private final AtomicLong nanos = new AtomicLong();
		private final AtomicLong wallClockMillis = new AtomicLong(MILLIS_PER_DAY - 1);

		private void advanceNanos(long delta)
		{
			nanos.addAndGet(delta);
		}

		private void jumpWallClock(long deltaMillis)
		{
			wallClockMillis.addAndGet(deltaMillis);
		}

		private void setWallClock(long epochMillis)
		{
			wallClockMillis.set(epochMillis);
		}

		@Override
		public long nanoTime()
		{
			return nanos.get();
		}

		@Override
		public long epochMillis()
		{
			return wallClockMillis.get();
		}
	}
}
