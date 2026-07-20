# Noot's Rank Ladder

See where you sit on the OSRS hiscores for any boss or activity, and who is around you.

Pick a hiscore board (regular, ironman, hardcore, ultimate and so on) and a boss or activity in the side panel. The plugin shows a ladder of the players ranked just above and below you, with your row pinned in the middle. It refreshes once a minute while the panel is open.

![The ladder panel](assets/ladder.png)

## Features

- Ladder of the players around your rank, with how far ahead or behind you each one is
- Ties are marked, since tied players hold their own ranks
- Rows slide when ranks change, and your row flashes green when you pass someone
- Kill count gap to the next rank
- Your pace (kc/hr), rank trend (ranks/day) and an ETA to the next rank, from your own history
- Rank 1's score, and how long it would take you to get there at your current pace
- The activity list comes from the hiscores itself, so new bosses appear on their own

![The activity list](assets/activity-list.png) ![The stats](assets/stats.png)

## Notes

- Ranks only update on the hiscores when a player logs out, so your gains show up after you hop worlds or log off
- History is saved locally under .runelite/noots-rank-ladder, so pace and ETAs survive restarts
- The plugin reads the official Jagex hiscores. Nothing is automated, and nothing about you is sent anywhere else

Install it from the Plugin Hub.
