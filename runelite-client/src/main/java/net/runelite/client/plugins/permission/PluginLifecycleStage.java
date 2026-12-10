package net.runelite.client.plugins.permission;

/**
 * Lifecycle state used by the host before allowing a plugin to access resources.
 */
public enum PluginLifecycleStage
{
	/** Loaded and permission-checked, but not yet allowed to access resources. */
	LOADING,
	/** Started and eligible for permission checks. */
	RUNNING,
	/** Stopped or removed; every permission check fails closed. */
	UNLOADED
}
