package com.xiaoan.v2

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 问小安自动暂停/恢复守护的接力状态机（纯逻辑）。 */
class GuardHandoffTest {
    @Before
    fun setUp() {
        GuardHandoff.disarm()
    }

    @After
    fun tearDown() {
        GuardHandoff.disarm()
    }

    @Test
    fun armThenTakeReturnsBaseOnce() {
        assertFalse(GuardHandoff.armed)
        assertTrue(GuardHandoff.arm(1234L))
        assertTrue(GuardHandoff.armed)
        assertEquals(1234L, GuardHandoff.take())
        assertFalse(GuardHandoff.armed)
        assertEquals(0L, GuardHandoff.take())
    }

    @Test
    fun invalidBaseIsNotArmed() {
        assertFalse(GuardHandoff.arm(0L))
        assertFalse(GuardHandoff.arm(-5L))
        assertFalse(GuardHandoff.armed)
    }

    @Test
    fun shouldPauseOnlyWhenGuardRunningAndNotAlreadyArmed() {
        assertTrue(GuardHandoff.shouldPause(true))
        assertFalse(GuardHandoff.shouldPause(false))
        GuardHandoff.arm(500L)
        assertFalse("已在问小安接力中，不应重复暂停", GuardHandoff.shouldPause(true))
    }

    @Test
    fun resumePendingTracksServiceHandover() {
        assertFalse(GuardHandoff.resumePending)
        GuardHandoff.arm(500L)
        assertEquals(500L, GuardHandoff.take())
        assertTrue(GuardHandoff.resumePending)
        GuardHandoff.onServiceStarted()
        assertFalse(GuardHandoff.resumePending)

        GuardHandoff.arm(600L)
        GuardHandoff.take()
        GuardHandoff.onResumeFailed()
        assertFalse(GuardHandoff.resumePending)
    }

    @Test
    fun disarmClearsPendingResume() {
        GuardHandoff.arm(700L)
        GuardHandoff.disarm()
        assertFalse(GuardHandoff.armed)
        assertEquals(0L, GuardHandoff.take())
        assertFalse(GuardHandoff.resumePending)
    }
}
