package com.liam.rankladder;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.HierarchyEvent;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/**
 * The rank ladder: pick a hiscore board and activity, then watch the
 * players directly above and below you, with your row pinned mid-rail.
 * Rows slide to their new slots when ranks change, and your row pulses
 * green when you pass someone. Polling only runs while the panel shows.
 */
@Singleton
public class RankLadderPanel extends PluginPanel
{
	private static final Color ACCENT = new Color(120, 200, 255);
	private static final Color BETTER = new Color(236, 236, 236);
	private static final Color WORSE = new Color(188, 188, 188);
	private static final Color RANK_NUM = new Color(152, 152, 152);
	private static final Color SUBTEXT = new Color(155, 165, 175);
	private static final Color TIE = new Color(255, 200, 80);
	private static final Color RAIL = new Color(60, 63, 66);

	// ranks and usernames (the parts read constantly) use a crisp sans;
	// everything else keeps the classic pixel font at its native size,
	// drawn without text antialiasing so it stays sharp
	private static final Font FONT_BIG = new Font(Font.SANS_SERIF, Font.BOLD, 28);
	private static final Font FONT_NAME = new Font(Font.SANS_SERIF, Font.PLAIN, 13);
	private static final Font FONT_NAME_BOLD = new Font(Font.SANS_SERIF, Font.BOLD, 13);
	private static final Font FONT_RANK = new Font(Font.SANS_SERIF, Font.PLAIN, 11);
	private static final Font FONT_PIXEL = FontManager.getRunescapeSmallFont();
	private static final Color GOOD = new Color(0, 220, 90);
	private static final Color SOFT_RED = new Color(255, 128, 116);
	private static final Color AMBER = new Color(255, 195, 130);

	private final RankLadderState state;
	private final RankLadderConfig config;
	private final ConfigManager configManager;
	private final RankLadderPoller poller;

	private final JComboBox<RankLadderClient.HiscoreMode> modeCombo =
		new JComboBox<>(RankLadderClient.HiscoreMode.values());
	private final JComboBox<String> activityCombo = new JComboBox<>();
	private final LadderView ladderView = new LadderView();
	private final JLabel errorLabel = new JLabel("", SwingConstants.CENTER);
	private final JLabel rankBig = new JLabel("-", SwingConstants.CENTER);
	private final JLabel sessionLabel = new JLabel("your rank", SwingConstants.CENTER);
	private final JLabel scoreLabel = value();
	private final JLabel gapLabel = value();
	private final JLabel paceLabel = value();
	private final JLabel etaLabel = value();
	private final JLabel rankOneLabel = value();
	private final JLabel trendLabel = value();
	private final JLabel updatedLabel = value();

	private boolean updatingCombos;

	@Inject
	private RankLadderPanel(RankLadderState state, RankLadderConfig config,
		ConfigManager configManager, RankLadderPoller poller)
	{
		super(false);
		this.state = state;
		this.config = config;
		this.configManager = configManager;
		this.poller = poller;
		poller.setRefreshCallback(this::refresh);

		// drive polling off Swing visibility directly: showing = poll,
		// hidden = stop (onActivate alone proved unreliable in the field)
		addHierarchyListener(e ->
		{
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0)
			{
				if (isShowing())
				{
					startPolling();
				}
				else
				{
					stopPolling();
				}
			}
		});

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel content = new JPanel();
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

		JLabel title = new JLabel("Noot's Rank Ladder", SwingConstants.CENTER);
		title.setFont(title.getFont().deriveFont(Font.BOLD, 15f));
		title.setForeground(ACCENT);
		JPanel titleWrap = new JPanel(new BorderLayout());
		titleWrap.setBackground(ColorScheme.DARK_GRAY_COLOR);
		titleWrap.add(title, BorderLayout.CENTER);
		titleWrap.setAlignmentX(LEFT_ALIGNMENT);
		titleWrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		content.add(titleWrap);
		content.add(Box.createVerticalStrut(8));

		// selectors + manual refresh
		styleCombo(modeCombo);
		styleCombo(activityCombo);
		activityCombo.setMaximumRowCount(18);
		activityCombo.setRenderer(new PlaceholderRenderer());
		restoreSelection();
		JPanel selectors = new JPanel(new GridLayout(3, 1, 0, 4));
		selectors.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		selectors.add(modeCombo);
		selectors.add(activityCombo);
		JButton refreshButton = new JButton("Refresh now");
		refreshButton.setFocusPainted(false);
		refreshButton.addActionListener(e -> poller.pollNow());
		selectors.add(refreshButton);
		content.add(card(selectors));
		content.add(Box.createVerticalStrut(8));

		modeCombo.addActionListener(e -> selectionChanged());
		activityCombo.addActionListener(e -> selectionChanged());

		// the ladder itself
		ladderView.setAlignmentX(LEFT_ALIGNMENT);
		content.add(card(ladderView));
		errorLabel.setForeground(AMBER);
		errorLabel.setFont(errorLabel.getFont().deriveFont(Font.PLAIN, 11f));
		JPanel errorWrap = new JPanel(new BorderLayout());
		errorWrap.setBackground(ColorScheme.DARK_GRAY_COLOR);
		errorWrap.add(errorLabel, BorderLayout.CENTER);
		errorWrap.setAlignmentX(LEFT_ALIGNMENT);
		errorWrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
		content.add(errorWrap);
		content.add(Box.createVerticalStrut(8));

		// stats
		rankBig.setFont(FONT_BIG);
		rankBig.setForeground(Color.WHITE);
		sessionLabel.setFont(sessionLabel.getFont().deriveFont(Font.PLAIN, 11f));
		sessionLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		JPanel stats = new JPanel();
		stats.setLayout(new BoxLayout(stats, BoxLayout.Y_AXIS));
		stats.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		rankBig.setAlignmentX(CENTER_ALIGNMENT);
		sessionLabel.setAlignmentX(CENTER_ALIGNMENT);
		stats.add(rankBig);
		stats.add(sessionLabel);
		stats.add(Box.createVerticalStrut(6));
		stats.add(statRow("Score", scoreLabel));
		stats.add(statRow("To next rank", gapLabel));
		stats.add(statRow("Pace", paceLabel));
		stats.add(statRow("Rank trend", trendLabel));
		stats.add(statRow("Next rank ETA", etaLabel));
		stats.add(statRow("Rank 1", rankOneLabel));
		stats.add(statRow("Updated", updatedLabel));
		content.add(card(stats));

		// the ladder outgrows the sidebar at higher depths; never clip
		// vertically, and track the viewport width so nothing clips
		// horizontally when the scrollbar appears
		ScrollableWrapper wrapper = new ScrollableWrapper();
		wrapper.setLayout(new BorderLayout());
		wrapper.setBackground(ColorScheme.DARK_GRAY_COLOR);
		wrapper.add(content, BorderLayout.NORTH);
		JScrollPane scroll = new JScrollPane(wrapper,
			ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
			ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.setBorder(null);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		add(scroll, BorderLayout.CENTER);
	}

	/**
	 * A plain panel that reflows to the scroll pane's width instead of
	 * insisting on its preferred width (which clips the right edge).
	 */
	private static class ScrollableWrapper extends JPanel implements Scrollable
	{
		@Override
		public Dimension getPreferredScrollableViewportSize()
		{
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction)
		{
			return 16;
		}

		@Override
		public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction)
		{
			return 64;
		}

		@Override
		public boolean getScrollableTracksViewportWidth()
		{
			return true;
		}

		@Override
		public boolean getScrollableTracksViewportHeight()
		{
			return false;
		}
	}

	private static void styleCombo(JComboBox<?> combo)
	{
		combo.setBackground(ColorScheme.DARK_GRAY_COLOR);
		combo.setForeground(Color.WHITE);
		combo.setFocusable(false);
	}

	/**
	 * Shows a hint in the activity box until something is chosen.
	 */
	private static class PlaceholderRenderer extends DefaultListCellRenderer
	{
		@Override
		public Component getListCellRendererComponent(JList<?> list, Object value, int index,
			boolean isSelected, boolean cellHasFocus)
		{
			super.getListCellRendererComponent(list,
				value == null ? "Choose a boss or activity" : value, index, isSelected, cellHasFocus);
			if (value == null)
			{
				setForeground(Color.GRAY);
				setFont(getFont().deriveFont(Font.ITALIC));
			}
			return this;
		}
	}

	private void restoreSelection()
	{
		String savedMode = configManager.getConfiguration(RankLadderConfig.GROUP, "selectedMode");
		if (savedMode != null)
		{
			try
			{
				RankLadderClient.HiscoreMode mode = RankLadderClient.HiscoreMode.valueOf(savedMode);
				modeCombo.setSelectedItem(mode);
				state.setSelectedMode(mode);
			}
			catch (IllegalArgumentException ignored)
			{
			}
		}
		String savedActivity = configManager.getConfiguration(RankLadderConfig.GROUP, "selectedActivity");
		if (savedActivity != null && !savedActivity.isEmpty())
		{
			activityCombo.addItem(savedActivity);
			activityCombo.setSelectedItem(savedActivity);
			state.setSelectedActivity(savedActivity);
		}
		else
		{
			activityCombo.setSelectedIndex(-1);
		}
	}

	private void selectionChanged()
	{
		if (updatingCombos)
		{
			return;
		}
		RankLadderClient.HiscoreMode mode = (RankLadderClient.HiscoreMode) modeCombo.getSelectedItem();
		String activity = (String) activityCombo.getSelectedItem();
		boolean modeChanged = mode != null && mode != state.getSelectedMode();
		boolean activityChanged = activity != null && !activity.equals(state.getSelectedActivity());
		if (!modeChanged && !activityChanged)
		{
			// re-picking the same entry must not wipe the session
			return;
		}
		if (modeChanged)
		{
			state.setSelectedMode(mode);
			configManager.setConfiguration(RankLadderConfig.GROUP, "selectedMode", mode.name());
		}
		if (activityChanged)
		{
			state.setSelectedActivity(activity);
			configManager.setConfiguration(RankLadderConfig.GROUP, "selectedActivity", activity);
		}
		state.setLadder(new ArrayList<>());
		state.setYourRank(0);
		state.setSessionStartRank(0);
		ladderView.reset();
		poller.pollNow();
	}

	private static JLabel value()
	{
		JLabel l = new JLabel("-", SwingConstants.RIGHT);
		l.setForeground(Color.WHITE);
		return l;
	}

	private JPanel statRow(String name, JLabel valueLabel)
	{
		JPanel row = new JPanel(new BorderLayout());
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		JLabel key = new JLabel(name);
		key.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		row.add(key, BorderLayout.WEST);
		row.add(valueLabel, BorderLayout.EAST);
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
		row.setAlignmentX(CENTER_ALIGNMENT);
		return row;
	}

	private static JPanel card(Component inner)
	{
		JPanel card = new JPanel(new BorderLayout());
		card.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		card.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		card.add(inner, BorderLayout.CENTER);
		card.setAlignmentX(LEFT_ALIGNMENT);
		return card;
	}

	void startPolling()
	{
		poller.start();
	}

	void stopPolling()
	{
		poller.stop();
		ladderView.stopAnim();
	}

	public void refresh()
	{
		if (!SwingUtilities.isEventDispatchThread())
		{
			SwingUtilities.invokeLater(this::refresh);
			return;
		}

		refreshActivityCombo();

		String error = state.getError();
		errorLabel.setText(error == null ? "" : "<html><center>" + error + "</center></html>");
		errorLabel.setToolTipText(error);
		errorLabel.setForeground(state.isErrorFailure() ? SOFT_RED : AMBER);

		int rank = state.getYourRank();
		rankBig.setText(rank > 0 ? "#" + String.format("%,d", rank) : "-");
		int startRank = state.getSessionStartRank();
		if (rank > 0 && startRank > 0 && rank != startRank)
		{
			int climbed = startRank - rank;
			sessionLabel.setText((climbed > 0 ? "+" : "") + climbed + " this session");
			sessionLabel.setForeground(climbed > 0 ? GOOD : SOFT_RED);
		}
		else
		{
			sessionLabel.setText("your rank");
			sessionLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		}

		scoreLabel.setText(state.getYourScore() > 0 ? String.format("%,d", state.getYourScore()) : "-");

		// unit-less numbers: not every activity is a kill count
		long gap = gapToNextRank();
		gapLabel.setText(gap > 0 ? String.format("%,d", gap) : "-");

		double perHour = state.scorePerHour();
		paceLabel.setText(Double.isNaN(perHour) ? "collecting data..." : String.format("%.1f/hr", perHour));
		paceLabel.setForeground(Double.isNaN(perHour) ? ColorScheme.LIGHT_GRAY_COLOR : Color.WHITE);

		etaLabel.setText(gap > 0 && !Double.isNaN(perHour) && perHour > 0
			? "~" + formatHours(gap / perHour) : "-");

		RankLadderState.LadderEntry rankOne = state.getRankOne();
		if (rankOne == null)
		{
			rankOneLabel.setText("-");
		}
		else if (rank == 1)
		{
			rankOneLabel.setText(String.format("%,d, that's you", rankOne.getScore()));
		}
		else
		{
			long rankOneGap = rankOne.getScore() + 1 - state.getYourScore();
			String eta = !Double.isNaN(perHour) && perHour > 0 && rankOneGap > 0
				? " (~" + formatHours(rankOneGap / perHour) + ")" : "";
			rankOneLabel.setText(String.format("%,d%s", rankOne.getScore(), eta));
		}

		double rankPace = state.ranksPerDay();
		trendLabel.setText(Double.isNaN(rankPace) ? "-"
			: String.format("%+.1f ranks/day", rankPace));
		trendLabel.setForeground(Double.isNaN(rankPace) || rankPace == 0 ? Color.WHITE
			: rankPace > 0 ? GOOD : SOFT_RED);

		updatedLabel.setText(state.getLastUpdatedMs() > 0
			? new SimpleDateFormat("HH:mm:ss").format(new Date(state.getLastUpdatedMs())) : "-");

		ladderView.setData(state.getLadder(), rank);
	}

	private void refreshActivityCombo()
	{
		if (activityCombo.isPopupVisible())
		{
			// never rebuild the list under the user's open dropdown; the
			// next refresh reconciles it
			return;
		}
		List<String> names = state.getActivityNames();
		if (names.isEmpty())
		{
			return;
		}
		if (activityCombo.getItemCount() == names.size())
		{
			boolean same = true;
			for (int i = 0; i < names.size(); i++)
			{
				if (!Objects.equals(activityCombo.getItemAt(i), names.get(i)))
				{
					same = false;
					break;
				}
			}
			if (same)
			{
				return;
			}
		}
		updatingCombos = true;
		try
		{
			String selected = state.getSelectedActivity();
			activityCombo.removeAllItems();
			for (String name : names)
			{
				activityCombo.addItem(name);
			}
			if (selected != null && names.contains(selected))
			{
				activityCombo.setSelectedItem(selected);
			}
			else
			{
				activityCombo.setSelectedIndex(-1);
			}
		}
		finally
		{
			updatingCombos = false;
		}
	}

	private long gapToNextRank()
	{
		int rank = state.getYourRank();
		if (rank <= 1)
		{
			return 0;
		}
		for (RankLadderState.LadderEntry entry : state.getLadder())
		{
			if (entry.getRank() == rank - 1)
			{
				return entry.getScore() + 1 - state.getYourScore();
			}
		}
		return 0;
	}

	private static String formatHours(double hours)
	{
		long totalMinutes = Math.max(1, Math.round(hours * 60));
		if (totalMinutes < 60)
		{
			return totalMinutes + "m";
		}
		long h = totalMinutes / 60;
		if (h < 48)
		{
			return h + "h " + (totalMinutes % 60) + "m";
		}
		long days = Math.round(h / 24.0);
		if (days < 365)
		{
			return days + " days";
		}
		return "over a year";
	}

	private static String rowKey(String name)
	{
		return name.toLowerCase(Locale.ROOT);
	}

	/**
	 * The vertical ladder. Two-line rows: name and score, then how far
	 * ahead or behind you that player is. When a new snapshot reorders
	 * the ladder, rows slide to their new slots; passing someone pulses
	 * your row green.
	 */
	private class LadderView extends JPanel
	{
		private static final int ROW_H = 40;
		private static final int RAIL_X = 12;
		private static final int ANIM_MS = 550;
		private static final int FLASH_MS = 1400;

		private List<RankLadderState.LadderEntry> rows = new ArrayList<>();
		private Map<String, Integer> fromSlots = new HashMap<>();
		private long animStartMs;
		private boolean animating;
		private long flashUntilMs;
		private int lastRank;
		private int yourRank;
		private final Timer animTimer = new Timer(15, e -> onAnimTick());

		LadderView()
		{
			setOpaque(true);
			setBackground(ColorScheme.DARKER_GRAY_COLOR);
		}

		void stopAnim()
		{
			animating = false;
			flashUntilMs = 0;
			animTimer.stop();
		}

		void reset()
		{
			rows = new ArrayList<>();
			fromSlots.clear();
			animating = false;
			flashUntilMs = 0;
			lastRank = 0;
			animTimer.stop();
			revalidate();
			repaint();
		}

		void setData(List<RankLadderState.LadderEntry> newRows, int newYourRank)
		{
			if (lastRank > 0 && newYourRank > 0 && newYourRank < lastRank)
			{
				flashUntilMs = System.currentTimeMillis() + FLASH_MS;
			}
			if (newYourRank > 0)
			{
				lastRank = newYourRank;
			}
			yourRank = newYourRank;

			if (!sameOrder(newRows))
			{
				Map<String, Integer> old = new HashMap<>();
				for (int i = 0; i < rows.size(); i++)
				{
					old.put(rowKey(rows.get(i).getName()), i);
				}
				if (!old.isEmpty())
				{
					fromSlots = old;
					animStartMs = System.currentTimeMillis();
					animating = true;
				}
				rows = newRows;
				revalidate();
			}
			else
			{
				rows = newRows;
			}
			if ((animating || flashUntilMs > System.currentTimeMillis()) && !animTimer.isRunning())
			{
				animTimer.start();
			}
			repaint();
		}

		private boolean sameOrder(List<RankLadderState.LadderEntry> newRows)
		{
			if (newRows.size() != rows.size())
			{
				return false;
			}
			for (int i = 0; i < newRows.size(); i++)
			{
				if (!rowKey(newRows.get(i).getName()).equals(rowKey(rows.get(i).getName())))
				{
					return false;
				}
			}
			return true;
		}

		private void onAnimTick()
		{
			long now = System.currentTimeMillis();
			if (animating && now - animStartMs >= ANIM_MS)
			{
				animating = false;
				fromSlots.clear();
			}
			if (!animating && now >= flashUntilMs)
			{
				animTimer.stop();
			}
			repaint();
		}

		@Override
		public Dimension getPreferredSize()
		{
			// width is dictated by the panel; only the height matters
			int count = Math.max(2, rows.size());
			return new Dimension(140, count * ROW_H + 26);
		}

		@Override
		protected void paintComponent(Graphics g0)
		{
			super.paintComponent(g0);
			Graphics2D g = (Graphics2D) g0;
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			// pixel font stays sharp without text AA; sans draws flip it on
			setTextAA(g, false);

			int w = getWidth();
			int top = 20;

			if (rows.isEmpty())
			{
				g.setColor(WORSE);
				g.setFont(FONT_PIXEL);
				g.drawString("Pick a boss or activity above;", 10, 30);
				g.drawString("the ladder loads while this", 10, 46);
				g.drawString("panel is open.", 10, 62);
				return;
			}

			long now = System.currentTimeMillis();
			double progress = animating
				? Math.min(1, (now - animStartMs) / (double) ANIM_MS) : 1;
			double eased = easeInOut(progress);

			// direction hint: up the rail is toward rank 1
			g.setColor(RANK_NUM);
			g.setFont(FONT_PIXEL);
			g.fillPolygon(new int[]{RAIL_X - 4, RAIL_X + 4, RAIL_X}, new int[]{11, 11, 4}, 3);
			g.drawString("rank 1", RAIL_X + 9, 14);

			g.setColor(RAIL);
			g.setStroke(new BasicStroke(2f));
			g.drawLine(RAIL_X, top, RAIL_X, top + rows.size() * ROW_H - ROW_H / 2);

			// the rank column grows with the numbers (#76,194 is wide)
			FontMetrics rankFm = g.getFontMetrics(FONT_RANK);
			int maxRankW = 0;
			for (RankLadderState.LadderEntry row : rows)
			{
				maxRankW = Math.max(maxRankW,
					rankFm.stringWidth("#" + String.format("%,d", row.getRank())));
			}
			int nameX = RAIL_X + 12 + maxRankW + 7;

			for (int i = 0; i < rows.size(); i++)
			{
				RankLadderState.LadderEntry row = rows.get(i);
				Integer from = fromSlots.get(rowKey(row.getName()));
				double slot = from == null ? i : from + (i - from) * eased;
				float alpha = from == null && animating ? (float) eased : 1f;
				int y = top + (int) Math.round(slot * ROW_H);

				Composite saved = g.getComposite();
				if (alpha < 1f)
				{
					g.setComposite(AlphaComposite.SrcOver.derive(alpha));
				}
				paintRow(g, row, w, y, now, nameX);
				g.setComposite(saved);
			}
		}

		private void paintRow(Graphics2D g, RankLadderState.LadderEntry row, int w, int y, long now, int nameX)
		{
			int cy = y + 15;
			if (row.isYou())
			{
				int glow = 26;
				if (now < flashUntilMs)
				{
					// green pulse right after passing someone
					double remaining = (flashUntilMs - now) / (double) FLASH_MS;
					g.setColor(new Color(GOOD.getRed(), GOOD.getGreen(), GOOD.getBlue(),
						(int) (90 * remaining)));
					g.fillRoundRect(2, y - 2, w - 4, ROW_H - 4, 10, 10);
				}
				g.setColor(new Color(ACCENT.getRed(), ACCENT.getGreen(), ACCENT.getBlue(), glow));
				g.fillRoundRect(2, y - 2, w - 4, ROW_H - 4, 10, 10);
				g.setColor(ACCENT);
				g.drawRoundRect(2, y - 2, w - 4, ROW_H - 4, 10, 10);
				g.fillOval(RAIL_X - 5, cy - 5, 10, 10);
			}
			else
			{
				g.setColor(RAIL);
				g.fillOval(RAIL_X - 3, cy - 3, 6, 6);
				g.setColor(new Color(255, 255, 255, 10));
				g.drawLine(RAIL_X + 12, y + ROW_H - 4, w - 4, y + ROW_H - 4);
			}

			// rank and name: the important bits, crisp sans with AA
			setTextAA(g, true);
			g.setFont(FONT_RANK);
			g.setColor(row.isYou() ? ACCENT : RANK_NUM);
			g.drawString("#" + String.format("%,d", row.getRank()), RAIL_X + 12, cy + 4);

			String score = String.format("%,d", row.getScore());
			int scoreW = g.getFontMetrics(FONT_PIXEL).stringWidth(score);

			g.setFont(row.isYou() ? FONT_NAME_BOLD : FONT_NAME);
			g.setColor(row.isYou() ? Color.WHITE : (row.getRank() < yourRank ? BETTER : WORSE));
			String name = clip(row.getName(), g.getFontMetrics(), w - nameX - scoreW - 10);
			g.drawString(name, nameX, cy + 4);

			// score and subtext: classic pixel font, sharp without AA
			setTextAA(g, false);
			g.setFont(FONT_PIXEL);
			g.drawString(score, w - scoreW - 4, cy + 4);

			// second line: this player's distance from you
			if (!row.isYou() && yourRank > 0)
			{
				long diff = row.getScore() - state.getYourScore();
				String sub;
				Color subColor = SUBTEXT;
				if (diff == 0)
				{
					sub = "tied with you";
					subColor = TIE;
				}
				else if (diff > 0)
				{
					sub = String.format("%,d ahead", diff);
				}
				else
				{
					sub = String.format("%,d behind", -diff);
				}
				g.setColor(subColor);
				g.drawString(sub, nameX, cy + 18);
			}
		}

		private void setTextAA(Graphics2D g, boolean on)
		{
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
				on ? RenderingHints.VALUE_TEXT_ANTIALIAS_ON : RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		}

		private double easeInOut(double t)
		{
			return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
		}

		private String clip(String text, FontMetrics fm, int maxWidth)
		{
			if (fm.stringWidth(text) <= maxWidth)
			{
				return text;
			}
			String clipped = text;
			while (clipped.length() > 1 && fm.stringWidth(clipped + "..") > maxWidth)
			{
				clipped = clipped.substring(0, clipped.length() - 1);
			}
			return clipped + "..";
		}
	}
}
