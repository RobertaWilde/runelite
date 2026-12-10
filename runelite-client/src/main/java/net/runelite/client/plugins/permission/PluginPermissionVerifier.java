package net.runelite.client.plugins.permission;

import java.util.Map;

@FunctionalInterface
public interface PluginPermissionVerifier
{
	/**
	 * Returns the permissions that the host trusts for the plugin.
	 * <p>
	 * Implementations perform manifest or signature validation. Returning a reduced map drops forged
	 * declarations, while throwing causes the load result to be rejected.
	 */
	Map<String, PluginPermission> verify(String pluginId, Map<String, PluginPermission> requestedPermissions);
}
