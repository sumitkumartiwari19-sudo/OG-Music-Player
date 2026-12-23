package com.skt.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.skt.music.redesign.LockPermFlowState
import com.skt.music.redesign.LockPermStep
import com.skt.music.redesign.LockScreenPermissionFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LockScreenPermissionFlowTest {

    private val ctx: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        LockScreenPermissionFlow.reset()
    }

    @After
    fun tearDown() {
        LockScreenPermissionFlow.reset()
    }

    @Test
    fun start_skipsGrantedSteps_andVisitsMissingInOrder() {
        val granted = mutableSetOf(LockPermStep.FULL_SCREEN)
        val check: (Context, LockPermStep) -> Boolean = { _, step -> step in granted }

        LockScreenPermissionFlow.start(ctx, check)
        val step1 = LockScreenPermissionFlow.state.value as LockPermFlowState.AwaitingStep
        assertEquals(LockPermStep.NOTIFICATIONS, step1.step)

        // Deny Notifications -> still advances straight to OVERLAY (skipping already-granted FULL_SCREEN)
        LockScreenPermissionFlow.markLaunched()
        LockScreenPermissionFlow.onPermissionResult(ctx, LockPermStep.NOTIFICATIONS, check)
        val step2 = LockScreenPermissionFlow.state.value as LockPermFlowState.AwaitingStep
        assertEquals(LockPermStep.OVERLAY, step2.step)

        // Resume before launched should NOT skip OVERLAY
        LockScreenPermissionFlow.onActivityResume(ctx, check)
        assertEquals(LockPermStep.OVERLAY, (LockScreenPermissionFlow.state.value as LockPermFlowState.AwaitingStep).step)

        // Grant OVERLAY and resume -> advances to BATTERY
        LockScreenPermissionFlow.markLaunched()
        granted.add(LockPermStep.OVERLAY)
        LockScreenPermissionFlow.onActivityResume(ctx, check)
        val step3 = LockScreenPermissionFlow.state.value as LockPermFlowState.AwaitingStep
        assertEquals(LockPermStep.BATTERY, step3.step)

        // Back out of BATTERY without granting -> finishes cleanly with exact missing names
        LockScreenPermissionFlow.markLaunched()
        LockScreenPermissionFlow.onActivityResume(ctx, check)
        assertEquals(LockPermFlowState.Idle, LockScreenPermissionFlow.state.value)
        assertEquals(
            listOf("Notifications", "Battery: Unrestricted"),
            LockScreenPermissionFlow.consumeCompletion()
        )
        assertNull(LockScreenPermissionFlow.consumeCompletion())
    }

    @Test
    fun completeWithAllGranted_emitsNoMissingToast() {
        val granted = mutableSetOf(
            LockPermStep.NOTIFICATIONS,
            LockPermStep.FULL_SCREEN,
            LockPermStep.OVERLAY
        )
        val check: (Context, LockPermStep) -> Boolean = { _, step -> step in granted }

        LockScreenPermissionFlow.start(ctx, check)
        val step = LockScreenPermissionFlow.state.value as LockPermFlowState.AwaitingStep
        assertEquals(LockPermStep.BATTERY, step.step)

        LockScreenPermissionFlow.markLaunched()
        granted.add(LockPermStep.BATTERY)
        LockScreenPermissionFlow.onActivityResume(ctx, check)

        assertEquals(LockPermFlowState.Idle, LockScreenPermissionFlow.state.value)
        assertNull(LockScreenPermissionFlow.consumeCompletion())
    }

    @Test
    fun start_whenEverythingAlreadyGranted_staysIdleWithoutCompletion() {
        val allGranted: (Context, LockPermStep) -> Boolean = { _, _ -> true }
        LockScreenPermissionFlow.start(ctx, allGranted)
        assertEquals(LockPermFlowState.Idle, LockScreenPermissionFlow.state.value)
        assertNull(LockScreenPermissionFlow.consumeCompletion())
        assertTrue(LockPermStep.entries.size == 4)
    }
}
