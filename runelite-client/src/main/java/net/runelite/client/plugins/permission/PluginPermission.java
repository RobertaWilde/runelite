package net.runelite.client.plugins.permission;

/**
 * Access level granted for one host resource.
 */
public enum PluginPermission
{
	/** No access, even when the plugin declares another permission. */
	DENIED,
	/** Read-only calls are allowed; write calls are denied. */
	READ_ONLY,
	/** Both read and write calls are allowed. */
	READ_WRITE;

	public boolean covers(PluginPermission required)
	{
		if (required == READ_ONLY)
		{
			return this == READ_ONLY || this == READ_WRITE;
		}

		if (required == READ_WRITE)
		{
			return this == READ_WRITE;
		}

		return false;
	}
}
