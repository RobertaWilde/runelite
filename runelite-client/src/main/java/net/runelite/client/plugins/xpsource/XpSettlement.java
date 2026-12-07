package net.runelite.client.plugins.xpsource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Reusable experience settlement engine.
 * <p>
 * Merge rules, applied in this fixed order:
 * <ol>
 *     <li>The base experience (the raw monster xp) is the starting running total.</li>
 *     <li>All {@link XpSourceType#ADDITIVE} sources are summed: {@code base + sum(flat)}.</li>
 *     <li>All {@link XpSourceType#MULTIPLICATIVE} factors are multiplied onto the running
 *     total in registration order: {@code (base + sum(flat)) * product(factor)}. A factor
 *     of {@code 0} forces the result to {@code 0}.</li>
 *     <li>The running total is clamped to {@link #getCap()} (cap timing: before rounding).</li>
 *     <li>The capped value is rounded exactly once, half up, to a whole number.</li>
 * </ol>
 * All intermediate math runs in {@code double}; no rounding happens before the final step.
 * <p>
 * The hot path ({@link #settle()}) only touches preallocated primitive arrays and performs
 * no allocation, so a single instance can be reused across many settlements.
 */
public class XpSettlement
{
	/**
	 * Cap value that disables clamping.
	 */
	public static final double NO_CAP = Double.POSITIVE_INFINITY;

	private static final int INITIAL_CAPACITY = 8;

	private static final byte KIND_ADDITIVE = 0;
	private static final byte KIND_MULTIPLICATIVE = 1;

	private double cap = NO_CAP;
	private double base;
	private String baseName = "Base experience";

	private byte[] kinds = new byte[INITIAL_CAPACITY];
	private String[] ids = new String[INITIAL_CAPACITY];
	private String[] names = new String[INITIAL_CAPACITY];
	private double[] values = new double[INITIAL_CAPACITY];
	private int size;

	private boolean settled;
	private boolean capped;
	private double uncappedXp;
	private double cappedXp;
	private long finalXp;

	private List<String> warnings;
	private XpSettlementResult resultCache;

	public XpSettlement()
	{
	}

	public XpSettlement(double cap)
	{
		if (cap < 0)
		{
			throw new IllegalArgumentException("cap must be >= 0");
		}
		this.cap = cap;
	}

	/**
	 * Sets the raw base experience.
	 */
	public XpSettlement setBase(double baseXp)
	{
		return setBase("Base experience", baseXp);
	}

	/**
	 * Sets the raw base experience with a custom display name.
	 */
	public XpSettlement setBase(String baseName, double baseXp)
	{
		requireMutable();
		if (baseXp < 0)
		{
			throw new IllegalArgumentException("base experience must be >= 0");
		}
		Objects.requireNonNull(baseName, "baseName");
		this.base = baseXp;
		this.baseName = baseName;
		return this;
	}

	/**
	 * Registers an experience source. A source whose id was already registered is ignored and
	 * recorded as a warning instead of being applied twice.
	 */
	public XpSettlement addSource(XpSource source)
	{
		Objects.requireNonNull(source, "source");
		return addSource(source.getSourceId(), source.getName(), source.getType(), source.getValue());
	}

	/**
	 * Registers an experience source.
	 *
	 * @param sourceId stable identity used for duplicate detection
	 * @param name     human readable name rendered in the breakdown
	 * @param type     {@link XpSourceType#ADDITIVE} or {@link XpSourceType#MULTIPLICATIVE}
	 * @param value    flat xp for additive sources, factor for multiplicative sources
	 */
	public XpSettlement addSource(String sourceId, String name, XpSourceType type, double value)
	{
		requireMutable();
		Objects.requireNonNull(sourceId, "sourceId");
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(type, "type");
		if (sourceId.isEmpty())
		{
			throw new IllegalArgumentException("sourceId must not be empty");
		}
		if (type != XpSourceType.ADDITIVE && type != XpSourceType.MULTIPLICATIVE)
		{
			throw new IllegalArgumentException("only ADDITIVE and MULTIPLICATIVE sources can be registered");
		}
		if (value < 0 || Double.isNaN(value))
		{
			throw new IllegalArgumentException("source value must be a finite number >= 0");
		}
		if (hasSource(sourceId))
		{
			addWarning("Duplicate source '" + sourceId + "' ignored");
			return this;
		}
		ensureCapacity(size + 1);
		kinds[size] = type == XpSourceType.ADDITIVE ? KIND_ADDITIVE : KIND_MULTIPLICATIVE;
		ids[size] = sourceId;
		names[size] = name;
		values[size] = value;
		++size;
		return this;
	}

	public boolean hasSource(String sourceId)
	{
		for (int i = 0; i < size; ++i)
		{
			if (sourceId.equals(ids[i]))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Removes a previously registered source.
	 */
	public XpSettlement removeSource(String sourceId)
	{
		requireMutable();
		for (int i = 0; i < size; ++i)
		{
			if (sourceId.equals(ids[i]))
			{
				int move = size - i - 1;
				if (move > 0)
				{
					System.arraycopy(kinds, i + 1, kinds, i, move);
					System.arraycopy(ids, i + 1, ids, i, move);
					System.arraycopy(names, i + 1, names, i, move);
					System.arraycopy(values, i + 1, values, i, move);
				}
				--size;
				kinds[size] = 0;
				ids[size] = null;
				names[size] = null;
				values[size] = 0;
				return this;
			}
		}
		return this;
	}

	/**
	 * Removes every registered source while keeping the cap.
	 */
	public XpSettlement clearSources()
	{
		requireMutable();
		for (int i = 0; i < size; ++i)
		{
			ids[i] = null;
			names[i] = null;
			values[i] = 0;
			kinds[i] = 0;
		}
		size = 0;
		return this;
	}

	/**
	 * Clears all inputs and results so the instance can be reused.
	 */
	public XpSettlement reset()
	{
		base = 0;
		clearSources();
		settled = false;
		capped = false;
		uncappedXp = 0;
		cappedXp = 0;
		finalXp = 0;
		warnings = null;
		resultCache = null;
		baseName = "Base experience";
		return this;
	}

	/**
	 * Applies the merge rules and freezes the settlement. Safe to call repeatedly; only the
	 * first call records cap/zero-factor warnings.
	 */
	public XpSettlement settle()
	{
		double running = base;

		for (int i = 0; i < size; ++i)
		{
			if (kinds[i] == KIND_ADDITIVE)
			{
				running += values[i];
			}
		}

		for (int i = 0; i < size; ++i)
		{
			if (kinds[i] == KIND_MULTIPLICATIVE)
			{
				running *= values[i];
			}
		}

		uncappedXp = running;
		cappedXp = Math.min(running, cap);
		capped = cappedXp != uncappedXp;

		// Single rounding point, half up (all values are non-negative).
		finalXp = Math.round(cappedXp);

		if (!settled)
		{
			for (int i = 0; i < size; ++i)
			{
				if (kinds[i] == KIND_MULTIPLICATIVE && values[i] == 0)
				{
					addWarning("Multiplicative source '" + ids[i] + "' is 0; experience forced to 0");
				}
			}
			if (capped)
			{
				addWarning("Cap of " + formatNumber(cap) + " exceeded; clamped from "
					+ formatNumber(uncappedXp) + " to " + formatNumber(cappedXp));
			}
		}

		settled = true;
		return this;
	}

	/**
	 * Replays the settled calculation to produce the itemized breakdown, one entry per
	 * applied step in application order.
	 */
	public List<XpBreakdownEntry> getBreakdown()
	{
		requireSettled();
		List<XpBreakdownEntry> entries = new ArrayList<>(size + 3);

		double running = 0;
		entries.add(new XpBreakdownEntry(entries.size(), "base",
			baseName, XpSourceType.BASE, base, running, base));
		running = base;

		for (int i = 0; i < size; ++i)
		{
			if (kinds[i] != KIND_ADDITIVE)
			{
				continue;
			}
			double before = running;
			running += values[i];
			entries.add(new XpBreakdownEntry(entries.size(), ids[i], names[i],
				XpSourceType.ADDITIVE, values[i], before, running));
		}

		for (int i = 0; i < size; ++i)
		{
			if (kinds[i] != KIND_MULTIPLICATIVE)
			{
				continue;
			}
			double before = running;
			running *= values[i];
			entries.add(new XpBreakdownEntry(entries.size(), ids[i], names[i],
				XpSourceType.MULTIPLICATIVE, values[i], before, running));
		}

		entries.add(new XpBreakdownEntry(entries.size(), "cap", "Experience cap",
			XpSourceType.CAP, cap, uncappedXp, cappedXp));
		entries.add(new XpBreakdownEntry(entries.size(), "rounding", "Final rounding",
			XpSourceType.ROUNDING, finalXp, cappedXp, finalXp));

		return entries;
	}

	/**
	 * Returns the immutable result snapshot, allocating it on first access.
	 */
	public XpSettlementResult getResult()
	{
		requireSettled();
		if (resultCache == null)
		{
			resultCache = new XpSettlementResult(finalXp, Math.round(uncappedXp), capped, cap,
				getBreakdown(), getWarnings());
		}
		return resultCache;
	}

	public double getBase()
	{
		return base;
	}

	public double getCap()
	{
		return cap;
	}

	public boolean isSettled()
	{
		return settled;
	}

	public boolean isCapped()
	{
		requireSettled();
		return capped;
	}

	public long getFinalXp()
	{
		requireSettled();
		return finalXp;
	}

	public double getUncappedXp()
	{
		requireSettled();
		return uncappedXp;
	}

	public List<String> getWarnings()
	{
		if (warnings == null)
		{
			return List.of();
		}
		return Collections.unmodifiableList(warnings);
	}

	private void ensureCapacity(int required)
	{
		if (required <= kinds.length)
		{
			return;
		}
		int newCapacity = Math.max(required, kinds.length * 2);
		kinds = Arrays.copyOf(kinds, newCapacity);
		ids = Arrays.copyOf(ids, newCapacity);
		names = Arrays.copyOf(names, newCapacity);
		values = Arrays.copyOf(values, newCapacity);
	}

	private void addWarning(String warning)
	{
		if (warnings == null)
		{
			warnings = new ArrayList<>();
		}
		warnings.add(warning);
	}

	private void requireMutable()
	{
		if (settled)
		{
			throw new IllegalStateException("settlement is frozen; call reset() before changing inputs");
		}
	}

	private void requireSettled()
	{
		if (!settled)
		{
			throw new IllegalStateException("call settle() first");
		}
	}

	private static String formatNumber(double value)
	{
		if (value == Math.rint(value) && !Double.isInfinite(value))
		{
			return Long.toString(Math.round(value));
		}
		return Double.toString(value);
	}
}
