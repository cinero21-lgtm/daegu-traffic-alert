package com.daegu.trafficalert.data

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.daegu.trafficalert.domain.RawNewsItem
import com.daegu.trafficalert.domain.TrafficBreakingNewsFilter
import com.daegu.trafficalert.domain.VerifiedBreakingNews
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 무인증 Google News 실시간 RSS(when:1h)를 조회해
 * 대구·경북 및 현재 주행 도로의 긴급 교통 속보를 선별·중복 차단하는 수집기.
 */
object TrafficBreakingNewsFetcher {
    private const val PREFS_NAME = "traffic_breaking_news_prefs"
    private const val KEY_ENABLED = "breaking_news_voice_enabled"
    private const val KEY_SPOKEN_TITLES = "spoken_titles_csv"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun fetchVerifiedBreakingNews(
        context: Context,
        currentRoadName: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): VerifiedBreakingNews? {
        if (!isEnabled(context)) return null
        val spokenTitles = readSpokenTitles(context)
        val queries = buildList {
            add("대구 교통 사고 OR 통제 OR 정체 OR 침수 when:1h")
            val road = currentRoadName?.trim().orEmpty()
            if (road.length >= 2 && !road.contains("주행") && !road.contains("간선")) {
                add("$road 사고 OR 통제 OR 정체 when:1h")
            }
        }

        val rawItems = mutableListOf<RawNewsItem>()
        for (q in queries) {
            rawItems.addAll(fetchGoogleNewsRss(q))
        }
        return TrafficBreakingNewsFilter.selectBest(
            items = rawItems,
            currentRoadName = currentRoadName,
            alreadySpokenTitles = spokenTitles,
            nowMs = nowMs,
        )
    }

    fun markSpoken(context: Context, news: VerifiedBreakingNews) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val list = readSpokenTitles(context).toMutableList()
        list.add(0, news.cleanTitle)
        val trimmed = list.distinct().take(40)
        sp.edit().putString(KEY_SPOKEN_TITLES, trimmed.joinToString("\n")).apply()
    }

    private fun readSpokenTitles(context: Context): List<String> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SPOKEN_TITLES, "")
            .orEmpty()
        return raw.split("\n").map { it.trim() }.filter { it.isNotBlank() }
    }

    private fun fetchGoogleNewsRss(query: String): List<RawNewsItem> {
        return runCatching {
            val encoded = Uri.encode(query)
            val url = "https://news.google.com/rss/search?q=$encoded&hl=ko&gl=KR&ceid=KR:ko"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 5500
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) DaeguTrafficAlert/1.0")
            }
            val xmlText = try {
                if (conn.responseCode !in 200..299) return emptyList()
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
            parseRssItems(xmlText)
        }.getOrDefault(emptyList())
    }

    private fun parseRssItems(xmlText: String): List<RawNewsItem> {
        val out = mutableListOf<RawNewsItem>()
        val parser = Xml.newPullParser()
        parser.setInput(xmlText.reader())
        var eventType = parser.eventType
        var inItem = false
        var title = ""
        var source = ""
        var pubDate = ""
        var link = ""

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "item" -> {
                            inItem = true
                            title = ""
                            source = ""
                            pubDate = ""
                            link = ""
                        }
                        "title" -> if (inItem) title = parser.nextText().trim()
                        "source" -> if (inItem) source = parser.nextText().trim()
                        "pubDate" -> if (inItem) pubDate = parser.nextText().trim()
                        "link" -> if (inItem) link = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "item" && inItem) {
                        inItem = false
                        if (title.isNotBlank()) {
                            out.add(
                                RawNewsItem(
                                    title = title,
                                    source = source,
                                    pubEpochMs = parseRfc822(pubDate),
                                    link = link,
                                )
                            )
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return out
    }

    private fun parseRfc822(raw: String): Long? {
        val clean = raw.trim()
        if (clean.isBlank()) return null
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
        )
        for (p in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(p, Locale.US).parse(clean)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
