package de.ffuf.in_app_update

import android.app.Activity
import android.app.Application
import android.content.Context
import com.google.android.gms.tasks.OnCompleteListener
import com.google.android.gms.tasks.OnSuccessListener
import com.google.android.gms.tasks.Task
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallState
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.InstallStatus
import io.flutter.embedding.engine.plugins.FlutterPlugin.FlutterPluginBinding
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel.EventSink
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel.Result
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*

class InstallListenerTest {
    private val binding = mock(FlutterPluginBinding::class.java)
    private val context = mock(Context::class.java)
    private val activityBinding = mock(ActivityPluginBinding::class.java)
    private val activity = mock(Activity::class.java)
    private val application = mock(Application::class.java)
    private val manager = mock(AppUpdateManager::class.java)
    private val info = mock(AppUpdateInfo::class.java)
    private val sink = mock(EventSink::class.java)
    private val plugin = InAppUpdatePlugin()
    private val factory = mockStatic(AppUpdateManagerFactory::class.java)

    @Before
    fun attach() {
        val messenger = mock(BinaryMessenger::class.java)
        `when`(binding.applicationContext).thenReturn(context)
        `when`(binding.binaryMessenger).thenReturn(messenger)
        `when`(activityBinding.activity).thenReturn(activity)
        `when`(activity.application).thenReturn(application)
        factory.`when`<AppUpdateManager> { AppUpdateManagerFactory.create(context) }
            .thenReturn(manager)
        plugin.onAttachedToEngine(binding)
        plugin.onAttachedToActivity(activityBinding)
        factory.verifyNoInteractions()
    }

    @After
    fun close() = factory.close()

    private fun call(method: String): Result {
        val result = mock(Result::class.java)
        plugin.onMethodCall(MethodCall(method, null), result)
        return result
    }

    @Suppress("UNCHECKED_CAST")
    private fun checkForUpdate() {
        val task = mock(Task::class.java) as Task<AppUpdateInfo>
        `when`(manager.appUpdateInfo).thenReturn(task)
        doAnswer {
            it.getArgument<OnSuccessListener<AppUpdateInfo>>(0).onSuccess(info)
            task
        }.`when`(task).addOnSuccessListener(any())
        call("checkForUpdate")
    }

    private fun allowFlow(started: Boolean = true) {
        `when`(manager.startUpdateFlowForResult(
            eq(info), eq(activity), any(AppUpdateOptions::class.java), anyInt()
        )).thenReturn(started)
    }

    private fun listener(): InstallStateUpdatedListener {
        val captor = ArgumentCaptor.forClass(InstallStateUpdatedListener::class.java)
        verify(manager).registerListener(captor.capture())
        return captor.value
    }

    private fun state(status: Int): InstallState {
        val state = mock(InstallState::class.java)
        `when`(state.installStatus()).thenReturn(status)
        return state
    }

    @Test
    fun observesRestoredDownloadWithoutStartingAnotherUpdate() {
        plugin.onListen(null, sink)
        checkForUpdate()
        checkForUpdate()
        val listener = listener()
        listener.onStateUpdate(state(InstallStatus.DOWNLOADED))
        verify(sink).success(InstallStatus.DOWNLOADED)
        factory.verify { AppUpdateManagerFactory.create(context) }
        plugin.onCancel(null)
        verify(manager).unregisterListener(listener)
        plugin.onListen(null, sink)
        plugin.onDetachedFromEngine(binding)
        verify(manager, times(2)).unregisterListener(listener)
    }

    @Test
    fun repeatedChecksAndRotationBalanceActivityCallbacks() {
        checkForUpdate()
        checkForUpdate()
        verify(application).registerActivityLifecycleCallbacks(plugin)
        verify(activityBinding).addActivityResultListener(plugin)
        plugin.onDetachedFromActivityForConfigChanges()
        plugin.onReattachedToActivityForConfigChanges(activityBinding)
        plugin.onDetachedFromActivity()
        plugin.onDetachedFromEngine(binding)
        verify(application, times(2)).unregisterActivityLifecycleCallbacks(plugin)
        verify(activityBinding, times(2)).removeActivityResultListener(plugin)
    }

    @Test
    fun cancelingStreamDoesNotOrphanPendingDownload() {
        checkForUpdate()
        allowFlow()
        plugin.onListen(null, sink)
        val result = call("startFlexibleUpdate")
        val listener = listener()
        plugin.onCancel(null)
        verify(manager, never()).unregisterListener(listener)
        plugin.onActivityResult(1276, Activity.RESULT_OK, null)
        verifyNoInteractions(result)
        listener.onStateUpdate(state(InstallStatus.DOWNLOADED))
        verify(result).success(null)
        verify(manager).unregisterListener(listener)
        verifyNoInteractions(sink)
    }

    @Test
    fun engineDetachDropsPendingResultAndLateEvents() {
        checkForUpdate()
        allowFlow()
        plugin.onListen(null, sink)
        val result = call("startFlexibleUpdate")
        val listener = listener()
        plugin.onDetachedFromEngine(binding)
        verify(manager).unregisterListener(listener)
        listener.onStateUpdate(state(InstallStatus.DOWNLOADED))
        verifyNoInteractions(sink, result)
    }

    @Test
    fun immediateUpdateFinishesOnActivityResultWithoutInstallListener() {
        checkForUpdate()
        allowFlow()
        val result = call("performImmediateUpdate")
        plugin.onActivityResult(1276, Activity.RESULT_OK, null)
        verify(result).success(null)
        verify(manager, never()).registerListener(any())
    }

    @Test
    fun dismissingConsentReleasesListenerAndAllowsRetry() {
        checkForUpdate()
        allowFlow()
        val result = call("startFlexibleUpdate")
        val listener = listener()
        plugin.onActivityResult(1276, Activity.RESULT_CANCELED, null)
        verify(result).error(eq("USER_DENIED_UPDATE"), anyString(), isNull())
        verify(manager).unregisterListener(listener)
        checkForUpdate()
        val retry = call("startFlexibleUpdate")
        listener.onStateUpdate(state(InstallStatus.DOWNLOADED))
        verify(retry).success(null)
        verify(manager, times(2)).unregisterListener(listener)
    }

    @Test
    fun canceledDownloadCompletesOnceEvenIfActivityResultArrivesLater() {
        checkForUpdate()
        allowFlow()
        val result = call("startFlexibleUpdate")
        val listener = listener()
        listener.onStateUpdate(state(InstallStatus.CANCELED))
        plugin.onActivityResult(1276, Activity.RESULT_CANCELED, null)
        verify(result).error(eq("USER_DENIED_UPDATE"), anyString(), isNull())
        verifyNoMoreInteractions(result)
        verify(manager).unregisterListener(listener)
    }

    @Test
    fun failedStatusWithNoErrorCodeReleasesListener() {
        checkForUpdate()
        allowFlow()
        val result = call("startFlexibleUpdate")
        val listener = listener()
        listener.onStateUpdate(state(InstallStatus.FAILED))
        verify(result).error(eq("IN_APP_UPDATE_FAILED"), anyString(), isNull())
        verify(manager).unregisterListener(listener)
    }

    @Test
    fun rejectedLaunchReleasesListener() {
        checkForUpdate()
        allowFlow(false)
        val result = call("startFlexibleUpdate")
        verify(result).error(eq("IN_APP_UPDATE_FAILED"), anyString(), isNull())
        val listener = listener()
        verify(manager).unregisterListener(listener)
    }

    @Suppress("UNCHECKED_CAST")
    private fun completeUpdate(success: Boolean, canceled: Boolean = false): Result {
        checkForUpdate()
        val task = mock(Task::class.java) as Task<Void>
        `when`(manager.completeUpdate()).thenReturn(task)
        `when`(task.isSuccessful).thenReturn(success)
        `when`(task.isCanceled).thenReturn(canceled)
        `when`(task.exception).thenReturn(Exception("failed"))
        doAnswer {
            it.getArgument<OnCompleteListener<Void>>(0).onComplete(task)
            task
        }.`when`(task).addOnCompleteListener(any())
        return call("completeFlexibleUpdate")
    }

    @Test
    fun installationReturnsSuccess() {
        verify(completeUpdate(true)).success(null)
    }

    @Test
    fun installationReturnsFailure() {
        verify(completeUpdate(false)).error("IN_APP_UPDATE_FAILED", "failed", null)
    }

    @Test
    fun installationReturnsCancellation() {
        verify(completeUpdate(false, canceled = true))
            .error("IN_APP_UPDATE_FAILED", "Installation canceled", null)
    }
}
