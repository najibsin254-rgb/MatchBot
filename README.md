# Match Pair Bot
Auto-plays the hex "Match pair" game: finds the one identical pair, taps ONE tile of it, taps NEXT/PLAY.
Android 11+ (API 30).

## Build
1. Upload ALL of these files/folders to a GitHub repo (keep the folder structure).
2. The workflow is in `.github/workflows/build.yml` (hidden folder on phones).
   If your uploader skips hidden folders, create that file by hand in GitHub
   (Add file > Create new file, name it `.github/workflows/build.yml`) and paste
   the contents of `build.yml.txt`.
3. Actions builds `app-debug.apk` (artifact "MatchPairBot-apk").

## Use
Bot ON/OFF and bubble show/hide switches are in the app. Bubble: tap = ON/OFF, drag = move, long press = hide.

## Changes
- Handles several identical pairs on screen ("2 pairs remaining"): taps the most certain one, then the next.
- Faster: shorter waits, quicker polling, shorter taps (screenshots are capped by Android at ~3/sec).
- Screen stays on while the bot is ON (invisible 1px overlay with keep-screen-on; no extra permission).
