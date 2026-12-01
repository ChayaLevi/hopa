package com.hopa.app.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.hopa.app.HopaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Listens only for the apps the person opted in.
 *
 * The digest keeps the package, the app name, the title, the time and the action
 * labels; the body is never read or stored. A notification from an app that is
 * not opted in is dropped without touching the file.
 */
class HopaNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val container = (application as? HopaApplication)?.container ?: return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val allowed = runCatching {
                container.settings.settings.first().notificationApps
            }.getOrDefault(emptySet())
            if (posted.packageName !in allowed) {
                return@launch
            }
            val notification = posted.notification ?: return@launch
            val title = notification.extras
                ?.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()
                ?.trim()
                .orEmpty()
            if (title.isBlank()) {
                return@launch
            }
            val app = runCatching {
                val info = packageManager.getApplicationInfo(posted.packageName, 0)
                packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(posted.packageName)
            val actions = notification.actions
                ?.mapNotNull { it.title?.toString()?.trim()?.takeIf { label -> label.isNotEmpty() } }
                .orEmpty()
            container.notifications.record(
                packageName = posted.packageName,
                app = app,
                title = title,
                postedAt = posted.postTime,
                actions = actions,
                key = posted.key,
            )
        }
    }
}
