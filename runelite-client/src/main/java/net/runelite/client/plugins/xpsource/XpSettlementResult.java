package net.runelite.client.plugins.xpsource;

import java.util.Collections;
import java.util.List;
import lombok.Value;

/**
 * Immutable snapshot produced once a settlement has finished.
 * <p>
 * {@link #xp} is the final, capped and rounded experience. {@link #uncappedXp} is the
 * value before the cap was applied, and {@link #breakdown} contains one entry per applied
 * step in application order.
 */
@Value
public class XpSettlementResult
{
	long xp;
	long uncappedXp;
	boolean capped;
	double cap;
	List<XpBreakdownEntry> breakdown;
	List<String> warnings;

	public List<XpBreakdownEntry> getBreakdown()
	{
		return Collections.unmodifiableList(breakdown);
	}

	public List<String> getWarnings()
	{
		return Collections.unmodifiableList(warnings);
	}
}
