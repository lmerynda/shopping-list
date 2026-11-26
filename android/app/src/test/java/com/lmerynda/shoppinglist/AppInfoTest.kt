package com.lmerynda.shoppinglist

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AppInfoTest {
    @Test
    fun titleIsGroceries() {
        assertEquals("Groceries", AppInfo.TITLE)
    }

    @Test
    fun realOrgJsonIsOnTheTestClasspath() {
        assertEquals("Mleko ż", JSONObject("""{"name":"Mleko ż"}""").getString("name"))
    }
}
