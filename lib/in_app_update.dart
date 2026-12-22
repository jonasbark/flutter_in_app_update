import 'dart:async';

import 'package:flutter/services.dart';

/// Status of a download/install.
///
/// For more information, see its corresponding page on
/// [Android Developers](https://developer.android.com/reference/com/google/android/play/core/install/model/InstallStatus.html).
enum InstallStatus {
  unknown(0),
  pending(1),
  downloading(2),
  installing(3),
  installed(4),
  failed(5),
  canceled(6),
  downloaded(11);

  const InstallStatus(this.value);
  final int value;
}

/// Availability of an update for the requested package.
///
/// For more information, see its corresponding page on
/// [Android Developers](https://developer.android.com/reference/com/google/android/play/core/install/model/UpdateAvailability.html).
enum UpdateAvailability {
  unknown(0),
  updateNotAvailable(1),
  updateAvailable(2),
  developerTriggeredUpdateInProgress(3);

  const UpdateAvailability(this.value);
  final int value;
}

enum AppUpdateResult {
  /// The user has accepted the update. For immediate updates, you might not
  /// receive this callback because the update should already be completed by
  /// Google Play by the time the control is given back to your app.
  success,

  /// The user has denied or cancelled the update.
  userDeniedUpdate,

  /// Some other error prevented either the user from providing consent or the
  /// update to proceed.
  inAppUpdateFailed,
}

class InAppUpdate {
  static const MethodChannel _channel =
      const MethodChannel('de.ffuf.in_app_update/methods');
  static const EventChannel _installListener =
      const EventChannel('de.ffuf.in_app_update/stateEvents');

  /// Has to be called before being able to start any update.
  ///
  /// Returns [AppUpdateInfo], which can be used to decide if
  /// [startFlexibleUpdate] or [performImmediateUpdate] should be called.
  static Future<AppUpdateInfo> checkForUpdate() async {
    final result = await _channel.invokeMethod('checkForUpdate');

    return AppUpdateInfo(
      updateAvailability: UpdateAvailability.values.firstWhere(
          (element) => element.value == result['updateAvailability']),
      immediateUpdateAllowed: result['immediateAllowed'],
      immediateAllowedPreconditions: result['immediateAllowedPreconditions']
          ?.map<int>((e) => e as int)
          .toList(),
      flexibleUpdateAllowed: result['flexibleAllowed'],
      flexibleAllowedPreconditions: result['flexibleAllowedPreconditions']
          ?.map<int>((e) => e as int)
          .toList(),
      availableVersionCode: result['availableVersionCode'],
      installStatus: InstallStatus.values
          .firstWhere((element) => element.value == result['installStatus']),
      packageName: result['packageName'],
      clientVersionStalenessDays: result['clientVersionStalenessDays'],
      updatePriority: result['updatePriority'],
      bytesDownloaded: result['bytesDownloaded'] ?? 0,
      totalBytesToDownload: result['totalBytesToDownload'] ?? 0,
    );
  }

  /// Platform channels allow only one active listener per [EventChannel], so
  /// both public streams share this single broadcast stream.
  static final Stream<InstallState> _installStates = _installListener
      .receiveBroadcastStream()
      .map(
        (dynamic event) =>
            InstallState._fromMap(Map<Object?, Object?>.from(event as Map)),
      );

  /// Emits the [InstallStatus] of a flexible update started with
  /// [startFlexibleUpdate].
  ///
  /// Use [installStateListener] to also receive the download progress.
  static Stream<InstallStatus> get installUpdateListener {
    return _installStates.map((state) => state.installStatus);
  }

  /// Emits the [InstallState] of a flexible update started with
  /// [startFlexibleUpdate], including the download progress in
  /// [InstallState.bytesDownloaded] and [InstallState.totalBytesToDownload].
  static Stream<InstallState> get installStateListener => _installStates;

  /// Performs an immediate update that is entirely handled by the Play API.
  ///
  /// [checkForUpdate] has to be called first to be able to run this.
  static Future<AppUpdateResult> performImmediateUpdate() async {
    try {
      await _channel.invokeMethod('performImmediateUpdate');
      return AppUpdateResult.success;
    } on PlatformException catch (e) {
      if (e.code == 'USER_DENIED_UPDATE') {
        return AppUpdateResult.userDeniedUpdate;
      } else if (e.code == 'IN_APP_UPDATE_FAILED') {
        return AppUpdateResult.inAppUpdateFailed;
      }

      throw e;
    }
  }

  /// Starts the download of the app update.
  ///
  /// Throws a [PlatformException] if the download fails.
  /// When the returned [Future] is completed without any errors,
  /// [completeFlexibleUpdate] can be called to install the update.
  ///
  /// [checkForUpdate] has to be called first to be able to run this.
  static Future<AppUpdateResult> startFlexibleUpdate() async {
    try {
      await _channel.invokeMethod('startFlexibleUpdate');
      return AppUpdateResult.success;
    } on PlatformException catch (e) {
      if (e.code == 'USER_DENIED_UPDATE') {
        return AppUpdateResult.userDeniedUpdate;
      } else if (e.code == 'IN_APP_UPDATE_FAILED') {
        return AppUpdateResult.inAppUpdateFailed;
      }

      throw e;
    }
  }

  /// Installs the update downloaded via [startFlexibleUpdate].
  ///
  /// [startFlexibleUpdate] has to be completed successfully.
  static Future<void> completeFlexibleUpdate() async {
    return await _channel.invokeMethod('completeFlexibleUpdate');
  }
}

/// Contains information about the availability and progress of an app
/// update.
///
/// For more information, see its corresponding page on
/// [Android Developers](https://developer.android.com/reference/com/google/android/play/core/appupdate/AppUpdateInfo).
class AppUpdateInfo {
  /// Whether an update is available for the app.
  ///
  /// This is a value from [UpdateAvailability].
  final UpdateAvailability updateAvailability;

  /// Whether an immediate update is allowed.
  final bool immediateUpdateAllowed;

  /// determine the reason why an update cannot be started
  final List<int>? immediateAllowedPreconditions;

  /// Whether a flexible update is allowed.
  final bool flexibleUpdateAllowed;

  /// determine the reason why an update cannot be started
  final List<int>? flexibleAllowedPreconditions;

  /// The version code of the update.
  ///
  /// If no updates are available, this is an arbitrary value.
  final int? availableVersionCode;

  /// The progress status of the update.
  ///
  /// This value is defined only if [updateAvailability] is
  /// [UpdateAvailability.developerTriggeredUpdateInProgress].
  ///
  /// This is a value from [InstallStatus].
  final InstallStatus installStatus;

  /// The package name for the app to be updated.
  final String packageName;

  /// The in-app update priority for this update, as defined by the developer
  /// in the Google Play Developer API.
  ///
  /// This value is defined only if [updateAvailability] is
  /// [UpdateAvailability.updateAvailable].
  final int updatePriority;

  /// The number of days since the Google Play Store app on the user's device
  /// has learnt about an available update.
  ///
  /// If update is not available, or if staleness information is unavailable,
  /// this is null.
  final int? clientVersionStalenessDays;

  /// The number of bytes downloaded so far for an update that is in progress.
  final int bytesDownloaded;

  /// The total number of bytes to be downloaded for the update.
  final int totalBytesToDownload;

  AppUpdateInfo({
    required this.updateAvailability,
    required this.immediateUpdateAllowed,
    required this.immediateAllowedPreconditions,
    required this.flexibleUpdateAllowed,
    required this.flexibleAllowedPreconditions,
    required this.availableVersionCode,
    required this.installStatus,
    required this.packageName,
    required this.clientVersionStalenessDays,
    required this.updatePriority,
    this.bytesDownloaded = 0,
    this.totalBytesToDownload = 0,
  });

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is AppUpdateInfo &&
          runtimeType == other.runtimeType &&
          updateAvailability == other.updateAvailability &&
          immediateUpdateAllowed == other.immediateUpdateAllowed &&
          immediateAllowedPreconditions ==
              other.immediateAllowedPreconditions &&
          flexibleUpdateAllowed == other.flexibleUpdateAllowed &&
          flexibleAllowedPreconditions == other.flexibleAllowedPreconditions &&
          availableVersionCode == other.availableVersionCode &&
          installStatus == other.installStatus &&
          packageName == other.packageName &&
          clientVersionStalenessDays == other.clientVersionStalenessDays &&
          updatePriority == other.updatePriority &&
          bytesDownloaded == other.bytesDownloaded &&
          totalBytesToDownload == other.totalBytesToDownload;

  @override
  int get hashCode =>
      updateAvailability.hashCode ^
      immediateUpdateAllowed.hashCode ^
      immediateAllowedPreconditions.hashCode ^
      flexibleUpdateAllowed.hashCode ^
      flexibleAllowedPreconditions.hashCode ^
      availableVersionCode.hashCode ^
      installStatus.hashCode ^
      packageName.hashCode ^
      clientVersionStalenessDays.hashCode ^
      updatePriority.hashCode ^
      bytesDownloaded.hashCode ^
      totalBytesToDownload.hashCode;

  @override
  String toString() =>
      'InAppUpdateState{updateAvailability: $updateAvailability, '
      'immediateUpdateAllowed: $immediateUpdateAllowed, '
      'immediateAllowedPreconditions: $immediateAllowedPreconditions, '
      'flexibleUpdateAllowed: $flexibleUpdateAllowed, '
      'flexibleAllowedPreconditions: $flexibleAllowedPreconditions, '
      'availableVersionCode: $availableVersionCode, '
      'installStatus: $installStatus, '
      'packageName: $packageName, '
      'clientVersionStalenessDays: $clientVersionStalenessDays, '
      'updatePriority: $updatePriority, '
      'bytesDownloaded: $bytesDownloaded, '
      'totalBytesToDownload: $totalBytesToDownload}';
}

/// The state of a flexible update download/install, as reported by
/// [InAppUpdate.installStateListener].
///
/// For more information, see its corresponding page on
/// [Android Developers](https://developer.android.com/reference/com/google/android/play/core/install/InstallState).
class InstallState {
  /// The status of the download/install.
  final InstallStatus installStatus;

  /// The error code of the install, `0` (`NO_ERROR`) when no error occurred.
  ///
  /// For all values, see
  /// [InstallErrorCode](https://developer.android.com/reference/com/google/android/play/core/install/model/InstallErrorCode).
  final int installErrorCode;

  /// The number of bytes downloaded so far.
  final int bytesDownloaded;

  /// The total number of bytes to be downloaded for this update.
  final int totalBytesToDownload;

  /// The package name of the app being updated.
  final String packageName;

  const InstallState({
    required this.installStatus,
    required this.installErrorCode,
    required this.bytesDownloaded,
    required this.totalBytesToDownload,
    required this.packageName,
  });

  factory InstallState._fromMap(Map<Object?, Object?> map) {
    final status = map['installStatus'];
    return InstallState(
      installStatus: InstallStatus.values.firstWhere(
        (element) => element.value == status,
        orElse: () => InstallStatus.unknown,
      ),
      installErrorCode: map['installErrorCode'] as int? ?? 0,
      bytesDownloaded: map['bytesDownloaded'] as int? ?? 0,
      totalBytesToDownload: map['totalBytesToDownload'] as int? ?? 0,
      packageName: map['packageName'] as String? ?? '',
    );
  }

  @override
  bool operator ==(Object other) =>
      identical(this, other) ||
      other is InstallState &&
          installStatus == other.installStatus &&
          installErrorCode == other.installErrorCode &&
          bytesDownloaded == other.bytesDownloaded &&
          totalBytesToDownload == other.totalBytesToDownload &&
          packageName == other.packageName;

  @override
  int get hashCode => Object.hash(
    installStatus,
    installErrorCode,
    bytesDownloaded,
    totalBytesToDownload,
    packageName,
  );

  @override
  String toString() =>
      'InstallState{installStatus: $installStatus, '
      'installErrorCode: $installErrorCode, '
      'bytesDownloaded: $bytesDownloaded, '
      'totalBytesToDownload: $totalBytesToDownload, '
      'packageName: $packageName}';
}
