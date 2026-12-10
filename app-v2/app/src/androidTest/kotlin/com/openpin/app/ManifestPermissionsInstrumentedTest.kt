package com.openpin.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pairing and link services cannot work if the merged manifest drops a
 * permission. This guards the two sets that are easy to lose in a library
 * manifest merge.
 */
@RunWith(AndroidJUnit4::class)
class ManifestPermissionsInstrumentedTest {

    @Test
    fun bluetoothAndConnectedDevicePermissionsAreDeclared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        val requested = info.requestedPermissions?.toSet().orEmpty()

        assertTrue(requested.contains(Manifest.permission.BLUETOOTH_SCAN))
        assertTrue(requested.contains(Manifest.permission.BLUETOOTH_CONNECT))
        assertTrue(
            requested.contains("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE")
        )
        assertTrue(requested.contains(Manifest.permission.RECEIVE_BOOT_COMPLETED))
        assertTrue(requested.contains(Manifest.permission.POST_NOTIFICATIONS))
    }
}
