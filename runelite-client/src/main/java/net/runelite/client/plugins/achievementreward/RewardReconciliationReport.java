package net.runelite.client.plugins.achievementreward;

/**
 * Summary of one reconciliation pass over pending grant rows.
 */
public final class RewardReconciliationReport
{
	private final int examined;
	private final int newlyCredited;
	private final int alreadyCredited;
	private final int stillPending;

	RewardReconciliationReport(int examined, int newlyCredited, int alreadyCredited, int stillPending)
	{
		this.examined = examined;
		this.newlyCredited = newlyCredited;
		this.alreadyCredited = alreadyCredited;
		this.stillPending = stillPending;
	}

	public int getExamined()
	{
		return examined;
	}

	public int getNewlyCredited()
	{
		return newlyCredited;
	}

	public int getAlreadyCredited()
	{
		return alreadyCredited;
	}

	public int getStillPending()
	{
		return stillPending;
	}

	public int getCompleted()
	{
		return newlyCredited + alreadyCredited;
	}

	public boolean isClean()
	{
		return stillPending == 0;
	}
}
