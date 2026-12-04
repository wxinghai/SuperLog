package com.xinghai.starlog.data

import com.xinghai.starlog.domain.Exercise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExerciseImportCodecTest {
    @Test fun importsArrayAndWrapperAndSuppliesSafeDefaults() {
        val array = ExerciseImportCodec.decode("""[{"name":"深蹲","muscle":"腿部","equipment":"杠铃"}]""")
        val wrapped = ExerciseImportCodec.decode("""{"exercises":[{"name":"平板支撑","trackingType":"TIME"}]}""")
        assertEquals("腿部", array.single().muscle)
        assertEquals("未指定", wrapped.single().equipment)
        assertEquals("TIME", wrapped.single().trackingType.name)
        assertTrue(array.single().custom)
    }

    @Test fun skipsSameIdOrEquivalentActionAndKeepsDistinctMuscleActions() {
        val existing = Exercise("existing", "深蹲", "腿部", "杠铃", "")
        val imported = ExerciseImportCodec.decode("""[
            {"id":"existing","name":"换名"},
            {"name":" 深蹲 ","muscle":"腿部","equipment":"杠铃"},
            {"name":"深蹲","muscle":"臀部","equipment":"杠铃"}
        ]""")
        val new = ExerciseImportCodec.newExercises(listOf(existing), imported)
        assertEquals(listOf("臀部"), new.map { it.muscle })
    }

    @Test fun rejectsMalformedJsonUnknownKeysAndOversizedInput() {
        listOf("{", "[{\"name\":\"x\",\"extra\":1}]", "[]").forEach { text ->
            try {
                ExerciseImportCodec.decode(text)
                throw AssertionError("Expected invalid import to fail")
            } catch (_: IllegalArgumentException) { }
        }
        try {
            ExerciseImportCodec.decode(" ".repeat(ExerciseImportCodec.MAX_DOCUMENT_CHARS + 1))
            throw AssertionError("Expected oversized import to fail")
        } catch (_: IllegalArgumentException) { }
    }
}
