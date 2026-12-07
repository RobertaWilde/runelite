package net.runelite.client.plugins.xpsource;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import com.google.inject.Provides;
import net.runelite.api.ChatMessageType;
import net.runelite.api.GameState;
import net.runelite.api.Skill;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.StatChanged;
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

@PluginDescriptor(
	name = "Experience Source",
	description = "Merges and itemizes experience sources (additive vs multiplicative groups, cap, rounding) with a full breakdown",
	tags = {"experience", "xp", "bonus", "double", "breakdown", "calculation"},
	enabledByDefault = false
)
public class XpSourcePlugin extends Plugin
{
	private static final double ROUNDING_EPSILON = 1e-9;

	@Inject
	private XpSourceConfig config;

	@Inject
	private ChatMessageManager chatMessageManager;

	private final List<XpSource> pendingSources = new ArrayList<>();
	private final Map<Skill, Integer> xpSnapshots = new EnumMap<>(Skill.class);

	@Provides
	XpSourceConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(XpSourceConfig.class);
	}

	@Override
	protected void startUp()
	{
		pendingSources.clear();
		xpSnapshots.clear();
	}

	@Override
	protected void shutDown()
	{
		pendingSources.clear();
		xpSnapshots.clear();
	}

	/**
	 * Registers a source applied to the next experience drop. Duplicate ids are handled by
	 * the settlement engine (ignored with a warning).
	 */
	public void registerSource(XpSource source)
	{
		pendingSources.add(source);
	}

	public void registerSource(String sourceId, String name, XpSourceType type, double value)
	{
		registerSource(new XpSource(sourceId, name, type, value));
	}

	/**
	 * Removes a pending source by id.
	 */
	public void removeSource(String sourceId)
	{
		pendingSources.removeIf(source -> source.getSourceId().equals(sourceId));
	}

	/**
	 * Clears every pending source.
	 */
	public void clearSources()
	{
		pendingSources.clear();
	}

	/**
	 * Creates a settlement configured with the configured cap; {@code 0} disables clamping.
	 */
	public XpSettlement newSettlement()
	{
		int configuredCap = config.xpCap();
		return new XpSettlement(configuredCap > 0 ? configuredCap : XpSettlement.NO_CAP);
	}

	/**
	 * Runs the full merge for a base drop and the currently registered pending sources.
	 * The pending sources are cleared afterwards.
	 */
	public XpSettlementResult settle(Skill skill, int baseXp)
	{
		XpSettlement settlement = newSettlement();
		settlement.setBase(baseXp);
		for (XpSource source : pendingSources)
		{
			settlement.addSource(source);
		}
		settlement.settle();
		pendingSources.clear();

		XpSettlementResult result = settlement.getResult();
		if (config.showBreakdown())
		{
			printBreakdown(skill, result);
		}
		return result;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN || event.getGameState() == GameState.CONNECTION_LOST)
		{
			xpSnapshots.clear();
		}
	}

	@Subscribe
	public void onStatChanged(StatChanged statChanged)
	{
		if (pendingSources.isEmpty())
		{
			xpSnapshots.put(statChanged.getSkill(), statChanged.getXp());
			return;
		}

		Skill skill = statChanged.getSkill();
		Integer previous = xpSnapshots.get(skill);
		xpSnapshots.put(skill, statChanged.getXp());
		if (previous == null)
		{
			// First observation of the skill: there is no previous value to diff against,
			// so keep the pending sources for the next experience drop.
			return;
		}

		int gained = statChanged.getXp() - previous;
		if (gained > 0)
		{
			settle(skill, gained);
		}
	}

	private void printBreakdown(Skill skill, XpSettlementResult result)
	{
		ChatMessageBuilder message = new ChatMessageBuilder();
		message.append(ChatColorType.HIGHLIGHT)
			.append(skill.getName())
			.append(" experience breakdown: total ")
			.append(Long.toString(result.getXp()))
			.append(ChatColorType.NORMAL);

		for (XpBreakdownEntry entry : result.getBreakdown())
		{
			message.append("\n").append(formatEntry(entry));
		}

		for (String warning : result.getWarnings())
		{
			message.append("\n").append("[warn] ").append(warning);
		}

		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.GAMEMESSAGE)
			.runeLiteFormattedMessage(message.build())
			.build());
	}

	private static String formatEntry(XpBreakdownEntry entry)
	{
		return "#" + entry.getApplicationOrder()
			+ " " + entry.getName()
			+ " [" + entry.getType()
			+ "] value=" + formatValue(entry)
			+ " running=" + formatRunning(entry.getAfter());
	}

	private static String formatValue(XpBreakdownEntry entry)
	{
		if (entry.getType() == XpSourceType.MULTIPLICATIVE)
		{
			return "x" + trim(entry.getValue());
		}
		return trim(entry.getValue());
	}

	private static String formatRunning(double value)
	{
		if (Double.isInfinite(value))
		{
			return "uncapped";
		}
		return trim(value);
	}

	private static String trim(double value)
	{
		if (Math.abs(value - Math.rint(value)) < ROUNDING_EPSILON)
		{
			return Long.toString(Math.round(value));
		}
		return Double.toString(value);
	}
}
