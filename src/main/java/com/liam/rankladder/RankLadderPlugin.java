package com.liam.rankladder;

import com.google.inject.Provides;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.inject.Inject;
import javax.inject.Provider;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;

/**
 * Live hiscore rank ladder: shows the players ranked just above and below
 * you for a chosen boss or activity, refreshed from the official Jagex
 * hiscores only while the panel is open.
 */
@Slf4j
@PluginDescriptor(
	name = "Noot's Rank Ladder",
	description = "Shows a live hiscores ladder of the players ranked just above and below you for any boss or activity",
	tags = {"hiscores", "rank", "ladder", "leaderboard", "boss", "tracker", "noots"}
)
public class RankLadderPlugin extends Plugin
{
	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private Provider<RankLadderPanel> panelProvider;

	@Inject
	private RankLadderPoller poller;

	private RankLadderPanel panel;
	private NavigationButton navButton;

	@Override
	protected void startUp() throws Exception
	{
		panel = panelProvider.get();
		// the singleton panel outlives disable/re-enable cycles, but the
		// poller clears its callback on shutDown; re-register every start
		poller.setRefreshCallback(panel::refresh);
		navButton = NavigationButton.builder()
			.tooltip("Noot's Rank Ladder")
			.icon(createIcon())
			.priority(8)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
	}

	@Override
	protected void shutDown() throws Exception
	{
		poller.shutDown();
		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}
	}

	private static BufferedImage createIcon()
	{
		BufferedImage icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = icon.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(30, 45, 70));
		g.fillRoundRect(0, 0, 16, 16, 5, 5);
		// a climbing arrow up the ladder
		g.setColor(new Color(120, 200, 255));
		g.fillPolygon(new int[]{8, 12, 10, 10, 6, 6, 4}, new int[]{2, 7, 7, 13, 13, 7, 7}, 7);
		g.dispose();
		return icon;
	}

	@Provides
	RankLadderConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(RankLadderConfig.class);
	}
}
