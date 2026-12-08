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

/**
 * Server-owned time source. All cooldown and daily-limit decisions are made
 * exclusively from values produced by this clock; timestamps supplied by the
 * client are never read, so changing the local clock on a player's machine
 * cannot influence any decision.
 */
@FunctionalInterface
public interface ServerClock
{
	/**
	 * Monotonic time in nanoseconds, suitable for measuring elapsed cooldowns.
	 * The returned values only ever increase within a running server process
	 * and are unaffected by wall-clock adjustments such as setting the system
	 * clock forwards or backwards.
	 *
	 * @return a monotonically increasing nanosecond timestamp
	 */
	long nanoTime();

	/**
	 * Current wall-clock time in milliseconds since the epoch, as observed by
	 * the server. Used only for determining the server's current calendar day.
	 *
	 * @return server wall-clock time in epoch milliseconds
	 */
	default long epochMillis()
	{
		return System.currentTimeMillis();
	}

	/**
	 * Default clock backed by the server JVM. {@link System#nanoTime()} is
	 * monotonic and independent of any client-controlled clock.
	 *
	 * @return the production server clock
	 */
	static ServerClock system()
	{
		return System::nanoTime;
	}
}
