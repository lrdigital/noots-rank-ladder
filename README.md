# Noot's Rank Ladder

See where you sit on the OSRS hiscores for any boss or activity, and who is around you.

Pick a hiscore board (regular, ironman, hardcore, ultimate and so on) and a boss or activity in the side panel. The plugin shows a ladder of the players ranked just above and below you, with your row highlighted. It refreshes once a minute by default (configurable) while the panel is open, and there is a refresh button.

![The ladder panel](assets/ladder.png)

## Features

- Ladder of the players around your rank, with how far ahead or behind you each one is
- Ties with you are marked, since tied players still hold their own ranks
- Rows slide when ranks change, and your row flashes green when you pass someone
- Score gap to the next rank (kill count, for bosses)
- Your pace per hour, rank trend (ranks/day) and an ETA to the next rank, from your own history
- Rank 1's score, and how long it would take you to get there at your current pace
- The activity list comes straight from the hiscores, so new bosses appear on their own

![The activity list](assets/activity-list.png) ![The stats](assets/stats.png)

## Notes

- Ranks only update on the hiscores when a player logs out, so your gains show up after you hop worlds or log off
- History is saved locally under .runelite/noots-rank-ladder, so pace and ETAs survive restarts
- The plugin only reads the official Jagex hiscores. It does nothing in game, and nothing about you is sent anywhere else

Install it from the Plugin Hub.
