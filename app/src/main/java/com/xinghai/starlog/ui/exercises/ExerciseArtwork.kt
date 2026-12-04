package com.xinghai.starlog.ui.exercises

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.ui.anatomy.MuscleMap

@Composable
internal fun ExerciseArtwork(
    exercise: Exercise?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val artworkModifier = if (exercise != null) {
        modifier.testTag("exercise-artwork-${exercise.id}")
    } else {
        modifier
    }
    MuscleMap(exercise?.muscle ?: "全身", artworkModifier, compact = compact)
}
