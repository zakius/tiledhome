# Tiled Home

An Android home screen with a dense grid of square tiles, in the spirit of Windows Phone. It is the phone counterpart of [Tiled Start](https://github.com/zakius/tiledstart) for Plasma.

- **Tiles stay where you put them.** You can leave gaps, and nothing moves to make room. Set 3 to 14 columns, and drag a tile's corners to resize it.
- **Icon packs, and one-off icons.** Pick a different icon for a single tile or app from any installed pack, or use a picture.
- **Bare icons or colored tiles**, with or without titles. Set each for all tiles or for one.
- **Any number of pages.** The A to Z app list is a page too: move it, or remove it.
- **Folders**, and app shortcuts when you hold an icon.
- **Widgets:** a clock with the next alarm (with or without the date), your next calendar events, a month and the battery. It doesn't show widgets from other apps.
- **TalkBack** reads the pages, folders, menus and the app list.
- **Backup** of pages, settings and icons to a file.

Tiled Home needs Android 10 or later. It has no internet permission, runs no background service and wakes nothing up. It asks to read your calendar only when you add the calendar widget, and keeps no copy of your events on disk.

## Install

Download the APK from [Releases](https://github.com/zakius/tiledhome/releases/latest), open it, and choose **Tiled Home** when it offers to become your home screen.

## Use

- Hold a tile for its menu. Keep holding and move to drag it.
- Drop an app on another app to make a folder.
- Drag a tile to the screen edge to turn the page, and past the last page to add one.
- Hold an empty spot to add widgets, arrange pages or open the settings.
- In the app list, tap the letter at the bottom left to jump to another letter.
- Hold an app in the list to hide it. Search still finds hidden apps; hold one there to show it again.

## Home gesture

Android's built-in launcher draws the swipe home, even when another home screen is the default. Tiled Home tells it where the app's icon is, so the window can shrink into the icon. How smooth this looks depends on the phone.

## Build

```sh
tools/gradle-in-container.sh :app:testDebugUnitTest :app:assembleDebug
```

This needs Docker and the Android SDK. With JDK 21 installed, `./gradlew` works directly.

## License

[LICENSE](LICENSE)
