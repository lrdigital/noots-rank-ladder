package com.liam.rankladder;

import java.util.ArrayList;
import java.util.List;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.Setter;
import lombok.Value;

/**
 * Current ladder snapshot plus rank/score history for rate and ETA
 * estimates. Written from the polling executor, read on the EDT; the
 * ladder list is replaced wholesale, never mutated in place.
 */
@Singleton
@Getter
@Setter
public class RankLadderState
{
	@Value
	public static class LadderEntry
	{
		int rank;
		String name;
		long score;
		boolean you;
	}

	/**
	 * Samples of (epochMs, rank, score) for the tracked player.
	 */
	@Value
	public static class RankSample
	{
		long timeMs;
		int rank;
		long score;
	}

	private volatile List<LadderEntry> ladder = new ArrayList<>();
	private volatile int yourRank;
	private volatile long yourScore;
	private volatile long lastUpdatedMs;
	private volatile String error;
	/**
	 * True when the error is a real failure (network trouble) rather
	 * than guidance like choosing an activity; the panel colors them
	 * differently.
	 */
	private volatile boolean errorFailure;

	private volatile RankLadderClient.HiscoreMode selectedMode = RankLadderClient.HiscoreMode.REGULAR;
	private volatile String selectedActivity = "";
	private volatile List<String> activityNames = new ArrayList<>();
	private volatile LadderEntry rankOne;
	private volatile int sessionStartRank;

	private final List<RankSample> history = new ArrayList<>();

	public synchronized void addSample(RankSample sample)
	{
		history.add(sample);
		if (history.size() > 5000)
		{
			history.remove(0);
		}
	}

	public synchronized void replaceHistory(List<RankSample> samples)
	{
		history.clear();
		history.addAll(samples);
	}

	public synchronized RankSample lastSample()
	{
		return history.isEmpty() ? null : history.get(history.size() - 1);
	}

	public synchronized List<RankSample> historyCopy()
	{
		return new ArrayList<>(history);
	}

	/**
	 * Average score gained per hour over the recent history window. The
	 * window extends to the latest successful poll, not just the latest
	 * change, so the pace decays honestly while nothing is gained. NaN
	 * means not enough data yet; 0 means genuinely no gain.
	 */
	public double scorePerHour()
	{
		List<RankSample> samples = historyCopy();
		long cutoff = System.currentTimeMillis() - 72 * 3_600_000L;
		RankSample first = null;
		RankSample last = null;
		for (RankSample sample : samples)
		{
			if (sample.getTimeMs() < cutoff)
			{
				continue;
			}
			if (first == null)
			{
				first = sample;
			}
			last = sample;
		}
		if (first == null || last == null)
		{
			return Double.NaN;
		}
		long end = Math.max(last.getTimeMs(), lastUpdatedMs);
		if (end - first.getTimeMs() < 15 * 60_000L)
		{
			return Double.NaN;
		}
		long delta = last.getScore() - first.getScore();
		if (delta <= 0)
		{
			return 0;
		}
		double hours = (end - first.getTimeMs()) / 3_600_000.0;
		return delta / hours;
	}

	/**
	 * Ranks climbed per day over the last week (positive = climbing),
	 * with the same to-latest-poll window end. NaN without enough data;
	 * 0 when holding steady.
	 */
	public double ranksPerDay()
	{
		List<RankSample> samples = historyCopy();
		long cutoff = System.currentTimeMillis() - 7 * 24 * 3_600_000L;
		RankSample first = null;
		RankSample last = null;
		for (RankSample sample : samples)
		{
			if (sample.getTimeMs() < cutoff)
			{
				continue;
			}
			if (first == null)
			{
				first = sample;
			}
			last = sample;
		}
		if (first == null || last == null)
		{
			return Double.NaN;
		}
		long end = Math.max(last.getTimeMs(), lastUpdatedMs);
		if (end - first.getTimeMs() < 3_600_000L)
		{
			return Double.NaN;
		}
		double days = (end - first.getTimeMs()) / 86_400_000.0;
		return (first.getRank() - last.getRank()) / days;
	}
}
