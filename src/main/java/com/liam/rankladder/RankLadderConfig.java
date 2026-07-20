package com.liam.rankladder;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup(RankLadderConfig.GROUP)
public interface RankLadderConfig extends Config
{
	String GROUP = "noots-rank-ladder";

	@ConfigItem(
		keyName = "playerName",
		name = "Player name",
		description = "The name to track on the hiscores (leave blank to use your logged-in character)",
		position = 0
	)
	default String playerName()
	{
		return "";
	}

	@Range(min = 30, max = 600)
	@ConfigItem(
		keyName = "pollSeconds",
		name = "Refresh every (s)",
		description = "How often to refresh the ladder while the panel is open",
		position = 1
	)
	default int pollSeconds()
	{
		return 60;
	}

	@Range(min = 3, max = 12)
	@ConfigItem(
		keyName = "ladderDepth",
		name = "Ladder depth",
		description = "How many players to show above and below you",
		position = 2
	)
	default int ladderDepth()
	{
		return 5;
	}
}
