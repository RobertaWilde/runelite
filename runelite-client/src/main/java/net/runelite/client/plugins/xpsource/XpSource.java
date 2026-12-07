package net.runelite.client.plugins.xpsource;

import lombok.Value;

/**
 * A single experience modifier registered for a settlement.
 * <p>
 * The {@code sourceId} is the identity used for duplicate detection: registering the same
 * id twice does not apply the modifier twice.
 */
@Value
public class XpSource
{
	/**
	 * Stable identity of the source, e.g. {@code "double_xp_event"} or {@code "bonecrusher"}.
	 */
	String sourceId;

	/**
	 * Human readable name rendered in the breakdown.
	 */
	String name;

	/**
	 * Merge group the source belongs to.
	 */
	XpSourceType type;

	/**
	 * Source value: flat experience for {@link XpSourceType#ADDITIVE}, factor
	 * (2.0 = double, 0.0 = zeroes the result, 1.0 = unchanged) for
	 * {@link XpSourceType#MULTIPLICATIVE}.
	 */
	double value;
}
