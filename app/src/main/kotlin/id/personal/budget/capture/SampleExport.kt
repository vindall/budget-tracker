package id.personal.budget.capture

import id.personal.budget.core.SampleMasker
import id.personal.budget.data.CapturedNotification
import org.json.JSONArray
import org.json.JSONObject

fun String.toFieldMap(): Map<String, String> =
    JSONObject(this).let { json -> json.keys().asSequence().associateWith(json::getString) }

fun Map<String, String>.toFieldJson(): String = JSONObject(this as Map<*, *>).toString()

/** Builds the export file. It only ever reads the text the user approved, never the raw text. */
fun exportSamples(samples: List<CapturedNotification>): String {
    // Real notification keys can contain references, so export only which samples share one.
    val groups = samples.map { it.notificationKey }.distinct().withIndex().associate { (i, key) -> key to i + 1 }
    val items = samples.mapNotNull { sample ->
        val reviewed = sample.reviewedJson ?: return@mapNotNull null
        JSONObject()
            .put("app", sample.packageName)
            .put("sameNotificationGroup", groups[sample.notificationKey])
            .put("hasTag", sample.tag != null)
            .put("postedAt", sample.postedAt)
            .put("shownTime", sample.shownTime)
            .put("channel", sample.channelId?.let { SampleMasker.mask(it) })
            .put("category", sample.category)
            .put("flags", sample.flags)
            .put("fields", JSONObject(reviewed))
    }
    return JSONObject().put("format", 1).put("samples", JSONArray(items)).toString(2)
}
