# tiledhome

An Android launcher for zakius, who asked for it to be fast, light, reliable and battery efficient. That decides most questions here:

- No dependencies besides Kotlin's standard library, and no Compose. Android kills the home screen when memory runs low, so its cold start is seen often.
- A page is one view that draws its tiles, not a view per tile. Overlays (menu, folder, drag) are views in the home window, because opening a window takes longer than a frame.
- Nothing runs while the home screen is hidden. A widget has no timer: it names the broadcasts after which it is out of date, and the content it reads (`Widgets.kt`).
- Calendar events stay in memory. Saved to a file, they would also end up in Android's cloud backup of the app.
- Tiles never move by themselves. The one exception is lowering the column count, which moves only the tiles that no longer fit.
- The first frame shows what was saved last time (`apps.tsv`, the icon cache). Work that asks Android for anything comes after it.

## Working on it

- `tools/gradle-in-container.sh` builds and tests. Use the AVD `tiledhome` for the app itself, never a physical phone without asking.
- On the emulator, the swipe home stutters because of its software GPU. Judge smoothness only on a phone.
- A HOME intent alone doesn't say whether the user was in an app: see `away` in `HomeActivity.kt`.
- Changing the page views during a drag can end the touch that drags: see `matchPages`.

## Releasing

Bump both versions in `gradle.properties`, commit, and push a tag `v<versionName>`. CI signs with the key in the repository secrets. zakius's copy is `tiledhome-release.jks` with `keystore.properties` in `~/dev/tiledhome` on main. Never make a new key: Android refuses an update signed with another one.

Test builds for zakius go to `~/tiledhome-dist` on main, which `tailscale serve` shares on port 8454.
