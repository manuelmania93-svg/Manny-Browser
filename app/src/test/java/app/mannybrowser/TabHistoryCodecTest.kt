package app.mannybrowser

import app.mannybrowser.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TabHistoryCodecTest {
    private val session = Session(
        listOf(SessionTab("https://example.test/a", "Fixture A"), SessionTab(null, ""),
            SessionTab("https://example.test/c", "Fixture C")),
        listOf(SessionGroup("Fixture group", 2, listOf(2, 0))),
        1
    )

    @Test fun keepsOrderActiveTabAndGroupMembershipAfterRoundTrip() {
        val entry = TabHistoryEntry("fixture", 10L, session, looseTabs = listOf(1))
        assertEquals(listOf(entry), TabHistoryCodec.decode(TabHistoryCodec.encode(listOf(entry))))
    }

    @Test fun skipsBadRowsAndSortsValidEntriesNewestFirst() {
        val older = TabHistoryEntry("older", 10L, session)
        val newer = TabHistoryEntry("newer", 20L, session)
        val json = JSONArray(TabHistoryCodec.encode(listOf(older, newer))).put(JSONObject().put("v", 2))
        assertEquals(listOf(newer, older), TabHistoryCodec.decode(json.toString()))
    }
}
