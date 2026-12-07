package net.runelite.client.plugins.xpsource;

/**
 * Classification of an experience source and the merge group it belongs to.
 * <p>
 * Merge rules:
 * <ul>
 *     <li>{@link #BASE} - the raw monster experience, always applied first.</li>
 *     <li>{@link #ADDITIVE} - flat experience amounts (team bonus, quest rewards, ...).
 *     All additive sources are summed into a single pool: {@code base + sum(flat)}.</li>
 *     <li>{@link #MULTIPLICATIVE} - experience factors (double xp event, bonus items, ...).
 *     The factors are multiplied together and applied to the additive pool:
 *     {@code (base + sum(flat)) * product(factor)}.</li>
 *     <li>{@link #CAP} - synthetic step recording the cap clamp, applied after every source.</li>
 *     <li>{@link #ROUNDING} - synthetic step recording the single final rounding.</li>
 * </ul>
 */
public enum XpSourceType
{
	BASE,
	ADDITIVE,
	MULTIPLICATIVE,
	CAP,
	ROUNDING
}
