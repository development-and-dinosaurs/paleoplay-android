# Paleoplay Android

Companion Android app for [Paleoplay](https://github.com/development-and-dinosaurs/paleoplay) that exports daily Android game playtime from `UsageStatsManager` to a local folder (ready to sync to Google Drive with DriveSync / FolderSync).

## What it does
- Reads exact per-day foreground playtime using Android `UsageStatsManager.queryEvents()` — works for **all** Android games, including ones not integrated with Google Play Games and sideloaded APKs.
- Automatically filters `Pictures/Screenshots` for screenshots matching your tracked games and copies only those to a dedicated folder (zero risk of syncing private non-game screenshots).
- Automatically tracks apps marked `CATEGORY_GAME`, with a built-in **Tracked Apps** picker to include uncategorized games or exclude non-games.
- Runs a nightly `WorkManager` job (~01:00 local time) that exports `usage-YYYY-MM-DD.json` files (last 7 completed days) and copies new game screenshots (last 14 days).
- Zero accounts, zero credentials, zero network permissions.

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

## Setup on your phone
1. Download `paleoplay-android.apk` from GitHub Releases (or the latest Actions build artifact) and install it.
2. Open **Paleoplay**, tap **Grant** to enable Usage Access, and **Choose** a folder on your phone (e.g. `Documents/PaleoplayUsage`).
3. Point DriveSync / FolderSync at that folder to sync to `gdrive:GamelogUsage`.
4. Tap **Export Last 7 Days Now** to verify.
