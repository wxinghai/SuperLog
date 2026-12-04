package com.xinghai.starlog.ui.workout

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkoutNumberPadTest {
    @Test fun firstDigitReplacesExistingValueAndContinuedDigitsAppend() {
        assertEquals("5", workoutNumberInput("12.5", "5", WorkoutNumberKind.Weight, replace = true))
        assertEquals("12.55", workoutNumberInput("12.5", "5", WorkoutNumberKind.Weight, replace = false))
    }

    @Test fun decimalPointIsOnlyAvailableOnceForWeight() {
        assertEquals("0.", workoutNumberInput("", ".", WorkoutNumberKind.Weight, replace = false))
        assertEquals("12.5", workoutNumberInput("12.5", ".", WorkoutNumberKind.Weight, replace = false))
        assertEquals("12", workoutNumberInput("12", ".", WorkoutNumberKind.Reps, replace = false))
    }

    @Test fun deleteRemovesOneCharacterAndInputLengthIsBounded() {
        assertEquals("12.", workoutNumberInput("12.5", "delete", WorkoutNumberKind.Weight, replace = false))
        assertEquals("123456789012", workoutNumberInput("12345678901", "2", WorkoutNumberKind.Weight, replace = false))
        assertEquals("123456789012", workoutNumberInput("12345678901", "2", WorkoutNumberKind.Reps, replace = false))
    }

    @Test fun clearKeyEmptiesTheCurrentDraft() {
        assertEquals("", workoutNumberInput("82.5", "clear", WorkoutNumberKind.Weight, replace = false))
    }
}
