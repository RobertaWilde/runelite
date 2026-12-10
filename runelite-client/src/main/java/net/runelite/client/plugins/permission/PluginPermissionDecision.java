package net.runelite.client.plugins.permission;

public final class PluginPermissionDecision
{
	private static final PluginPermissionDecision ALLOWED = new PluginPermissionDecision(true, null);

	private final boolean allowed;
	private final PluginPermissionDenialReason reason;

	private PluginPermissionDecision(boolean allowed, PluginPermissionDenialReason reason)
	{
		this.allowed = allowed;
		this.reason = reason;
	}

	public static PluginPermissionDecision allowed()
	{
		return ALLOWED;
	}

	public static PluginPermissionDecision denied(PluginPermissionDenialReason reason)
	{
		if (reason == null)
		{
			return denied(PluginPermissionDenialReason.INVALID_ARGUMENT);
		}

		return new PluginPermissionDecision(false, reason);
	}

	public boolean isAllowed()
	{
		return allowed;
	}

	public PluginPermissionDenialReason getReason()
	{
		return reason;
	}
}
