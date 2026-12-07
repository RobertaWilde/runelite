package net.runelite.client.plugins.xpsource;

import lombok.Value;

/**
 * One line of the itemized experience breakdown.
 * <p>
 * Every step of a settlement is recorded as an entry, including the synthetic cap and
 * rounding steps, so the full calculation can be audited in application order.
 */
@Value
public class XpBreakdownEntry
{
	/**
	 * Zero based position in which the step was applied.
	 */
	int applicationOrder;

	/**
	 * Source id, or {@code "cap"} / {@code "rounding"} for the synthetic steps.
	 */
	String sourceId;

	/**
	 * Human readable source name.
	 */
	String name;

	/**
	 * Source type / merge group.
	 */
	XpSourceType type;

	/**
	 * Raw value of the source (flat amount, factor, or the cap/rounded value).
	 */
	double value;

	/**
	 * Running total before the step.
	 */
	double before;

	/**
	 * Running total after the step.
	 */
	double after;
}
