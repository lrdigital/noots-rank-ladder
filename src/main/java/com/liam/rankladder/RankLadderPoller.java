package com.liam.rankladder;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.client.RuneLite;

/**
 * Refreshes the ladder while the panel is open, on its own single
 * worker thread so slow hiscores responses never block RuneLite's
 * shared executor. Polls run under a generation counter: any stop,
 * restart or selection change bumps the generation, and an in-flight
 * poll whose generation is stale discards its results instead of
 * writing a previous board's data over the new one. History persists
 * per player/mode/activity under .runelite/noots-rank-ladder/ with
 * atomic file replacement.
 */
@Slf4j
@Singleton
public class RankLadderPoller
{
	private static final File DATA_DIR = new File(RuneLite.RUNELITE_DIR, "noots-rank-ladder");

	private final RankLadderClient ladderClient;
	private final RankLadderState state;
	private final RankLadderConfig config;
	private final Client client;
	private final Gson gson;

	private ScheduledExecutorService executor;
	private ScheduledFuture<?> pollFuture;
	private Runnable refreshCallback;
	private String loadedHistoryKey;
	private int generation;

	@Inject
	private RankLadderPoller(RankLadderClient ladderClient, RankLadderState state,
		RankLadderConfig config, Client client, Gson gson)
	{
		this.ladderClient = ladderClient;
		this.state = state;
		this.config = config;
		this.client = client;
		this.gson = gson;
	}

	synchronized void setRefreshCallback(Runnable callback)
	{
		refreshCallback = callback;
	}

	/**
	 * Begin periodic polling if not already running.
	 */
	synchronized void start()
	{
		if (pollFuture != null && !pollFuture.isCancelled())
		{
			return;
		}
		schedule();
	}

	/**
	 * Poll immediately and realign the periodic delay behind it
	 * (refresh button, selection change).
	 */
	synchronized void pollNow()
	{
		schedule();
	}

	synchronized void stop()
	{
		generation++;
		if (pollFuture != null)
		{
			log.debug("rank ladder polling stopped");
			pollFuture.cancel(false);
			pollFuture = null;
		}
	}

	/**
	 * Full teardown for plugin shutDown.
	 */
	synchronized void shutDown()
	{
		stop();
		refreshCallback = null;
		loadedHistoryKey = null;
		if (executor != null)
		{
			executor.shutdownNow();
			executor = null;
		}
	}

	private synchronized void schedule()
	{
		stop();
		if (executor == null || executor.isShutdown())
		{
			executor = Executors.newSingleThreadScheduledExecutor(runnable ->
			{
				Thread thread = new Thread(runnable, "noots-rank-ladder");
				thread.setDaemon(true);
				return thread;
			});
		}
		log.debug("rank ladder polling started (generation {})", generation);
		pollFuture = executor.scheduleWithFixedDelay(this::pollSafely, 0,
			Math.max(30, config.pollSeconds()), TimeUnit.SECONDS);
	}

	private void pollSafely()
	{
		int gen;
		synchronized (this)
		{
			gen = generation;
		}
		String status;
		boolean failure = false;
		try
		{
			status = poll(gen);
		}
		catch (RankLadderClient.PlayerNotFoundException e)
		{
			status = "Player not found on these hiscores";
		}
		catch (RankLadderClient.EmptyBoardException e)
		{
			status = "This board has no data right now";
		}
		catch (IOException e)
		{
			log.debug("hiscores poll failed", e);
			status = "Hiscores unavailable, retrying";
			failure = true;
		}
		catch (Exception e)
		{
			log.debug("unexpected poll failure", e);
			status = "Something went wrong, retrying";
			failure = true;
		}
		finishPoll(gen, status, failure);
	}

	/**
	 * @return a user-facing status message, or null for full success.
	 */
	private String poll(int gen) throws IOException
	{
		String player = trackedPlayer();
		if (player == null || player.isEmpty())
		{
			return "Log in or set a player name in the config";
		}
		// capture the selection once; the user may change it mid-poll
		RankLadderClient.HiscoreMode mode = state.getSelectedMode();
		String activityName = state.getSelectedActivity();
		log.debug("rank ladder poll: mode={} activity={}", mode, activityName);

		// one lookup gives the player's rank/score AND the live activity
		// list (ids shift when Jagex adds content, so never cache them)
		RankLadderClient.PlayerResult result = ladderClient.fetchPlayer(mode, player);
		List<String> names = new ArrayList<>();
		RankLadderClient.Activity selected = null;
		for (RankLadderClient.Activity activity : result.getActivities())
		{
			names.add(activity.getName());
			if (activity.getName().equals(activityName))
			{
				selected = activity;
			}
		}
		if (!commitActivityNames(gen, names))
		{
			return null;
		}
		if (selected == null)
		{
			commitLadder(gen, new ArrayList<>(), 0, 0, null);
			return activityName == null || activityName.isEmpty()
				? "Choose an activity to track"
				: "Unknown activity: " + activityName;
		}

		loadHistoryIfNeeded(gen, player, mode, selected.getName());

		if (selected.getRank() <= 0)
		{
			commitLadder(gen, new ArrayList<>(), -1, selected.getScore(), null);
			return "Not ranked in " + selected.getName() + " yet";
		}

		// fetch the pages covering the window around the tracked rank
		int depth = config.ladderDepth();
		Set<Integer> fetchedPages = new HashSet<>();
		List<RankLadderState.LadderEntry> rows = new ArrayList<>();
		fetchWindowPages(mode, selected.getId(), selected.getRank(), depth, fetchedPages, rows);

		// the leaderboard is live and can disagree with the player fetch;
		// trust the row bearing the player's name when it exists
		RankLadderState.LadderEntry live = findByName(rows, player);
		int anchorRank = live != null ? live.getRank() : selected.getRank();
		long anchorScore = live != null ? live.getScore() : selected.getScore();
		if (live != null && live.getRank() != selected.getRank())
		{
			log.debug("rank moved between fetches: {} -> {}", selected.getRank(), live.getRank());
			fetchWindowPages(mode, selected.getId(), anchorRank, depth, fetchedPages, rows);
		}

		int firstRank = Math.max(1, anchorRank - depth);
		int lastRank = anchorRank + depth;
		List<RankLadderState.LadderEntry> window = new ArrayList<>();
		for (RankLadderState.LadderEntry row : rows)
		{
			if (row.getRank() >= firstRank && row.getRank() <= lastRank)
			{
				window.add(new RankLadderState.LadderEntry(row.getRank(), row.getName(),
					row.getScore(), normalizeName(row.getName()).equalsIgnoreCase(normalizeName(player))));
			}
		}
		window.sort(java.util.Comparator.comparingInt(RankLadderState.LadderEntry::getRank));

		RankLadderState.LadderEntry rankOne = ladderClient.fetchRankOne(mode, selected.getId());

		if (commitLadder(gen, window, anchorRank, anchorScore, rankOne))
		{
			recordSample(player, mode, selected.getName(), anchorRank, anchorScore);
		}
		return null;
	}

	private void fetchWindowPages(RankLadderClient.HiscoreMode mode, int tableId, int aroundRank,
		int depth, Set<Integer> fetchedPages, List<RankLadderState.LadderEntry> rows) throws IOException
	{
		int firstPage = (Math.max(1, aroundRank - depth) - 1) / RankLadderClient.PAGE_SIZE + 1;
		int lastPage = (aroundRank + depth - 1) / RankLadderClient.PAGE_SIZE + 1;
		for (int page = firstPage; page <= lastPage; page++)
		{
			if (fetchedPages.add(page))
			{
				rows.addAll(ladderClient.fetchLadderPage(mode, tableId, page));
			}
		}
	}

	private RankLadderState.LadderEntry findByName(List<RankLadderState.LadderEntry> rows, String player)
	{
		String wanted = normalizeName(player);
		for (RankLadderState.LadderEntry row : rows)
		{
			if (normalizeName(row.getName()).equalsIgnoreCase(wanted))
			{
				return row;
			}
		}
		return null;
	}

	// ---- generation-guarded commits ----

	private synchronized boolean commitActivityNames(int gen, List<String> names)
	{
		if (gen != generation)
		{
			log.debug("discarding stale poll (generation moved)");
			return false;
		}
		state.setActivityNames(names);
		return true;
	}

	private synchronized boolean commitLadder(int gen, List<RankLadderState.LadderEntry> window,
		int rank, long score, RankLadderState.LadderEntry rankOne)
	{
		if (gen != generation)
		{
			log.debug("discarding stale poll (generation moved)");
			return false;
		}
		state.setLadder(window);
		state.setYourRank(rank);
		state.setYourScore(score);
		state.setRankOne(rankOne);
		if (rank > 0)
		{
			state.setLastUpdatedMs(System.currentTimeMillis());
			if (state.getSessionStartRank() == 0)
			{
				state.setSessionStartRank(rank);
			}
		}
		return true;
	}

	private void finishPoll(int gen, String status, boolean failure)
	{
		Runnable callback;
		synchronized (this)
		{
			if (gen != generation)
			{
				log.debug("discarding stale poll result (generation moved)");
				return;
			}
			state.setError(status);
			state.setErrorFailure(failure);
			callback = refreshCallback;
		}
		if (callback != null)
		{
			callback.run();
		}
	}

	private String trackedPlayer()
	{
		String configured = config.playerName().trim();
		if (!configured.isEmpty())
		{
			return configured;
		}
		Player local = client.getLocalPlayer();
		return local != null ? normalizeName(local.getName()) : null;
	}

	/**
	 * Local player names use non-breaking spaces (char 160); the
	 * leaderboard uses plain ones. Normalize before any comparison.
	 */
	private static String normalizeName(String name)
	{
		return name == null ? "" : name.replace((char) 160, ' ').trim();
	}

	// ---- history persistence ----

	private String historyKey(String player, RankLadderClient.HiscoreMode mode, String activity)
	{
		String raw = player + "|" + mode.name() + "|" + activity;
		// hash suffix keeps sanitized names from colliding
		return raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_")
			+ "_" + Integer.toHexString(raw.toLowerCase(Locale.ROOT).hashCode());
	}

	private File historyFile(String key)
	{
		return new File(DATA_DIR, key + ".json");
	}

	private void loadHistoryIfNeeded(int gen, String player, RankLadderClient.HiscoreMode mode, String activity)
	{
		String key = historyKey(player, mode, activity);
		synchronized (this)
		{
			if (gen != generation || key.equals(loadedHistoryKey))
			{
				return;
			}
			loadedHistoryKey = key;
		}
		List<RankLadderState.RankSample> loaded = new ArrayList<>();
		File file = historyFile(key);
		if (file.exists())
		{
			try
			{
				String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
				List<RankLadderState.RankSample> parsed = gson.fromJson(json,
					new TypeToken<List<RankLadderState.RankSample>>()
					{
					}.getType());
				if (parsed != null)
				{
					loaded = parsed;
				}
			}
			catch (Exception e)
			{
				log.debug("could not read history {}", file, e);
			}
		}
		// commit under the same guard pattern as the ladder writes so a
		// stale thread cannot replace a newer selection's history
		synchronized (this)
		{
			if (gen != generation || !key.equals(loadedHistoryKey))
			{
				return;
			}
			state.setSessionStartRank(0);
			state.replaceHistory(loaded);
		}
	}

	private void recordSample(String player, RankLadderClient.HiscoreMode mode, String activity,
		int rank, long score)
	{
		RankLadderState.RankSample last = state.lastSample();
		if (last != null && last.getRank() == rank && last.getScore() == score)
		{
			return;
		}
		state.addSample(new RankLadderState.RankSample(System.currentTimeMillis(), rank, score));
		try
		{
			if (!DATA_DIR.exists() && !DATA_DIR.mkdirs())
			{
				log.debug("could not create {}", DATA_DIR);
				return;
			}
			File file = historyFile(historyKey(player, mode, activity));
			File temp = new File(DATA_DIR, file.getName() + ".tmp");
			Files.write(temp.toPath(),
				gson.toJson(state.historyCopy()).getBytes(StandardCharsets.UTF_8));
			try
			{
				Files.move(temp.toPath(), file.toPath(),
					StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			}
			catch (AtomicMoveNotSupportedException e)
			{
				Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException e)
		{
			log.debug("could not persist history", e);
		}
	}
}
