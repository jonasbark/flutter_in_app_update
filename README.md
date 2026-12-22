[![pub package](https://img.shields.io/pub/v/in_app_update.svg)](https://pub.dev/packages/in_app_update)

Maintained by [Jonas Bark](https://twitter.com/boni2k)

# in_app_update

Enables In App Updates on Android using the official Android APIs.

https://developer.android.com/guide/app-bundle/in-app-updates

<img src="https://2.bp.blogspot.com/-9V4ZsdRRnIA/XNSYN-do_OI/AAAAAAAAI90/2yFBsTij0kcibkGRuB79fS_jZKcy-APdQCLcBGAs/s1600/Screen%2BShot%2B2019-05-09%2Bat%2B2.13.58%2BPM.png" width="400">

## Documentation

The following methods are exposed:
- `Future<AppUpdateInfo> checkForUpdate()`: Checks if there's an update available
- `Future<void> performImmediateUpdate()`: Performs an immediate update (full-screen)
- `Future<void> startFlexibleUpdate()`: Starts a flexible update (background download)
- `Future<void> completeFlexibleUpdate()`: Actually installs an available flexible update
- `Stream<InstallStatus> installUpdateListener`: Emits the status of a flexible update
- `Stream<InstallState> installStateListener`: Emits the status of a flexible update together with its download progress

### Flexible update download progress

`installStateListener` reports how many bytes of a flexible update have been downloaded, e.g. to show a progress bar:

```dart
InAppUpdate.installStateListener.listen((state) {
  if (state.installStatus == InstallStatus.downloading &&
      state.totalBytesToDownload > 0) {
    final progress = state.bytesDownloaded / state.totalBytesToDownload;
    // update your UI
  }
});
```

The listener emits while a flexible update started with `startFlexibleUpdate()` is in progress. `AppUpdateInfo` returned by `checkForUpdate()` also contains `bytesDownloaded` and `totalBytesToDownload`, a snapshot of the current download.

Please have a look in the example app on how to use it!

### Android

This plugin integrates the official Android APIs to perform in app updated that were released in 2019:
https://developer.android.com/guide/app-bundle/in-app-updates

### iOS
iOS does not offer such a functionality. You might want to look into e.g. https://pub.dev/packages/upgrader. 
If you call the methods above on a iOS device you'll run into a not-implemented exception.

# Troubleshooting

## Getting ERROR_API_NOT_AVAILABLE error
Be aware that this plugin cannot be tested locally. It must be installed via Google Play to work. 
Please check the official documentation about In App Updates from Google:

https://developer.android.com/guide/playcore/in-app-updates/test

## Update does not work on old Android versions
In App Updates are only available from API Versions >= 21, as mentioned [here](https://developer.android.com/guide/playcore/in-app-updates).
