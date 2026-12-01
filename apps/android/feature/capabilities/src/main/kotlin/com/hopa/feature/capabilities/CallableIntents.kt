package com.hopa.feature.capabilities

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Which of the intents HOPA is allowed to see actually resolve to this app.
 * Android does not expose another app's manifest, so the list is a probe of the
 * standard intents declared in our `<queries>`; the label is what the person
 * can trigger, the value is the activity that answers it.
 */
object CallableIntents {
    fun probe(context: Context, packageName: String): List<Pair<String, String>> {
        val manager = context.packageManager
        val probes = buildList {
            manager.getLaunchIntentForPackage(packageName)?.let { add("Launch" to it) }
            add("Open https" to Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")))
            add(
                "Share text" to Intent(Intent.ACTION_SEND).setType("text/plain"),
            )
            add(
                "Share image" to Intent(Intent.ACTION_SEND).setType("image/*"),
            )
            add(
                "Send SMS" to Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:12345")),
            )
            add("Dial" to Intent(Intent.ACTION_DIAL, Uri.parse("tel:12345")))
            add(
                "Add event" to Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.item/event"),
            )
            add("Take photo" to Intent("android.media.action.IMAGE_CAPTURE"))
            add(
                "Pick image" to Intent(Intent.ACTION_GET_CONTENT).setType("image/*"),
            )
            add(
                "Open document" to Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"),
            )
            add("Play from search" to Intent("android.intent.action.MEDIA_PLAY_FROM_SEARCH"))
        }
        return probes.mapNotNull { (label, intent) ->
            val resolved = runCatching {
                manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    .firstOrNull { it.activityInfo?.packageName == packageName }
            }.getOrNull() ?: return@mapNotNull null
            label to resolved.activityInfo.name.substringAfterLast('.')
        }
    }
}
