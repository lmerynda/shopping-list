package com.lmerynda.shoppinglist.domain

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

const val LIST_NAME_MAX = 80
const val ITEM_NAME_MAX = 120

/** The trimmed list name, or null when it is empty or longer than [LIST_NAME_MAX]. */
fun validListName(raw: String): String? = jsTrim(raw).takeIf { it.length in 1..LIST_NAME_MAX }

/** The trimmed item name, or null when it is empty or longer than [ITEM_NAME_MAX]. */
fun validItemName(raw: String): String? = jsTrim(raw).takeIf { it.length in 1..ITEM_NAME_MAX }

private val ISO_MILLIS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

/** `new Date().toISOString()`: UTC with milliseconds, e.g. 2026-11-25T10:00:00.000Z. */
fun isoTimestamp(instant: Instant): String = ISO_MILLIS.format(instant)
