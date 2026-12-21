package com.daegu.trafficalert.domain

data class RawNewsItem(
    val title: String,
    val source: String,
    val pubEpochMs: Long?,
    val link: String = "",
)

data class VerifiedBreakingNews(
    val dedupKey: String,
    val cleanTitle: String,
    val source: String,
    val matchedKeyword: String,
    val narrationScript: String,
    val pubEpochMs: Long,
)

/**
 * 이동 중 실시간 교통 속보 뉴스 필터 & 2문장 아나운서 브리핑 생성기.
 * 1) 발행 45분 이내 속보만 허용 (과거 기사 차단)
 * 2) 대구/경북 또는 현재 주행 도로명 관련 기사만 허용
 * 3) 실제 주행 영향 키워드 필수 + 비실시간/후속 기사(재판·캠페인·통계 등) 차단
 * 4) 토큰 유사도(Jaccard >= 0.45)로 동일 사건 중복 발화 방지 (사건당 1회)
 */
object TrafficBreakingNewsFilter {
    const val MAX_NEWS_AGE_MS = 45L * 60_000L
    const val MAX_FUTURE_TOLERANCE_MS = 5L * 60_000L
    const val DUPLICATE_JACCARD_THRESHOLD = 0.45

    private val regionOrRoadKeywords = listOf(
        "대구", "경북", "신천대로", "신천동로", "달구벌대로", "동대구로", "앞산순환",
        "범안로", "팔공로", "대구외곽순환", "경부고속", "중앙고속", "중부내륙",
        "광주대구", "성서", "칠곡", "수성", "반월당", "동대구", "서대구", "북대구", "남대구",
    )

    private val impactKeywords = listOf(
        "속보", "전면 통제", "전면통제", "차로 통제", "부분 통제", "도로 통제",
        "추돌", "충돌", "전복", "화재", "침수", "싱크홀", "결빙", "블랙아이스",
        "대규모 정체", "극심 정체", "도로 마비", "교통사고", "우회",
    )

    private val blacklistKeywords = listOf(
        "재판", "구속", "선고", "항소", "검찰", "경찰청장", "캠페인", "개통 예정",
        "착공", "추진", "인터뷰", "통계", "어제", "지난", "예산", "국회", "공모",
        "분양", "부동산", "주식", "주가", "수상", "기념식",
    )

    fun cleanHeadline(rawTitle: String): String {
        return rawTitle
            .substringBeforeLast(" - ")
            .replace(Regex("""\[[^\]]*]"""), " ")
            .replace(Regex("""\([^)]*\)"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    fun tokenize(text: String): Set<String> {
        return text
            .lowercase()
            .replace(Regex("""[^0-9a-z가-힣\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 }
            .toSet()
    }

    fun jaccardSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.intersect(b).size.toDouble()
        val union = a.union(b).size.toDouble()
        return if (union <= 0.0) 0.0 else inter / union
    }

    fun selectBest(
        items: List<RawNewsItem>,
        currentRoadName: String?,
        alreadySpokenTitles: Collection<String>,
        nowMs: Long,
    ): VerifiedBreakingNews? {
        val spokenTokenSets = alreadySpokenTitles.map { tokenize(cleanHeadline(it)) }.filter { it.isNotEmpty() }
        val roadHint = currentRoadName?.trim().orEmpty()

        val candidates = items.mapNotNull { item ->
            val pub = item.pubEpochMs ?: return@mapNotNull null
            val ageMs = nowMs - pub
            if (ageMs < -MAX_FUTURE_TOLERANCE_MS || ageMs > MAX_NEWS_AGE_MS) return@mapNotNull null

            val raw = item.title.trim()
            if (raw.length < 8) return@mapNotNull null
            if (blacklistKeywords.any { raw.contains(it) }) return@mapNotNull null

            val clean = cleanHeadline(raw)
            if (clean.length < 8) return@mapNotNull null

            val matchedImpact = impactKeywords.firstOrNull { raw.contains(it) } ?: return@mapNotNull null
            val matchesRoad = roadHint.length >= 2 && raw.contains(roadHint)
            val matchesRegion = regionOrRoadKeywords.any { raw.contains(it) }
            if (!matchesRoad && !matchesRegion) return@mapNotNull null

            val tokens = tokenize(clean)
            if (spokenTokenSets.any { jaccardSimilarity(tokens, it) >= DUPLICATE_JACCARD_THRESHOLD }) {
                return@mapNotNull null
            }

            var priority = 0
            if (matchesRoad) priority += 100
            if (raw.contains("속보") || raw.contains("전면")) priority += 40
            if (raw.contains("통제") || raw.contains("추돌") || raw.contains("화재") || raw.contains("침수")) priority += 30

            val script = "실시간 교통 속보입니다. ${clean} 관련 보도가 들어왔습니다. 해당 구간 이동 시 안전 운전과 우회를 검토하세요."
            val key = "news_${tokens.sorted().take(4).joinToString("_")}"
            VerifiedBreakingNews(
                dedupKey = key,
                cleanTitle = clean,
                source = item.source.ifBlank { "실시간 속보" },
                matchedKeyword = matchedImpact,
                narrationScript = script,
                pubEpochMs = pub,
            ) to priority
        }

        return candidates
            .sortedWith(compareByDescending<Pair<VerifiedBreakingNews, Int>> { it.second }.thenByDescending { it.first.pubEpochMs })
            .firstOrNull()?.first
    }
}
