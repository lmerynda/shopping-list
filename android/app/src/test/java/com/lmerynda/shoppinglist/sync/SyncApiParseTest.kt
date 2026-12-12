package com.lmerynda.shoppinglist.sync

import com.lmerynda.shoppinglist.domain.SCAN_QUANTITY_MAX
import com.lmerynda.shoppinglist.domain.ScannedItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncApiParseTest {
    private val listJson = """{"id":"5ce9ed0a-edf9-43eb-adf7-72f713d1b77e","name":"Żabka","ownerId":12,"ownerName":"Łukasz","createdAt":"2026-11-26T04:15:30.462Z","deleted":false,"version":3,"shareEmails":["żona@example.com","ana@example.com"]}"""
    private val itemJson = """{"id":"2f3e3281-8687-4547-ba1d-ac6861c08c2d","listId":"5ce9ed0a-edf9-43eb-adf7-72f713d1b77e","name":"Jabłka","normalizedName":"jabłka","categoryKey":"other","status":"completed","createdAt":"2026-11-26T04:15:30.462Z","updatedAt":"2026-11-26T04:16:00.000Z","completedAt":"2026-11-26T04:16:00.000Z","deleted":true,"version":4}"""

    @Test fun parsesAPushAnswerWithRowsAndGone() {
        val answer = SyncApi.parsePushAnswer(JSONObject("""{"lists":[$listJson,{"id":"a","gone":true}],"items":[$itemJson]}"""))
        val list = answer.lists[0] as Answer.Row
        assertEquals("Żabka", list.row.name)
        assertEquals(12L, list.row.ownerId)
        assertEquals("Łukasz", list.row.ownerName)
        assertEquals(listOf("żona@example.com", "ana@example.com"), list.row.shareEmails)
        assertEquals(Answer.Gone("a"), answer.lists[1])
        val item = (answer.items[0] as Answer.Row).row
        assertEquals("Jabłka", item.name)
        assertEquals(true, item.deleted)
        assertEquals("2026-11-26T04:16:00.000Z", item.completedAt)
    }

    @Test fun parsesABetterScanAnswer() {
        val items = SyncApi.parseScanAnswer(
            JSONObject("""{"items":[{"name":"MĄKA","quantity":1},{"name":" JAJKA ","quantity":2},{"name":"   ","quantity":1},{"name":"Łosoś","quantity":0},{"name":"CUKIER","quantity":500}]}"""),
        )
        assertEquals(
            listOf(ScannedItem("MĄKA", 1), ScannedItem("JAJKA", 2), ScannedItem("Łosoś", 1), ScannedItem("CUKIER", SCAN_QUANTITY_MAX)),
            items,
        )
        assertEquals(emptyList<ScannedItem>(), SyncApi.parseScanAnswer(JSONObject("""{"items":[]}""")))
    }

    @Test fun parsesAnEmptyChangesPage() {
        val changes = SyncApi.parseChanges(JSONObject("""{"cursor":0,"hasMore":false,"lists":[],"items":[]}"""))
        assertEquals(Changes(0, false, emptyList(), emptyList()), changes)
    }

    @Test fun parsesLargeCursorsAndNullCompletedAt() {
        val active = itemJson.replace("\"completedAt\":\"2026-11-26T04:16:00.000Z\"", "\"completedAt\":null")
        val changes = SyncApi.parseChanges(JSONObject("""{"cursor":9007199254740991,"hasMore":true,"lists":[$listJson],"items":[$active]}"""))
        assertEquals(9007199254740991L, changes.cursor)
        assertEquals(true, changes.hasMore)
        assertNull(changes.items[0].completedAt)
    }

    @Test fun parsesASessionPayload() {
        val account = SyncApi.parseAccount(JSONObject("""{"user":{"id":7,"email":"a@example.com","displayName":"Zoë"},"defaultShareEmails":["b@example.com","c@example.com"]}"""))
        assertEquals(Account(7, "a@example.com", "Zoë", listOf("b@example.com", "c@example.com")), account)
    }

    @Test fun webSocketUrlFollowsTheApiScheme() {
        assertEquals("ws://127.0.0.1:4000/ws?token=t", SyncApi("http://127.0.0.1:4000").webSocketUrl("t"))
        assertEquals("wss://api.example.com/ws?token=t", SyncApi("https://api.example.com").webSocketUrl("t"))
    }
}
