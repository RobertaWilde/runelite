package net.runelite.client.plugins.xpsource;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup("xpsource")
public interface XpSourceConfig extends Config
{
	@ConfigItem(
		keyName = "showBreakdown",
		name = "Show breakdown in chat",
		description = "Print the itemized source, type, value and application order after every experience drop.",
		position = 1
	)
	default boolean showBreakdown()
	{
		return true;
	}

	@ConfigItem(
		keyName = "xpCap",
		name = "Experience cap",
		description = "Maximum experience per drop, applied before rounding. Set to 0 to disable the cap.",
		position = 2
	)
	default int xpCap()
	{
		return 200_000_000;
	}
}
