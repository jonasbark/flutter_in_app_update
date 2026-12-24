package de.ffuf.in_app_update

import android.app.Activity
import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentSender.SendIntentException
import android.os.Bundle
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.*
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import io.flutter.plugin.common.PluginRegistry

class InAppUpdatePlugin : FlutterPlugin, MethodCallHandler,
    PluginRegistry.ActivityResultListener, Application.ActivityLifecycleCallbacks, ActivityAware,
    EventChannel.StreamHandler {

    companion object {
        private const val REQUEST_CODE_START_UPDATE = 1276
    }

    private lateinit var channel: MethodChannel
    private lateinit var event: EventChannel
    private lateinit var applicationContext: Context
    private var installStateSink: EventChannel.EventSink? = null
    private var listening = false

    private var activityBinding: ActivityPluginBinding? = null
    private var updateResult: Result? = null
    private var appUpdateType: Int? = null
    private var appUpdateInfo: AppUpdateInfo? = null
    private var appUpdateManager: AppUpdateManager? = null

    private val installStateUpdatedListener = InstallStateUpdatedListener { state ->
        val status = state.installStatus()
        installStateSink?.success(status)
        if (appUpdateType == AppUpdateType.FLEXIBLE) {
            when {
                status == InstallStatus.DOWNLOADED -> finishUpdate()
                status == InstallStatus.CANCELED -> finishUpdate("USER_DENIED_UPDATE", "Canceled")
                status == InstallStatus.FAILED || state.installErrorCode() != InstallErrorCode.NO_ERROR ->
                    finishUpdate("IN_APP_UPDATE_FAILED", state.installErrorCode().toString())
            }
        }
    }

    private fun updateManager(): AppUpdateManager =
        appUpdateManager ?: AppUpdateManagerFactory.create(applicationContext).also {
            appUpdateManager = it
        }

    // A restored download has a stream subscriber but no pending method call.
    // Conversely, startFlexibleUpdate must complete even without a subscriber.
    private fun syncInstallListener() {
        val needed = installStateSink != null ||
            (appUpdateType == AppUpdateType.FLEXIBLE && updateResult != null)
        if (needed == listening) return
        if (needed) {
            updateManager().registerListener(installStateUpdatedListener)
        } else {
            appUpdateManager?.unregisterListener(installStateUpdatedListener)
        }
        listening = needed
    }

    override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
        installStateSink = events
        syncInstallListener()
    }

    override fun onCancel(arguments: Any?) {
        installStateSink = null
        syncInstallListener()
    }

    override fun onAttachedToEngine(flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
        applicationContext = flutterPluginBinding.applicationContext
        channel = MethodChannel(flutterPluginBinding.binaryMessenger, "de.ffuf.in_app_update/methods")
        channel.setMethodCallHandler(this)

        event = EventChannel(flutterPluginBinding.binaryMessenger,"de.ffuf.in_app_update/stateEvents" )
        event.setStreamHandler(this)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        event.setStreamHandler(null)
        onDetachedFromActivity()
        installStateSink = null
        appUpdateType = null
        updateResult = null
        syncInstallListener()
        appUpdateManager = null
        appUpdateInfo = null
    }

    override fun onMethodCall(call: MethodCall, result: Result) {
        when (call.method) {
            "checkForUpdate" -> checkForUpdate(result)
            "performImmediateUpdate" -> startUpdate(AppUpdateType.IMMEDIATE, result)
            "startFlexibleUpdate" -> startUpdate(AppUpdateType.FLEXIBLE, result)
            "completeFlexibleUpdate" -> completeFlexibleUpdate(result)
            else -> result.notImplemented()
        }
    }

    private fun finishUpdate(errorCode: String? = null, message: String? = null) {
        val result = updateResult ?: return
        updateResult = null
        appUpdateType = null
        syncInstallListener()
        if (errorCode == null) result.success(null) else result.error(errorCode, message, null)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_CODE_START_UPDATE || updateResult == null) return false
        when (resultCode) {
            RESULT_CANCELED -> finishUpdate("USER_DENIED_UPDATE", resultCode.toString())
            // Flexible updates finish when Play reports DOWNLOADED, not on consent.
            RESULT_OK -> if (appUpdateType == AppUpdateType.IMMEDIATE) finishUpdate()
            else -> finishUpdate("IN_APP_UPDATE_FAILED", resultCode.toString())
        }
        return true
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activityBinding = binding
        binding.addActivityResultListener(this)
        binding.activity.application.registerActivityLifecycleCallbacks(this)
    }

    override fun onDetachedFromActivityForConfigChanges() = onDetachedFromActivity()

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) =
        onAttachedToActivity(binding)

    override fun onDetachedFromActivity() {
        activityBinding?.let {
            it.removeActivityResultListener(this)
            it.activity.application.unregisterActivityLifecycleCallbacks(this)
        }
        activityBinding = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityDestroyed(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivityResumed(activity: Activity) {
        if (activity !== activityBinding?.activity || appUpdateType != AppUpdateType.IMMEDIATE) return
        val pending = updateResult ?: return
        appUpdateManager?.appUpdateInfo?.addOnSuccessListener { info ->
            if (activity === activityBinding?.activity && pending === updateResult &&
                info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
            ) {
                launchUpdate(info, activity, AppUpdateType.IMMEDIATE)
            }
        }
    }

    private fun startUpdate(type: Int, result: Result) {
        val activity = activityBinding?.activity
            ?: return result.error("REQUIRE_FOREGROUND_ACTIVITY", "No foreground activity", null)
        val info = appUpdateInfo
            ?: return result.error("REQUIRE_CHECK_FOR_UPDATE", "Call checkForUpdate first!", null)
        if (updateResult != null) {
            return result.error("IN_APP_UPDATE_FAILED", "An update is already in progress", null)
        }
        appUpdateType = type
        updateResult = result
        syncInstallListener()
        launchUpdate(info, activity, type)
    }

    private fun launchUpdate(info: AppUpdateInfo, activity: Activity, type: Int) {
        try {
            val started = updateManager().startUpdateFlowForResult(
                info, activity, AppUpdateOptions.defaultOptions(type), REQUEST_CODE_START_UPDATE
            )
            if (!started) finishUpdate("IN_APP_UPDATE_FAILED", "Update flow did not start")
        } catch (e: SendIntentException) {
            finishUpdate("IN_APP_UPDATE_FAILED", e.message)
        }
    }

    private fun completeFlexibleUpdate(result: Result) {
        if (appUpdateInfo == null) {
            return result.error("REQUIRE_CHECK_FOR_UPDATE", "Call checkForUpdate first!", null)
        }
        if (activityBinding == null) {
            return result.error("REQUIRE_FOREGROUND_ACTIVITY", "No foreground activity", null)
        }
        val manager = updateManager()
        manager.completeUpdate().addOnCompleteListener { task ->
            if (manager !== appUpdateManager) return@addOnCompleteListener
            when {
                task.isSuccessful -> result.success(null)
                task.isCanceled -> result.error("IN_APP_UPDATE_FAILED", "Installation canceled", null)
                else -> result.error("IN_APP_UPDATE_FAILED", task.exception?.message, null)
            }
        }
    }

    private fun checkForUpdate(result: Result) {
        if (activityBinding == null) {
            return result.error("REQUIRE_FOREGROUND_ACTIVITY", "No foreground activity", null)
        }

        val manager = updateManager()
        val appUpdateInfoTask = manager.appUpdateInfo

        // Checks that the platform will allow the specified type of update.
        appUpdateInfoTask.addOnSuccessListener { info ->
            if (manager !== appUpdateManager) return@addOnSuccessListener
            appUpdateInfo = info
            result.success(
                mapOf(
                    "updateAvailability" to info.updateAvailability(),
                    "immediateAllowed" to info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE),
                    "immediateAllowedPreconditions" to info.getFailedUpdatePreconditions(AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE)).map { it.toInt() }.toList(),
                    "flexibleAllowed" to info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE),
                    "flexibleAllowedPreconditions" to info.getFailedUpdatePreconditions(AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE)).map { it.toInt() }.toList(),
                    "availableVersionCode" to info.availableVersionCode(), //Nullable according to docs
                    "installStatus" to info.installStatus(),
                    "packageName" to info.packageName(),
                    "clientVersionStalenessDays" to info.clientVersionStalenessDays(), //Nullable according to docs
                    "updatePriority" to info.updatePriority()
                )
            )
        }
        appUpdateInfoTask.addOnFailureListener {
            if (manager !== appUpdateManager) return@addOnFailureListener
            result.error("TASK_FAILURE", it.message, null)
        }
    }
}
