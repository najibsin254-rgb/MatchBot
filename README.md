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
- Full automation: counts finished levels (win screens). After N levels (default 20, set in the app, 0 = off) it taps Pause, Save and Exit, waits for the reward-app home screen, taps the Match pair card and keeps playing (PLAY/NEXT as before). The count starts at 0 when the bot is switched ON, so switch it ON at the start of a fresh 20-level session.
- Tap positions (pause button, Match pair card) are fractions of the screen measured from the screen recording; the Save and Exit button is detected on screen.
