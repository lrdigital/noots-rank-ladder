package com.liam.rankladder;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Value;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Fetches the official Jagex hiscores: the per-player JSON (which also
 * supplies the live activity list, since activity ids shift whenever
 * Jagex adds content) and the leaderboard pages around a rank. Blocking
 * IO; call from the polling executor only, never the client thread.
 * Endpoint shapes are documented in docs/hiscores-spec/endpoints.md.
 */
@Singleton
public class RankLadderClient
{
	private static final String BASE = "https://secure.runescape.com/m=";
	private static final Pattern ROW = Pattern.compile(
		"personal-hiscores__row\">\\s*<td class=\"right\">\\s*([\\d,]+)\\s*</td>\\s*"
			+ "<td class=\"left\">\\s*<a[^>]*>([^<]+)</a>\\s*</td>\\s*"
			+ "<td class=\"right\">\\s*([\\d,]+)", Pattern.DOTALL);

	public static final int PAGE_SIZE = 25;

	/**
	 * The hiscore boards a ladder can be tracked on.
	 */
	public enum HiscoreMode
	{
		REGULAR("Regular", "hiscore_oldschool"),
		IRONMAN("Ironman", "hiscore_oldschool_ironman"),
		HARDCORE_IRONMAN("Hardcore Ironman", "hiscore_oldschool_hardcore_ironman"),
		ULTIMATE_IRONMAN("Ultimate Ironman", "hiscore_oldschool_ultimate"),
		DEADMAN("Deadman", "hiscore_oldschool_deadman"),
		LEAGUES("Leagues", "hiscore_oldschool_seasonal"),
		SKILLER("Skiller", "hiscore_oldschool_skiller"),
		ONE_DEFENCE("1 Defence", "hiscore_oldschool_skiller_defence"),
		FRESH_START("Fresh Start", "hiscore_oldschool_fresh_start");

		private final String displayName;
		private final String prefix;

		HiscoreMode(String displayName, String prefix)
		{
			this.displayName = displayName;
			this.prefix = prefix;
		}

		public String getPrefix()
		{
			return prefix;
		}

		@Override
		public String toString()
		{
			return displayName;
		}
	}

	/**
	 * One activity from index_lite.json: the id doubles as the
	 * leaderboard table number, valid only for the fetch it came from.
	 */
	@Value
	public static class Activity
	{
		int id;
		String name;
		int rank;
		long score;
	}

	public static class PlayerResult
	{
		String name;
		List<Activity> activities;

		public String getName()
		{
			return name;
		}

		public List<Activity> getActivities()
		{
			return activities;
		}
	}

	/**
	 * Thrown for a name the hiscores do not know (HTTP 404).
	 */
	public static class PlayerNotFoundException extends IOException
	{
		PlayerNotFoundException(String name)
		{
			super("No hiscores entry for " + name);
		}
	}

	/**
	 * Thrown when a board serves an empty array instead of a player
	 * object (e.g. the Leagues endpoint between leagues).
	 */
	public static class EmptyBoardException extends IOException
	{
		EmptyBoardException()
		{
			super("Board has no data");
		}
	}

	private final OkHttpClient okHttpClient;
	private final Gson gson;

	@Inject
	private RankLadderClient(OkHttpClient okHttpClient, Gson gson)
	{
		this.okHttpClient = okHttpClient;
		this.gson = gson;
	}

	/**
	 * The player's full activity list (with their rank and score in
	 * each) on the given board.
	 */
	public PlayerResult fetchPlayer(HiscoreMode mode, String player) throws IOException
	{
		HttpUrl url = HttpUrl.parse(BASE + mode.getPrefix() + "/index_lite.json").newBuilder()
			.addQueryParameter("player", player)
			.build();
		try (Response response = okHttpClient.newCall(new Request.Builder().url(url).build()).execute())
		{
			if (response.code() == 404)
			{
				throw new PlayerNotFoundException(player);
			}
			if (!response.isSuccessful())
			{
				throw new IOException("Hiscores returned HTTP " + response.code());
			}
			String body = response.body().string();
			if (body.trim().startsWith("["))
			{
				// off-season boards serve [] with HTTP 200
				throw new EmptyBoardException();
			}
			PlayerResult result = gson.fromJson(body, PlayerResult.class);
			if (result == null || result.getActivities() == null)
			{
				throw new IOException("Unexpected hiscores response shape");
			}
			return result;
		}
	}

	/**
	 * One 25-row leaderboard page (1-indexed; rank r lives on page
	 * floor((r-1)/25)+1) for an activity table.
	 */
	public List<RankLadderState.LadderEntry> fetchLadderPage(HiscoreMode mode, int tableId, int page)
		throws IOException
	{
		HttpUrl url = HttpUrl.parse(BASE + mode.getPrefix() + "/overall.ws").newBuilder()
			.addQueryParameter("category_type", "1")
			.addQueryParameter("table", String.valueOf(tableId))
			.addQueryParameter("page", String.valueOf(page))
			.build();
		try (Response response = okHttpClient.newCall(new Request.Builder().url(url).build()).execute())
		{
			if (!response.isSuccessful())
			{
				throw new IOException("Hiscores returned HTTP " + response.code());
			}
			return parseLadderRows(response.body().string());
		}
	}

	static List<RankLadderState.LadderEntry> parseLadderRows(String html)
	{
		List<RankLadderState.LadderEntry> entries = new ArrayList<>();
		Matcher matcher = ROW.matcher(html);
		while (matcher.find())
		{
			entries.add(new RankLadderState.LadderEntry(
				(int) parseNumber(matcher.group(1)),
				cleanName(matcher.group(2)),
				parseNumber(matcher.group(3)),
				false));
		}
		return entries;
	}

	/**
	 * The current rank 1 row of an activity table, or null if the table
	 * is empty.
	 */
	public RankLadderState.LadderEntry fetchRankOne(HiscoreMode mode, int tableId) throws IOException
	{
		HttpUrl url = HttpUrl.parse(BASE + mode.getPrefix() + "/ranking.json").newBuilder()
			.addQueryParameter("table", String.valueOf(tableId))
			.addQueryParameter("category", "1")
			.addQueryParameter("size", "1")
			.build();
		try (Response response = okHttpClient.newCall(new Request.Builder().url(url).build()).execute())
		{
			if (!response.isSuccessful())
			{
				throw new IOException("Hiscores returned HTTP " + response.code());
			}
			TopEntry[] rows = gson.fromJson(response.body().string(), TopEntry[].class);
			if (rows == null || rows.length == 0 || rows[0] == null)
			{
				return null;
			}
			return new RankLadderState.LadderEntry(
				(int) parseNumber(rows[0].rank), cleanName(rows[0].name), parseNumber(rows[0].score), false);
		}
	}

	private static class TopEntry
	{
		String name;
		// rank and score arrive as strings with comma separators
		String rank;
		String score;
	}

	private static long parseNumber(String raw)
	{
		return Long.parseLong(raw.replace(",", "").trim());
	}

	private static String cleanName(String raw)
	{
		// leaderboard names can carry non-breaking spaces
		return raw.replace('\u00A0', ' ').trim();
	}
}
