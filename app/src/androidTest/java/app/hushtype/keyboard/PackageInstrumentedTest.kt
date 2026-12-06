package app.hushtype.keyboard

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks what the installed package declares: that the keyboard is registered and the flavors differ only in INTERNET. */
class PackageInstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun requestedPermissions(): List<String> =
        @Suppress("DEPRECATION")
        context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toList().orEmpty()

    @Test
    fun keyboardServiceIsRegisteredAsAnInputMethod() {
        val services = context.packageManager.queryIntentServices(
            Intent("android.view.InputMethod").setPackage(context.packageName),
            PackageManager.GET_META_DATA,
        )
        assertEquals(1, services.size)
        assertEquals(android.Manifest.permission.BIND_INPUT_METHOD, services[0].serviceInfo.permission)
        assertTrue(services[0].serviceInfo.exported)
    }

    @Test
    fun microphonePermissionIsDeclared() {
        assertTrue(requestedPermissions().contains(Manifest.permission.RECORD_AUDIO))
    }

    @Test
    fun internetPermissionMatchesTheBuildFlavor() {
        val hasInternet = requestedPermissions().contains(Manifest.permission.INTERNET)
        assertEquals(BuildConfig.DOWNLOADS_ENABLED, hasInternet)
    }

    @Test
    fun downloadServiceUsesTheDataSyncForegroundType() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return // service types exist from Android 10
        @Suppress("DEPRECATION")
        val info = context.packageManager.getServiceInfo(
            ComponentName(context, "androidx.work.impl.foreground.SystemForegroundService"),
            0,
        )
        assertTrue(info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC != 0)
    }
}
