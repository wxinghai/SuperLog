package com.xinghai.starlog.data

private val wordBoundaries = Regex("[^\\p{L}\\p{N}]+")
private val hanSegments = Regex("\\p{IsHan}+|[^\\p{IsHan}]+")

internal fun memorySearchTerms(content: String): String = content.lowercase().split(wordBoundaries)
    .asSequence().filter(String::isNotEmpty)
    .flatMap { word -> hanSegments.findAll(word).map { it.value } }
    .flatMap { word ->
        if (word.first().code in 0x3400..0x9FFF || word.first().code in 0xF900..0xFAFF) {
            word.windowed(2, 1).ifEmpty { listOf(word) }
        } else listOf(word)
    }
    .distinct().joinToString(" ")
