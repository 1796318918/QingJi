package com.chimafok.todo.data

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidReminderTest {
    @Test fun packageCannotReceiveLegacyReminders() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("app.qingji.daily.qa", context.packageName)
        val pkg = context.packageManager.getPackageInfo(context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS)
        assertTrue(pkg.receivers.orEmpty().none { it.name.endsWith("ReminderReceiver") })
        assertTrue(pkg.requestedPermissions.orEmpty().none {
            it.endsWith("WAKE_LOCK") || it.endsWith("USE_FULL_SCREEN_INTENT")
        })
    }
}
