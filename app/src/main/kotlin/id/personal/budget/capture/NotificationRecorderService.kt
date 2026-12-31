package id.personal.budget.capture

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import id.personal.budget.budgetApp
import id.personal.budget.core.OtpFilter
import id.personal.budget.data.CapturedNotification
import id.personal.budget.data.SettingNames
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Android starts and connects this service itself once the user grants notification access, even when
 * the app is closed. It calls [onNotificationPosted] for every notification from every app.
 */
class NotificationRecorderService : NotificationListenerService() {

    override fun onListenerConnected() {
        connectedState.value = true
        budgetApp.deleteExpiredNotifications()
        // Pick up anything still on screen that arrived while we were disconnected.
        activeNotifications?.forEach(::record)
    }

    override fun onListenerDisconnected() {
        connectedState.value = false
        requestReconnect(this)
    }

    override fun onDestroy() {
        connectedState.value = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = record(sbn)

    private fun record(sbn: StatusBarNotification) {
        val dao = budgetApp.database.recorder()
        budgetApp.scope.launch {
            // Checked before the content is read, so other apps' notifications are never looked at.
            val app = dao.monitoredApp(sbn.packageName) ?: return@launch
            val notification = sbn.notification
            val fields = readFields(notification)
            if (fields.isEmpty()) return@launch
            if (OtpFilter.isOtp(fields.values.joinToString("\n"))) {
                dao.increment(SettingNames.DISCARDED_OTPS)
                return@launch
            }
            dao.insert(
                CapturedNotification(
                    packageName = sbn.packageName,
                    appLabel = app.label,
                    notificationKey = sbn.key,
                    androidId = sbn.id,
                    tag = sbn.tag,
                    postedAt = sbn.postTime,
                    shownTime = notification.`when`,
                    channelId = notification.channelId,
                    category = notification.category,
                    flags = notification.flags,
                    fieldsJson = JSONObject(fields as Map<*, *>).toString(),
                ),
            )
        }
    }

    companion object {
        private val connectedState = MutableStateFlow(false)
        val connected = connectedState.asStateFlow()

        fun component(context: Context) = ComponentName(context, NotificationRecorderService::class.java)

        fun requestReconnect(context: Context) = requestRebind(component(context))

        internal fun readFields(notification: Notification): Map<String, String> {
            val extras = notification.extras
            return buildMap {
                fun add(name: String, value: CharSequence?) {
                    if (!value.isNullOrBlank()) put(name, value.toString())
                }
                add("title", extras.getCharSequence(Notification.EXTRA_TITLE))
                add("titleBig", extras.getCharSequence(Notification.EXTRA_TITLE_BIG))
                add("text", extras.getCharSequence(Notification.EXTRA_TEXT))
                add("bigText", extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
                add("subText", extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
                add("summaryText", extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT))
                add("infoText", extras.getCharSequence(Notification.EXTRA_INFO_TEXT))
                add("lines", extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n"))
                add("messages", readMessages(extras))
                add("ticker", notification.tickerText)
            }
        }

        private fun readMessages(extras: Bundle): String? =
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
                ?.let(Notification.MessagingStyle.Message::getMessagesFromBundleArray)
                ?.mapNotNull { it.text }
                ?.joinToString("\n")
    }
}
