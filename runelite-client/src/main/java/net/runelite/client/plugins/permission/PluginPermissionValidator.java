package net.runelite.client.plugins.permission;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import javax.inject.Inject;
import javax.inject.Singleton;

@Singleton
public final class PluginPermissionValidator
{
	/** Maximum number of concurrently registered plugins. */
	public static final int MAX_PLUGINS = 4096;
	/** Maximum number of resources stored for one plugin. */
	public static final int MAX_PERMISSIONS_PER_PLUGIN = 256;
	/** Maximum identifier length accepted by the validator. */
	public static final int MAX_ID_LENGTH = 256;
	/** Maximum resource name length accepted by the validator. */
	public static final int MAX_RESOURCE_LENGTH = 256;

	private static final PluginPermissionVerifier DENY_ALL = (pluginId, requestedPermissions) -> Collections.emptyMap();

	private final ConcurrentHashMap<String, Registration> registrations = new ConcurrentHashMap<>();
	private final ReentrantLock lifecycleLock = new ReentrantLock();
	private final PluginPermissionVerifier verifier;

	/** Creates a validator that rejects every non-empty declaration unless Guice supplies a binding. */
	@Inject
	public PluginPermissionValidator()
	{
		this(DENY_ALL);
	}

	/** Creates a validator backed by the host's trusted manifest/signature verifier. */
	public PluginPermissionValidator(PluginPermissionVerifier verifier)
	{
		this.verifier = verifier == null ? DENY_ALL : verifier;
	}

	/**
	 * Registers one plugin in the loading stage. Invalid or untrusted input returns a failed result
	 * and never registers a partial permission table.
	 */
	public PluginPermissionLoadResult load(String pluginId, Map<String, PluginPermission> declaredPermissions)
	{
		if (!isValidIdentifier(pluginId, MAX_ID_LENGTH))
		{
			return reject(PluginPermissionLoadStatus.INVALID_ARGUMENT);
		}

		Map<String, PluginPermission> requestedPermissions;
		try
		{
			requestedPermissions = copyDeclaredPermissions(declaredPermissions);
		}
		catch (RuntimeException ex)
		{
			return reject(PluginPermissionLoadStatus.INVALID_ARGUMENT);
		}

		Map<String, PluginPermission> verifiedPermissions;
		try
		{
			Map<String, PluginPermission> verifierResult = verifier.verify(pluginId, requestedPermissions);
			verifiedPermissions = sanitizeVerifiedPermissions(verifierResult);
		}
		catch (RuntimeException ex)
		{
			return reject(PluginPermissionLoadStatus.UNTRUSTED_DECLARATION);
		}

		lifecycleLock.lock();
		try
		{
			if (registrations.containsKey(pluginId))
			{
				return reject(PluginPermissionLoadStatus.DUPLICATE_PLUGIN);
			}

			if (registrations.size() >= MAX_PLUGINS)
			{
				return reject(PluginPermissionLoadStatus.TOO_MANY_PLUGINS);
			}

			if (verifiedPermissions.size() > MAX_PERMISSIONS_PER_PLUGIN)
			{
				return reject(PluginPermissionLoadStatus.TOO_MANY_PERMISSIONS);
			}

			registrations.put(pluginId, new Registration(Collections.unmodifiableMap(verifiedPermissions)));
			return new PluginPermissionLoadResult(PluginPermissionLoadStatus.ACCEPTED, verifiedPermissions);
		}
		finally
		{
			lifecycleLock.unlock();
		}
	}

	/** Moves a loaded plugin to the running stage. Unloaded or unknown plugins fail closed. */
	public boolean markRunning(String pluginId)
	{
		if (!isValidIdentifier(pluginId, MAX_ID_LENGTH))
		{
			return false;
		}

		lifecycleLock.lock();
		try
		{
			Registration registration = registrations.get(pluginId);
			if (registration == null || registration.stage == PluginLifecycleStage.UNLOADED)
			{
				return false;
			}

			registration.stage = PluginLifecycleStage.RUNNING;
			return true;
		}
		finally
		{
			lifecycleLock.unlock();
		}
	}

	/** Removes a plugin and makes all current or delayed callbacks fail closed. */
	public boolean unload(String pluginId)
	{
		if (!isValidIdentifier(pluginId, MAX_ID_LENGTH))
		{
			return false;
		}

		lifecycleLock.lock();
		try
		{
			Registration registration = registrations.get(pluginId);
			if (registration == null)
			{
				return false;
			}

			registration.stage = PluginLifecycleStage.UNLOADED;
			registrations.remove(pluginId, registration);
			return true;
		}
		finally
		{
			lifecycleLock.unlock();
		}
	}

	/** Returns the current lifecycle stage, treating invalid or missing plugins as unloaded. */
	public PluginLifecycleStage getStage(String pluginId)
	{
		if (!isValidIdentifier(pluginId, MAX_ID_LENGTH))
		{
			return PluginLifecycleStage.UNLOADED;
		}

		Registration registration = registrations.get(pluginId);
		return registration == null ? PluginLifecycleStage.UNLOADED : registration.stage;
	}

	/** O(1) hot-path check used by host resource access points. */
	public boolean isAllowed(String pluginId, String resource, PluginPermission required)
	{
		if (pluginId == null || resource == null || required == null
			|| pluginId.isEmpty() || resource.isEmpty()
			|| pluginId.length() > MAX_ID_LENGTH || resource.length() > MAX_RESOURCE_LENGTH)
		{
			return false;
		}

		Registration registration = registrations.get(pluginId);
		if (registration == null || registration.stage != PluginLifecycleStage.RUNNING)
		{
			return false;
		}

		PluginPermission granted = registration.permissions.get(resource);
		if (granted == null || granted == PluginPermission.DENIED || required == PluginPermission.DENIED)
		{
			return false;
		}

		return granted == required || granted == PluginPermission.READ_WRITE && required == PluginPermission.READ_ONLY;
	}

	/** Performs the same check as {@link #isAllowed} and returns an observable denial reason. */
	public PluginPermissionDecision decide(String pluginId, String resource, PluginPermission required)
	{
		if (!isValidIdentifier(pluginId, MAX_ID_LENGTH) || !isValidIdentifier(resource, MAX_RESOURCE_LENGTH) || required == null)
		{
			return PluginPermissionDecision.denied(PluginPermissionDenialReason.INVALID_ARGUMENT);
		}

		Registration registration = registrations.get(pluginId);
		if (registration == null)
		{
			return PluginPermissionDecision.denied(PluginPermissionDenialReason.UNKNOWN_PLUGIN);
		}

		if (registration.stage == PluginLifecycleStage.LOADING)
		{
			return PluginPermissionDecision.denied(PluginPermissionDenialReason.PLUGIN_LOADING);
		}

		if (registration.stage == PluginLifecycleStage.UNLOADED)
		{
			return PluginPermissionDecision.denied(PluginPermissionDenialReason.PLUGIN_UNLOADED);
		}

		PluginPermission granted = registration.permissions.get(resource);
		if (granted == null)
		{
			return PluginPermissionDecision.denied(PluginPermissionDenialReason.UNKNOWN_RESOURCE);
		}

		if (granted == PluginPermission.DENIED || required == PluginPermission.DENIED)
		{
			return PluginPermissionDecision.denied(PluginPermissionDenialReason.DENIED_PERMISSION);
		}

		if (!granted.covers(required))
		{
			return PluginPermissionDecision.denied(PluginPermissionDenialReason.INSUFFICIENT_PERMISSION);
		}

		return PluginPermissionDecision.allowed();
	}

	/** Throws {@link SecurityException} when access is denied, otherwise returns without side effects. */
	public void checkPermission(String pluginId, String resource, PluginPermission required)
	{
		if (!isAllowed(pluginId, resource, required))
		{
			PluginPermissionDecision decision = decide(pluginId, resource, required);
			throw new SecurityException("Plugin permission denied: plugin=" + pluginId
				+ ", resource=" + resource
				+ ", required=" + required
				+ ", reason=" + decision.getReason());
		}
	}

	/** Wraps a callback so permission is checked when the callback executes, not when it is scheduled. */
	public Runnable wrapRunnable(String pluginId, String resource, PluginPermission required, Runnable callback)
	{
		Objects.requireNonNull(callback, "callback");
		return () ->
		{
			checkPermission(pluginId, resource, required);
			callback.run();
		};
	}

	/** Wraps a callback so permission is checked when the callback executes, not when it is scheduled. */
	public <T> Callable<T> wrapCallable(String pluginId, String resource, PluginPermission required, Callable<T> callback)
	{
		Objects.requireNonNull(callback, "callback");
		return () ->
		{
			checkPermission(pluginId, resource, required);
			return callback.call();
		};
	}

	private Map<String, PluginPermission> copyDeclaredPermissions(Map<String, PluginPermission> declaredPermissions)
	{
		if (declaredPermissions == null || declaredPermissions.isEmpty())
		{
			return Collections.emptyMap();
		}

		Map<String, PluginPermission> copied = new LinkedHashMap<>();
		for (Map.Entry<String, PluginPermission> entry : declaredPermissions.entrySet())
		{
			String resource = entry.getKey();
			PluginPermission permission = entry.getValue();
			if (!isValidIdentifier(resource, MAX_RESOURCE_LENGTH) || permission == null)
			{
				throw new IllegalArgumentException("Invalid permission declaration");
			}

			copied.put(resource, permission);
		}

		return Collections.unmodifiableMap(copied);
	}

	private Map<String, PluginPermission> sanitizeVerifiedPermissions(Map<String, PluginPermission> verifiedPermissions)
	{
		if (verifiedPermissions == null || verifiedPermissions.isEmpty())
		{
			return Collections.emptyMap();
		}

		Map<String, PluginPermission> sanitized = new LinkedHashMap<>();
		for (Map.Entry<String, PluginPermission> entry : verifiedPermissions.entrySet())
		{
			String resource = entry.getKey();
			PluginPermission permission = entry.getValue();
			if (!isValidIdentifier(resource, MAX_RESOURCE_LENGTH) || permission == null)
			{
				throw new IllegalArgumentException("Invalid verified permission");
			}

			sanitized.put(resource, permission);
		}

		return sanitized;
	}

	private static boolean isValidIdentifier(String value, int maxLength)
	{
		if (value == null || value.isEmpty() || value.length() > maxLength)
		{
			return false;
		}

		for (int i = 0; i < value.length(); i++)
		{
			if (Character.isISOControl(value.charAt(i)))
		{
				return false;
		}
		}

		return true;
	}

	private static PluginPermissionLoadResult reject(PluginPermissionLoadStatus status)
	{
		return new PluginPermissionLoadResult(status, Collections.emptyMap());
	}

	private static final class Registration
	{
		private volatile PluginLifecycleStage stage = PluginLifecycleStage.LOADING;
		private final Map<String, PluginPermission> permissions;

		private Registration(Map<String, PluginPermission> permissions)
		{
			this.permissions = permissions;
		}
	}
}
