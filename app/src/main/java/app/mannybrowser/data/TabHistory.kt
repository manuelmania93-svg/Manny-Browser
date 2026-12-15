package app.mannybrowser.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A local snapshot, separate from the rolling session that Manny uses on startup. */
data class TabHistoryEntry(
    val id: String, val savedAt: Long, val session: Session,
    val looseTabs: List<Int> = emptyList()
)

internal object TabHistoryCodec {
    fun encode(entries: List<TabHistoryEntry>): String = JSONArray().apply {
        entries.forEach { entry ->
            val snapshot = entry.session.normalized()
            put(JSONObject().put("v", 1).put("id", entry.id).put("savedAt", entry.savedAt)
                .put("current", snapshot.current)
                .put("looseTabs", JSONArray(entry.looseTabs.filter { it in snapshot.tabs.indices }.distinct()))
                .put("tabs", JSONArray().apply {
                    snapshot.tabs.forEach { tab ->
                        put(JSONObject().put("url", tab.url ?: JSONObject.NULL).put("title", tab.title))
                    }
                }).put("groups", JSONArray().apply {
                    snapshot.groups.forEach { group ->
                        put(JSONObject().put("name", group.name).put("color", group.colorIndex)
                            .put("members", JSONArray(group.members)))
                    }
                }))
        }
    }.toString()

    fun decode(raw: String): List<TabHistoryEntry> {
        val records = runCatching { JSONArray(raw) }.getOrElse { return emptyList() }
        return (0 until records.length()).mapNotNull { i ->
            runCatching {
                val record = records.getJSONObject(i)
                require(record.getInt("v") == 1)
                val id = record.getString("id").also { require(it.isNotBlank()) }
                val tabs = record.getJSONArray("tabs").let { array ->
                    (0 until array.length()).map { index ->
                        val tab = array.getJSONObject(index)
                        SessionTab(if (tab.isNull("url")) null else tab.getString("url"), tab.optString("title"))
                    }
                }
                require(tabs.isNotEmpty())
                val groups = record.getJSONArray("groups").let { array ->
                    (0 until array.length()).map { index ->
                        val group = array.getJSONObject(index)
                        val members = group.getJSONArray("members")
                        SessionGroup(group.getString("name"), group.getInt("color"),
                            (0 until members.length()).map { members.getInt(it) })
                    }
                }
                val loose = record.optJSONArray("looseTabs")?.let { array ->
                    (0 until array.length()).map { array.optInt(it, -1) }.filter { it in tabs.indices }.distinct()
                }.orEmpty()
                TabHistoryEntry(id, record.getLong("savedAt"),
                    Session(tabs, groups, record.getInt("current")).normalized(), loose)
            }.getOrNull()
        }.distinctBy { it.id }.sortedByDescending { it.savedAt }
    }
}

class TabHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("manny_tab_history", Context.MODE_PRIVATE)

    fun entries(): List<TabHistoryEntry> = TabHistoryCodec.decode(prefs.getString("entries", "[]") ?: "[]")

    fun delete(id: String): Boolean {
        val current = entries()
        if (current.none { it.id == id }) return true
        return write(current.filterNot { it.id == id })
    }

    /** Accepts a snapshot explicitly; no lifecycle or capture trigger is installed here. */
    internal fun add(entry: TabHistoryEntry): Boolean {
        if (entry.id.isBlank() || entry.session.tabs.isEmpty()) return false
        return write(listOf(entry) + entries().filterNot { it.id == entry.id })
    }

    private fun write(entries: List<TabHistoryEntry>): Boolean =
        prefs.edit().putString("entries", TabHistoryCodec.encode(entries)).commit()
}
