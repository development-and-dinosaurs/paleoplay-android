# Paleoplay Android

Companion Android app for [Paleoplay](https://github.com/development-and-dinosaurs/paleoplay) and [Museum](https://museum.rexremix.games). It reads daily Android game playtime from `UsageStatsManager` and sends it to your Museum account, Google Drive, or both.

## What it does
- Reads exact per-day foreground playtime using Android `UsageStatsManager.queryEvents()` — works for **all** Android games, including ones not integrated with Google Play Games and sideloaded APKs.
- Automatically filters `Pictures/Screenshots` for screenshots matching your tracked games and copies only those to a dedicated folder (zero risk of syncing private non-game screenshots).
- Automatically tracks apps marked `CATEGORY_GAME`, with a built-in **Tracked Apps** picker to include uncategorized games or exclude non-games.
- Syncs with Museum every 3 hours or so, and when you open the app if it hasn't for an hour. Android may hold syncs back while a device sleeps.
- Once a day, at the first chance after 01:00, exports `usage-YYYY-MM-DD.json` files (last 7 completed days), copies new game screenshots (last 14 days), and reads any Nintendo, PlayStation or Xbox account you've connected.
- Sends game playtime to Museum, and screenshots of your games if you turn that on, using a key for that device alone. You can disconnect it from the app or from Museum's settings.

## Export format (`usage-YYYY-MM-DD.json`)
```json
{
  "schemaVersion": 1,
  "date": "2026-12-13",
  "timezone": "Europe/London",
  "exportedAt": "2026-12-14T01:05:12Z",
  "games": [
    {
      "packageName": "jp.pokemon.pokemontcgp",
      "appName": "Pokémon TCG Pocket",
      "minutes": 42,
      "foregroundMs": 2520000
    }
  ]
}
```

## Connect to Museum
1. Install `paleoplay-android.apk` from [the latest release](https://github.com/development-and-dinosaurs/paleoplay-android/releases/latest).
2. Open **Paleoplay** and grant **Usage Access**. Use the picker at the top right to leave out any game you don't want in your log.
3. Tap **Connect** next to Museum, then approve it on the page that opens.

It sends up to 30 days straight away, depending on how much Android remembers, then syncs every few hours.

### Game screenshots

Turn on **Game screenshots** under Museum to add screenshots of your tracked games to your log: the last 14 days straight away, then new ones every few hours. It's off unless you turn it on, and needs Photos access.

The app works out on your device which game each screenshot shows, and doesn't send any others. They include everything that was on screen, such as messages, and anyone can see them if your Museum profile is public. If you delete one from Museum, the app doesn't send it again.

### Nintendo Switch (unofficial)

Once Museum is connected, the app can also send it your Nintendo Switch play history: total time per game, and minutes per day for the last week. It's off unless you turn it on.

**This could put your Nintendo account at risk.** Nintendo has no official way for other apps to read play history, so this uses the private service behind the Nintendo Store app. That may break Nintendo's terms, and Nintendo can suspend or close accounts that do. It can also stop working at any time. This app isn't made or approved by Nintendo.

You sign in on Nintendo's website, so the app never sees your password. The sign-in key it gets back is encrypted, left out of backups and never sent to Museum.

How Nintendo's service works was learnt from [Vestigo](https://github.com/cmgfender/playtracker) (MIT) and [nxapi](https://github.com/samuelthomas2774/nxapi).

### PlayStation (unofficial)

The app can also send your PS4 and PS5 games to Museum: total time for each, when you first and last played it, and your trophies, including PS3 and PS Vita ones. It's off unless you turn it on.

**This could put your PlayStation account at risk.** Sony has no official way for other apps to read play history, so this uses the private service behind the PlayStation App and identifies itself as that app. That may break PlayStation's terms, and Sony can suspend accounts that do. It can also stop working at any time. This app isn't made or approved by Sony.

You sign in on Sony's website, so the app never sees your password. The sign-in key it gets back is encrypted, left out of backups and never sent to Museum. If your device asks which app to open after you sign in, choose Paleoplay.

How Sony's service works was learnt from [psn-api](https://github.com/achievements-app/psn-api) and [PSNAWP](https://github.com/isFakeAccount/psnawp) (both MIT).

### Xbox (unofficial)

The app can also send your Xbox and PC games to Museum: achievements, when you last played each one, and total time where Xbox has it, which it doesn't for the Xbox 360. It's off unless you turn it on.

**This could put your Microsoft account at risk.** Microsoft has no open way for other apps to read play history, so this signs in with the registration that [OpenXbox](https://github.com/OpenXbox/xbox-webapi-python) shares in its library. That may break Microsoft's terms, and Microsoft can suspend accounts that do. It can also stop working at any time. This app isn't made or approved by Microsoft or OpenXbox.

You sign in on Microsoft's website, so the app never sees your password. The sign-in key it gets back is encrypted, left out of backups and never sent to Museum. Come back to the app after you sign in, even if the page is still loading.

Microsoft's games on Steam tell Xbox about the same play, so connect Steam to Museum first if you use it.

## Setup for your own Paleoplay site
1. Download `paleoplay-android.apk` from GitHub Releases (or the latest Actions build artifact) and install it.
2. Open **Paleoplay**, tap **Grant** to enable Usage Access, and **Choose** a folder on your device (e.g. `Documents/PaleoplayUsage`).
3. Point DriveSync / FolderSync at that folder to sync to `gdrive:GamelogUsage`.
4. Tap **Export Last 7 Days Now** to verify.
