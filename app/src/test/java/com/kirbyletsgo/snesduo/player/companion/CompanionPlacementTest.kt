package com.kirbyletsgo.snesduo.player.companion

import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.DisplayFacts
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Step
import com.kirbyletsgo.snesduo.player.companion.CompanionPlacement.Target
import org.junit.Assert.assertEquals
import org.junit.Test

class CompanionPlacementTest {
    @Test fun `game on the main display puts a presentation on the other one`() {
        assertEquals(Target.Presentation(2), CompanionPlacement.choose(0, listOf(2)))
    }

    @Test fun `game on a secondary display puts the activity on the main one`() {
        assertEquals(Target.Activity(0), CompanionPlacement.choose(2, listOf(2)))
    }

    @Test fun `another secondary display is preferred over the main one`() {
        assertEquals(Target.Presentation(2), CompanionPlacement.choose(3, listOf(3, 2)))
    }

    @Test fun `a second screen is a second public display`() {
        val main = DisplayFacts(0, presentation = false, private = false)
        assertEquals(false, CompanionPlacement.hasSecondScreen(listOf(main)))
        assertEquals(false, CompanionPlacement.hasSecondScreen(listOf(main, DisplayFacts(5, true, private = true))))
        assertEquals(true, CompanionPlacement.hasSecondScreen(listOf(main, DisplayFacts(2, true, private = false))))
    }

    @Test fun `one display means no companion`() {
        assertEquals(Target.None, CompanionPlacement.choose(0, emptyList()))
        assertEquals(Target.None, CompanionPlacement.choose(0, listOf(0)))
    }

    @Test fun `the current presentation display is kept while it is still there`() {
        val current = Target.Presentation(3)
        assertEquals(current, CompanionPlacement.choose(0, listOf(2, 3), current = current))
        assertEquals(Target.Presentation(2), CompanionPlacement.choose(0, listOf(2), current = current))
        // The game moved onto the companion's display: the companion moves.
        assertEquals(Target.Presentation(2), CompanionPlacement.choose(3, listOf(2, 3), current = current))
    }

    @Test fun `a failed target is not tried again`() {
        assertEquals(Target.None, CompanionPlacement.choose(0, listOf(2), failed = setOf(Target.Presentation(2))))
        assertEquals(
            Target.Presentation(3),
            CompanionPlacement.choose(0, listOf(2, 3), failed = setOf(Target.Presentation(2)))
        )
        assertEquals(Target.None, CompanionPlacement.choose(2, listOf(2), failed = setOf(Target.Activity(0))))
    }

    @Test fun `presentation displays come first, other public displays are a fallback, private ones never`() {
        val displays = listOf(
            DisplayFacts(0, presentation = false, private = false),
            DisplayFacts(4, presentation = false, private = false),
            DisplayFacts(5, presentation = false, private = true),
            DisplayFacts(2, presentation = true, private = false)
        )
        assertEquals(listOf(2, 0, 4), CompanionPlacement.candidates(displays))
    }

    @Test fun `display changes open, replace, close or keep the companion`() {
        val p2 = Target.Presentation(2)
        val a0 = Target.Activity(0)
        assertEquals(Step.Keep, CompanionPlacement.step(Target.None, Target.None, started = true))
        assertEquals(Step.Open(p2), CompanionPlacement.step(Target.None, p2, started = true))
        assertEquals(Step.Keep, CompanionPlacement.step(p2, p2, started = true))
        assertEquals(Step.Replace(a0), CompanionPlacement.step(p2, a0, started = true))
        assertEquals(Step.Close, CompanionPlacement.step(p2, Target.None, started = true))
    }

    @Test fun `while the game is stopped nothing new opens but a gone display still closes`() {
        val p2 = Target.Presentation(2)
        assertEquals(Step.Keep, CompanionPlacement.step(Target.None, p2, started = false))
        assertEquals(Step.Keep, CompanionPlacement.step(p2, p2, started = false))
        assertEquals(Step.Close, CompanionPlacement.step(p2, Target.Presentation(3), started = false))
        assertEquals(Step.Close, CompanionPlacement.step(p2, Target.None, started = false))
    }

    @Test fun `a target lost three times within ten seconds is given up`() {
        val retries = CompanionPlacement.Retries(max = 3, windowMs = 10_000)
        val p2 = Target.Presentation(2)
        assertEquals(false, retries.lost(p2, now = 0))
        assertEquals(false, retries.lost(p2, now = 4_000))
        assertEquals(false, retries.lost(Target.Activity(0), now = 5_000))
        assertEquals(true, retries.lost(p2, now = 9_000))
    }

    @Test fun `losses outside the window don't count and reset clears them`() {
        val retries = CompanionPlacement.Retries(max = 3, windowMs = 10_000)
        val p2 = Target.Presentation(2)
        retries.lost(p2, now = 0)
        retries.lost(p2, now = 1_000)
        assertEquals(false, retries.lost(p2, now = 10_500))
        retries.reset()
        assertEquals(false, retries.lost(p2, now = 11_000))
        assertEquals(false, retries.lost(p2, now = 11_500))
        assertEquals(true, retries.lost(p2, now = 12_000))
    }

    @Test fun `RP Duo as measured - game on display 0, bottom screen 2 is a presentation display`() {
        val duo = listOf(
            DisplayFacts(0, presentation = false, private = false), // 1920x1080, can host tasks
            DisplayFacts(2, presentation = true, private = false) // 1280x960, FLAG_PRESENTATION, can't host tasks
        )
        assertEquals(Target.Presentation(2), CompanionPlacement.choose(0, CompanionPlacement.candidates(duo)))
    }

    @Test fun `the activity target is only ever the main display, which can always host tasks`() {
        for (game in listOf(1, 2, 3)) {
            assertEquals(Target.Activity(0), CompanionPlacement.choose(game, listOf(game)))
        }
        // Main display refused (failed): no activity anywhere else.
        assertEquals(Target.None, CompanionPlacement.choose(2, listOf(2), failed = setOf(Target.Activity(0))))
    }

    @Test fun `without the activity fallback an owner on a secondary display gets only other presentations`() {
        assertEquals(Target.None, CompanionPlacement.choose(2, listOf(2), activityFallback = false))
        assertEquals(Target.Presentation(3), CompanionPlacement.choose(2, listOf(2, 3), activityFallback = false))
        assertEquals(Target.Presentation(2), CompanionPlacement.choose(0, listOf(2), activityFallback = false))
    }
}
