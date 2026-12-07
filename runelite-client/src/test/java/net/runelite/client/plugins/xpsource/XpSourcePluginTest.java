package net.runelite.client.plugins.xpsource;

import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import javax.inject.Inject;
import net.runelite.api.Skill;
import net.runelite.api.events.StatChanged;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.MockitoJUnitRunner;

@RunWith(MockitoJUnitRunner.class)
public class XpSourcePluginTest
{
	@Inject
	private XpSourcePlugin plugin;

	@Mock
	@Bind
	private XpSourceConfig config;

	@Mock
	@Bind
	private ChatMessageManager chatMessageManager;

	@Before
	public void before()
	{
		Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
		when(config.xpCap()).thenReturn(200_000_000);
		when(config.showBreakdown()).thenReturn(true);
	}

	@Test
	public void testSettleAppliesAllGroupsAndEmitsBreakdown()
	{
		plugin.registerSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 25));
		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0));
		plugin.registerSource(new XpSource("bonus_item", "Bonus item", XpSourceType.MULTIPLICATIVE, 1.5));

		XpSettlementResult result = plugin.settle(Skill.ATTACK, 100);

		// (100 + 25) * 2 * 1.5 = 375
		assertEquals(375, result.getXp());

		ArgumentCaptor<QueuedMessage> captor = ArgumentCaptor.forClass(QueuedMessage.class);
		verify(chatMessageManager).queue(captor.capture());
		String message = captor.getValue().getRuneLiteFormattedMessage();
		assertTrue(message.contains("Attack experience breakdown: total 375"));
		assertTrue(message.contains("Team bonus"));
		assertTrue(message.contains("MULTIPLICATIVE"));
		assertTrue(message.contains("value=x2"));
		assertTrue(message.contains("Experience cap"));
		assertTrue(message.contains("Final rounding"));
	}

	@Test
	public void testDuplicateSourceRegisteredTwiceOnlyAppliesOnce()
	{
		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0));
		plugin.registerSource(new XpSource("double_xp", "Double XP duplicate", XpSourceType.MULTIPLICATIVE, 2.0));

		XpSettlementResult result = plugin.settle(Skill.MAGIC, 100);

		assertEquals(200, result.getXp());
		assertEquals(1, result.getWarnings().size());
		assertTrue(result.getWarnings().get(0).contains("double_xp"));

		// pending sources are consumed by the settlement
		XpSettlementResult next = plugin.settle(Skill.MAGIC, 100);
		assertEquals(100, next.getXp());
	}

	@Test
	public void testCapFromConfigClampsAndWarns()
	{
		when(config.xpCap()).thenReturn(300);
		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 4.0));

		XpSettlementResult result = plugin.settle(Skill.STRENGTH, 100);

		assertEquals(300, result.getXp());
		assertTrue(result.isCapped());
		assertEquals(1, result.getWarnings().size());
	}

	@Test
	public void testZeroCapDisablesClamping()
	{
		when(config.xpCap()).thenReturn(0);
		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 4.0));

		XpSettlementResult result = plugin.settle(Skill.STRENGTH, 100);

		assertEquals(400, result.getXp());
		assertFalse(result.isCapped());
	}

	@Test
	public void testZeroMultiplierSettlesToZeroWithWarning()
	{
		plugin.registerSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 20));
		plugin.registerSource(new XpSource("void_buff", "Void buff", XpSourceType.MULTIPLICATIVE, 0.0));

		XpSettlementResult result = plugin.settle(Skill.DEFENCE, 100);

		assertEquals(0, result.getXp());
		assertEquals(1, result.getWarnings().size());
		assertTrue(result.getWarnings().get(0).contains("void_buff"));
	}

	@Test
	public void testBreakdownSuppressedWhenDisabled()
	{
		when(config.showBreakdown()).thenReturn(false);
		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0));

		XpSettlementResult result = plugin.settle(Skill.HITPOINTS, 50);

		assertEquals(100, result.getXp());
		verify(chatMessageManager, never()).queue(org.mockito.ArgumentMatchers.any());
	}

	@Test
	public void testStatChangedDiffsAgainstPreviousSnapshot()
	{
		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0));

		plugin.onStatChanged(new StatChanged(Skill.ATTACK, 1000, 10, 10));
		// first snapshot establishes the baseline and must not settle
		verify(chatMessageManager, never()).queue(org.mockito.ArgumentMatchers.any());

		plugin.onStatChanged(new StatChanged(Skill.ATTACK, 1100, 10, 10));

		ArgumentCaptor<QueuedMessage> captor = ArgumentCaptor.forClass(QueuedMessage.class);
		verify(chatMessageManager).queue(captor.capture());
		assertTrue(captor.getValue().getRuneLiteFormattedMessage().contains("total 200"));
	}

	@Test
	public void testRemoveAndClearPendingSources()
	{
		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0));
		plugin.registerSource(new XpSource("team", "Team bonus", XpSourceType.ADDITIVE, 10));
		plugin.removeSource("double_xp");

		XpSettlementResult result = plugin.settle(Skill.RANGED, 100);
		assertEquals(110, result.getXp());

		plugin.registerSource(new XpSource("double_xp", "Double XP", XpSourceType.MULTIPLICATIVE, 2.0));
		plugin.clearSources();
		assertEquals(100, plugin.settle(Skill.RANGED, 100).getXp());
	}
}
