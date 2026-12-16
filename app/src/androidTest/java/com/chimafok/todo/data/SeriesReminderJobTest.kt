package com.chimafok.todo.data

import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SeriesReminderJobTest {
    @Test fun noLegacyJobsRegistered() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("app.qingji.daily.qa", context.packageName)
        val scheduler = context.getSystemService(JobScheduler::class.java)
        assertNull(scheduler.getPendingJob(5001))
        assertNull(scheduler.getPendingJob(5002))
    }
}
