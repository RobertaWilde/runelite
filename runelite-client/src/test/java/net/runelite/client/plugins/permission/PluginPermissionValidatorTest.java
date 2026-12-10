package net.runelite.client.plugins.permission;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PluginPermissionValidatorTest
{
	private static final String PLUGIN = "test-plugin";
	private static final String ACCOUNT = "game.account";
	private static final String INVENTORY = "game.inventory";
	private static final String UPLOAD = "network.upload";

	@Test
	public void testPermissionsAcrossLifecycleStages()
	{
		PluginPermissionValidator validator = new PluginPermissionValidator((pluginId, requested) -> requested);

		PluginPermissionLoadResult result = validator.load(PLUGIN, permissions(
			ACCOUNT, PluginPermission.READ_ONLY,
			INVENTORY, PluginPermission.READ_WRITE,
			UPLOAD, PluginPermission.DENIED
		));

		assertTrue(result.isAccepted());
		assertEquals(PluginLifecycleStage.LOADING, validator.getStage(PLUGIN));
		assertFalse(validator.isAllowed(PLUGIN, ACCOUNT, PluginPermission.READ_ONLY));
		assertEquals(PluginPermissionDenialReason.PLUGIN_LOADING,
			validator.decide(PLUGIN, ACCOUNT, PluginPermission.READ_ONLY).getReason());

		assertTrue(validator.markRunning(PLUGIN));
		assertEquals(PluginLifecycleStage.RUNNING, validator.getStage(PLUGIN));

		assertTrue(validator.isAllowed(PLUGIN, ACCOUNT, PluginPermission.READ_ONLY));
		assertFalse(validator.isAllowed(PLUGIN, ACCOUNT, PluginPermission.READ_WRITE));
		assertEquals(PluginPermissionDenialReason.INSUFFICIENT_PERMISSION,
			validator.decide(PLUGIN, ACCOUNT, PluginPermission.READ_WRITE).getReason());

		assertTrue(validator.isAllowed(PLUGIN, INVENTORY, PluginPermission.READ_ONLY));
		assertTrue(validator.isAllowed(PLUGIN, INVENTORY, PluginPermission.READ_WRITE));

		assertFalse(validator.isAllowed(PLUGIN, UPLOAD, PluginPermission.READ_ONLY));
		assertFalse(validator.isAllowed(PLUGIN, UPLOAD, PluginPermission.READ_WRITE));
		assertEquals(PluginPermissionDenialReason.DENIED_PERMISSION,
			validator.decide(PLUGIN, UPLOAD, PluginPermission.READ_ONLY).getReason());

		assertFalse(validator.isAllowed(PLUGIN, "game.unknown", PluginPermission.READ_ONLY));
		assertEquals(PluginPermissionDenialReason.UNKNOWN_RESOURCE,
			validator.decide(PLUGIN, "game.unknown", PluginPermission.READ_ONLY).getReason());

		assertTrue(validator.unload(PLUGIN));
		assertEquals(PluginLifecycleStage.UNLOADED, validator.getStage(PLUGIN));
		assertFalse(validator.isAllowed(PLUGIN, INVENTORY, PluginPermission.READ_WRITE));
		assertEquals(PluginPermissionDenialReason.UNKNOWN_PLUGIN,
			validator.decide(PLUGIN, INVENTORY, PluginPermission.READ_WRITE).getReason());
		assertFalse(validator.unload(PLUGIN));
	}

	@Test
	public void testForgedDeclarationsAreReducedOrRejected()
	{
		PluginPermissionValidator reduced = new PluginPermissionValidator((pluginId, requested) ->
			Collections.singletonMap(ACCOUNT, PluginPermission.READ_ONLY));

		PluginPermissionLoadResult result = reduced.load(PLUGIN, permissions(
			ACCOUNT, PluginPermission.READ_WRITE,
			INVENTORY, PluginPermission.READ_WRITE
		));

		assertTrue(result.isAccepted());
		assertEquals(PluginPermission.READ_ONLY, result.getGrantedPermissions().get(ACCOUNT));
		assertNull(result.getGrantedPermissions().get(INVENTORY));
		assertTrue(reduced.markRunning(PLUGIN));
		assertTrue(reduced.isAllowed(PLUGIN, ACCOUNT, PluginPermission.READ_ONLY));
		assertFalse(reduced.isAllowed(PLUGIN, ACCOUNT, PluginPermission.READ_WRITE));
		assertFalse(reduced.isAllowed(PLUGIN, INVENTORY, PluginPermission.READ_ONLY));

		PluginPermissionValidator rejecting = new PluginPermissionValidator((pluginId, requested) ->
		{
			throw new SecurityException("invalid signature");
		});
		PluginPermissionLoadResult rejected = rejecting.load(PLUGIN,
			Collections.singletonMap(ACCOUNT, PluginPermission.READ_WRITE));

		assertFalse(rejected.isAccepted());
		assertEquals(PluginPermissionLoadStatus.UNTRUSTED_DECLARATION, rejected.getStatus());
		assertEquals(PluginLifecycleStage.UNLOADED, rejecting.getStage(PLUGIN));
		assertEquals(PluginPermissionDenialReason.UNKNOWN_PLUGIN,
			rejecting.decide(PLUGIN, ACCOUNT, PluginPermission.READ_WRITE).getReason());
	}

	@Test
	public void testInvalidInputFailsClosed()
	{
		PluginPermissionValidator validator = new PluginPermissionValidator((pluginId, requested) -> requested);

		assertEquals(PluginPermissionLoadStatus.INVALID_ARGUMENT, validator.load(null, Collections.emptyMap()).getStatus());
		assertEquals(PluginPermissionLoadStatus.INVALID_ARGUMENT,
			validator.load(PLUGIN, Collections.singletonMap(null, PluginPermission.READ_ONLY)).getStatus());
		assertEquals(PluginPermissionLoadStatus.INVALID_ARGUMENT,
			validator.load(PLUGIN, Collections.singletonMap(ACCOUNT, null)).getStatus());
		assertEquals(PluginPermissionLoadStatus.INVALID_ARGUMENT,
			validator.load("bad\0plugin", Collections.emptyMap()).getStatus());
		assertEquals(PluginPermissionLoadStatus.INVALID_ARGUMENT,
			validator.load(PLUGIN, Collections.singletonMap("bad\0resource", PluginPermission.READ_ONLY)).getStatus());
		assertFalse(validator.markRunning(PLUGIN));
		assertFalse(validator.unload(PLUGIN));
		assertFalse(validator.isAllowed(null, ACCOUNT, PluginPermission.READ_ONLY));
		assertFalse(validator.isAllowed(PLUGIN, null, PluginPermission.READ_ONLY));
		assertFalse(validator.isAllowed(PLUGIN, ACCOUNT, null));
		assertEquals(PluginPermissionDenialReason.INVALID_ARGUMENT,
			validator.decide(null, ACCOUNT, PluginPermission.READ_ONLY).getReason());
		assertSecurityException(() -> validator.checkPermission(PLUGIN, ACCOUNT, PluginPermission.READ_ONLY));
	}

	@Test
	public void testHardLimitsAndSlotReuse()
	{
		PluginPermissionValidator validator = new PluginPermissionValidator((pluginId, requested) -> requested);
		Map<String, PluginPermission> tooManyPermissions = new HashMap<>();
		for (int i = 0; i <= PluginPermissionValidator.MAX_PERMISSIONS_PER_PLUGIN; i++)
		{
			tooManyPermissions.put("resource." + i, PluginPermission.READ_ONLY);
		}

		PluginPermissionLoadResult tooManyResult = validator.load(PLUGIN, tooManyPermissions);
		assertFalse(tooManyResult.isAccepted());
		assertEquals(PluginPermissionLoadStatus.TOO_MANY_PERMISSIONS, tooManyResult.getStatus());

		for (int i = 0; i < PluginPermissionValidator.MAX_PLUGINS; i++)
		{
			assertTrue(validator.load("plugin." + i, Collections.emptyMap()).isAccepted());
		}

		assertFalse(validator.load("plugin.extra", Collections.emptyMap()).isAccepted());
		assertEquals(PluginPermissionLoadStatus.TOO_MANY_PLUGINS,
			validator.load("plugin.extra", Collections.emptyMap()).getStatus());

		assertTrue(validator.unload("plugin.0"));
		assertTrue(validator.load("plugin.0", Collections.emptyMap()).isAccepted());
	}

	@Test
	public void testConcurrentCallbacksNeverWriteThroughReadOnlyAndSurviveUnload() throws Exception
	{
		PluginPermissionValidator validator = new PluginPermissionValidator((pluginId, requested) -> requested);
		assertTrue(validator.load(PLUGIN, Collections.singletonMap(ACCOUNT, PluginPermission.READ_ONLY)).isAccepted());
		assertTrue(validator.markRunning(PLUGIN));

		int threads = 8;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads - 1);
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(threads - 1);
		AtomicBoolean writeAllowed = new AtomicBoolean(false);

		for (int i = 0; i < threads - 1; i++)
		{
			executor.submit(() ->
			{
				ready.countDown();
				try
				{
					start.await();
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					return;
				}
				for (int j = 0; j < 50_000; j++)
				{
					if (validator.isAllowed(PLUGIN, ACCOUNT, PluginPermission.READ_WRITE))
					{
						writeAllowed.set(true);
					}
				}
				done.countDown();
			});
		}

		ready.await();
		Thread unloader = new Thread(() ->
		{
			start.countDown();
			assertTrue(validator.unload(PLUGIN));
		});
		unloader.start();

		unloader.join(10_000);
		assertFalse(unloader.isAlive());
		assertTrue(done.await(10, TimeUnit.SECONDS));
		executor.shutdownNow();
		assertFalse(writeAllowed.get());
		assertFalse(validator.isAllowed(PLUGIN, ACCOUNT, PluginPermission.READ_ONLY));
	}

	@Test
	public void testWrappedCallbacksRejectAfterUnload()
	{
		PluginPermissionValidator validator = new PluginPermissionValidator((pluginId, requested) -> requested);
		assertTrue(validator.load(PLUGIN, Collections.singletonMap(ACCOUNT, PluginPermission.READ_ONLY)).isAccepted());
		assertTrue(validator.markRunning(PLUGIN));

		AtomicBoolean callbackRan = new AtomicBoolean(false);
		Runnable runnable = validator.wrapRunnable(PLUGIN, ACCOUNT, PluginPermission.READ_ONLY,
			() -> callbackRan.set(true));
		runnable.run();
		assertTrue(callbackRan.get());

		assertTrue(validator.unload(PLUGIN));
		assertSecurityException(runnable::run);

		assertTrue(validator.load(PLUGIN, Collections.singletonMap(ACCOUNT, PluginPermission.READ_ONLY)).isAccepted());
		assertTrue(validator.markRunning(PLUGIN));
		AtomicBoolean callableRan = new AtomicBoolean(false);
		var callable = validator.wrapCallable(PLUGIN, ACCOUNT, PluginPermission.READ_WRITE, () ->
		{
			callableRan.set(true);
			return true;
		});
		assertSecurityException(callable);
		assertFalse(callableRan.get());
	}

	private static void assertSecurityException(Runnable runnable)
	{
		try
		{
			runnable.run();
			fail("Expected SecurityException");
		}
		catch (SecurityException expected)
		{
		}
	}

	private static void assertSecurityException(java.util.concurrent.Callable<?> callable)
	{
		try
		{
			callable.call();
			fail("Expected SecurityException");
		}
		catch (SecurityException expected)
		{
		}
		catch (Exception unexpected)
		{
			throw new AssertionError(unexpected);
		}
	}

	private static Map<String, PluginPermission> permissions(Object... values)
	{
		Map<String, PluginPermission> permissions = new HashMap<>();
		for (int i = 0; i < values.length; i += 2)
		{
			permissions.put((String) values[i], (PluginPermission) values[i + 1]);
		}

		return permissions;
	}
}
