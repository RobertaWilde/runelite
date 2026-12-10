package net.runelite.client.plugins.permission;

import java.util.Collections;
import java.util.Map;

public final class PluginPermissionLoadResult
{
	private final PluginPermissionLoadStatus status;
	private final Map<String, PluginPermission> grantedPermissions;

	PluginPermissionLoadResult(PluginPermissionLoadStatus status, Map<String, PluginPermission> grantedPermissions)
	{
		this.status = status;
		this.grantedPermissions = Collections.unmodifiableMap(grantedPermissions);
	}

	public boolean isAccepted()
	{
		return status == PluginPermissionLoadStatus.ACCEPTED;
	}

	public PluginPermissionLoadStatus getStatus()
	{
		return status;
	}

	public Map<String, PluginPermission> getGrantedPermissions()
	{
		return grantedPermissions;
	}
}
