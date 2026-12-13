package com.reelspro.core

import kotlin.math.roundToInt

/** One rule of the reel check. [points] earned out of [max]. */
data class ReelCheck(val id: CheckId, val points: Int, val max: Int, val value: Long = 0L) {
    val passed: Boolean get() = points == max
}

enum class CheckId { LENGTH, VERTICAL, HOOK, CAPTIONS, PACING, SOUND, DEAD_AIR }

data class ReelReview(val score: Int, val checks: List<ReelCheck>)

/**
 * A rule-based check of a reel (no AI and nothing uploaded): length, vertical frame, a hook in
 * the first seconds, captions, pacing, sound and pauses. The rules follow common advice for short
 * vertical video; they can't predict views.
 */
object ReelReviewer {
    const val HOOK_MS = 3_000L

    /** [silentShare] is the share of the reel that is pause (0..1), or null when not measured. */
    fun review(t: Timeline, silentShare: Float?): ReelReview {
        val total = t.totalMs
        val checks = ArrayList<ReelCheck>()
        checks += ReelCheck(CheckId.LENGTH, when {
            total in 7_000L..60_000L -> 20
            total in 60_001L..90_000L -> 10
            total in 3_000L until 7_000L -> 8
            else -> 0
        }, 20, total)
        checks += ReelCheck(CheckId.VERTICAL, if (t.ratio < 0.6f) 15 else if (t.ratio < 0.85f) 8 else 0, 15)
        val starts = t.starts
        val textEarly = t.texts.any { it.startMs < HOOK_MS }
        val cutEarly = starts.drop(1).any { it in 1 until HOOK_MS }
        checks += ReelCheck(CheckId.HOOK, if (textEarly) 15 else if (cutEarly) 8 else 0, 15)
        checks += ReelCheck(CheckId.CAPTIONS, if (t.texts.any { it.caption }) 15 else 0, 15)
        val avg = if (t.clips.isEmpty()) 0L else total / t.clips.size
        checks += ReelCheck(CheckId.PACING, when {
            avg <= 5_000L -> 15
            avg <= 8_000L -> 8
            else -> 0
        }, 15, avg)
        val sound = t.audios.isNotEmpty() || t.clips.any { it.hasAudio && it.volume > 0f && !it.isImage }
        checks += ReelCheck(CheckId.SOUND, if (sound) 10 else 0, 10)
        if (silentShare != null) {
            val pct = (silentShare * 100).roundToInt()
            checks += ReelCheck(CheckId.DEAD_AIR, if (pct <= 15) 10 else if (pct <= 30) 5 else 0, 10, pct.toLong())
        }
        val score = (checks.sumOf { it.points } * 100f / checks.sumOf { it.max }).roundToInt()
        return ReelReview(score, checks)
    }
}

/** Title and hashtag ideas from the words said or written in the reel (simple word counts). */
object ContentIdeas {
    private val stop = setOf(
        // Arabic, including common Egyptian words
        "في", "من", "على", "الى", "إلى", "عن", "مع", "ده", "دي", "دا", "اللي", "الي", "التي", "الذي", "هو", "هي", "انا", "أنا",
        "احنا", "إحنا", "انت", "إنت", "انتو", "هما", "هم", "كان", "كانت", "يكون", "لما", "لو", "او", "أو", "ثم", "بس", "كده", "كدا",
        "مش", "لا", "ما", "مثل", "زي", "كل", "يعني", "عشان", "علشان", "لان", "لأن", "ان", "أن", "إن", "اي", "أي", "ايه", "إيه",
        "هذا", "هذه", "ذلك", "تلك", "هنا", "هناك", "بعد", "قبل", "حتى", "لكن", "بقى", "خلاص", "طيب", "اه", "آه", "يا", "و", "ف",
        "اللى", "عند", "عايز", "عاوز", "حاجة", "حاجه", "اوي", "أوي", "جدا", "جداً", "برضه", "كمان", "لسه", "دلوقتي", "النهارده",
        // English
        "the", "a", "an", "and", "or", "but", "to", "of", "in", "on", "for", "with", "is", "are", "was", "were", "be", "it", "this",
        "that", "i", "you", "he", "she", "we", "they", "my", "your", "so", "just", "like", "do", "not", "at", "as", "have", "has",
    )

    /** The most used meaningful words, most used first. */
    fun keywords(text: String, count: Int = 6): List<String> {
        val words = Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase()).map { it.value }
            .filter { it.length >= 3 && it !in stop && !it.all(Char::isDigit) }
            .toList()
        val firstSeen = HashMap<String, Int>()
        words.forEachIndexed { i, w -> firstSeen.putIfAbsent(w, i) }
        return words.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { firstSeen[it.key] })
            .take(count).map { it.key }
    }

    fun hashtags(keywords: List<String>, extra: List<String>): List<String> =
        (keywords + extra).map { "#" + it.replace(Regex("\\s+"), "_") }.distinct()

    /** Title ideas: the first sentence said, and the top keywords together. */
    fun titles(lines: List<String>, keywords: List<String>): List<String> {
        val out = ArrayList<String>()
        lines.firstOrNull { it.split(" ").size >= 3 }?.let { out += it.trim().take(70) }
        if (keywords.size >= 2) out += keywords.take(3).joinToString(" ")
        return out.distinct()
    }
}
