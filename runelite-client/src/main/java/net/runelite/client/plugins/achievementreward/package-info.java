/**
 * Exactly-once issuance for achievement rewards.
 *
 * <p>Trust boundary: the issuance key is account plus achievement. A device,
 * client session or request id must never be part of the key, otherwise two
 * devices can each create an independent grant.</p>
 *
 * <p>Persistence requirements for a production adapter:</p>
 * <ul>
 *     <li>A unique constraint on {@code (account_id, achievement_id)} in the
 *     grant table, with insert-or-read claim semantics.</li>
 *     <li>A unique ledger key on the same pair, where ledger insert and
 *     balance update commit in one transaction.</li>
 *     <li>Pending grant rows are retained for at least seven days so delayed
 *     completions and recovery jobs cannot reopen an old grant.</li>
 * </ul>
 *
 * <p>The hot path performs one unique insert, one unique ledger transaction
 * and one indexed update. It uses no global lock. Unrelated rewards only share
 * a short striped lock in the in-memory ledger; separate keys can proceed
 * concurrently. Reconciliation replays pending rows and relies on the ledger's
 * unique key to make every replay a no-op after the first successful credit.</p>
 */
package net.runelite.client.plugins.achievementreward;
