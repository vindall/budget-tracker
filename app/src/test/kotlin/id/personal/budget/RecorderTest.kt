package id.personal.budget

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import id.personal.budget.capture.NotificationRecorderService
import id.personal.budget.capture.exportSamples
import id.personal.budget.capture.toFieldJson
import id.personal.budget.capture.toFieldMap
import id.personal.budget.core.SampleMasker
import id.personal.budget.data.MonitoredApp
import id.personal.budget.data.SettingNames
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Notification texts here are made up. They are not real bank wording. */
@RunWith(RobolectricTestRunner::class)
class RecorderTest {
    private val app get() = RuntimeEnvironment.getApplication() as BudgetApp
    private val service by lazy { Robolectric.buildService(NotificationRecorderService::class.java).create().get() }

    @Suppress("DEPRECATION")
    private fun post(packageName: String, text: String, time: Long) {
        val notification = Notification.Builder(app, "channel").setContentTitle("Contoh").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info).build()
        service.onNotificationPosted(
            StatusBarNotification(packageName, packageName, 1, null, 10001, 1, 0, notification, Process.myUserHandle(), time),
        )
        Thread.sleep(300) // The service saves in the background.
    }

    private fun captured() = runBlocking { app.database.recorder().captured().first() }

    @Test fun `records only chosen apps, never OTPs, and exports only masked text`() {
        val dao = app.database.recorder()
        runBlocking { dao.monitor(MonitoredApp("bank", "Test Bank")) }
        post("other", "Rp1.000", 1)
        post("bank", "Kode OTP 123456", 2)
        assertTrue(captured().isEmpty())
        assertEquals("1", runBlocking { dao.setting(SettingNames.DISCARDED_OTPS).first() })

        val text = "Bayar Rp45.000 di Toko. Rek 1234567890. Saldo Rp1.234.567"
        post("bank", text, 3)
        post("bank", text, 3) // Redelivered by Android after reconnecting.
        assertEquals(1, captured().size)
        post("bank", text, 5_000) // A second genuine purchase.
        assertEquals(2, captured().size)

        val sample = captured().first()
        assertEquals("""{"format":1,"samples":[]}""", exportSamples(captured()).filterNot(Char::isWhitespace))
        val masked = sample.fieldsJson.toFieldMap().mapValues { SampleMasker.mask(it.value) }.toFieldJson()
        val file = exportSamples(listOf(sample.copy(reviewedJson = masked)))
        assertTrue(file.contains("Rp45.000 di Toko"))
        assertFalse(file.contains("1234567890") || file.contains("1.234.567"))
    }
}
