package com.lmerynda.shoppinglist.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergeTest {
    @Test fun pushAnswerReplacesAnUnchangedRow() {
        assertEquals(Apply.REPLACE, afterPush(sentRev = 3, localRev = 3, gone = false, deleted = false))
    }

    @Test fun anEditMadeDuringThePushIsKept() {
        assertEquals(Apply.KEEP_LOCAL, afterPush(sentRev = 3, localRev = 4, gone = false, deleted = false))
        assertEquals(Apply.KEEP_LOCAL, afterPush(sentRev = 3, localRev = 4, gone = false, deleted = true))
    }

    @Test fun goneWinsEvenOverAnEditInFlight() {
        assertEquals(Apply.DELETE, afterPush(sentRev = 3, localRev = 3, gone = true, deleted = false))
        assertEquals(Apply.DELETE, afterPush(sentRev = 3, localRev = 9, gone = true, deleted = false))
    }

    @Test fun aTombstoneAnswerDeletes() {
        assertEquals(Apply.DELETE, afterPush(sentRev = 1, localRev = 1, gone = false, deleted = true))
    }

    @Test fun aRowThatLeftTheDeviceStaysGone() {
        assertEquals(Apply.KEEP_LOCAL, afterPush(sentRev = 1, localRev = null, gone = false, deleted = false))
    }

    @Test fun pullSkipsDirtyRowsAndAppliesTombstones() {
        assertEquals(Apply.KEEP_LOCAL, afterPull(localDirty = true, deleted = false))
        assertEquals(Apply.KEEP_LOCAL, afterPull(localDirty = true, deleted = true))
        assertEquals(Apply.DELETE, afterPull(localDirty = false, deleted = true))
        assertEquals(Apply.REPLACE, afterPull(localDirty = false, deleted = false))
    }

    @Test fun shareEmailsAreNormalizedLikeTheServer() {
        assertEquals(listOf("a@example.com", "b@example.com"), normalizeShareEmails(listOf(" B@Example.com ", "a@example.com", "b@example.com", "")))
        assertEquals(emptyList<String>(), normalizeShareEmails(emptyList()))
    }

    /** The same verdicts as the server's `z.email()` (checked with zod 4.6.7), so nothing typed here is refused there. */
    @Test fun emailPlausibilityMatchesTheServer() {
        for (good in listOf("wife@example.com", " ANA@EXAMPLE.COM ", "a.b+c@x.io", "ana@example.co", "o'neil@example.com")) {
            assertTrue(good, isPlausibleEmail(good))
        }
        val bad = listOf(
            "", "wife", "wife@example", "a b@example.com", "ana@example.c", "a..b@x.io", ".a@x.io", "ana@ex_ample.com",
            "jabłka@x.pl", "żona@przykład.pl", "a@" + "b".repeat(250) + ".com",
        )
        for (address in bad) assertFalse(address, isPlausibleEmail(address))
    }

    @Test fun aListPushesOnlyAddressesTheServerAccepts() {
        val list = com.lmerynda.shoppinglist.db.ListEntity(
            "id", "Weekend", null, null, "2026-11-26T10:00:00.000Z", deleted = false, dirty = true, localRev = 1,
            sharedWith = """["ana@example.com","ana@example.c"]""",
        )
        assertEquals(listOf("ana@example.com"), list.toPush().shareEmails)
    }

    @Test fun backoffDoublesAndCaps() {
        assertEquals(0L, backoffMillis(0))
        assertEquals(0L, backoffMillis(-1))
        assertEquals(1_000L, backoffMillis(1))
        assertEquals(2_000L, backoffMillis(2))
        assertEquals(16_000L, backoffMillis(5))
        assertEquals(30_000L, backoffMillis(6))
        assertEquals(30_000L, backoffMillis(1_000))
    }
}
