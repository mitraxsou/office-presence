package com.pwc.officepresence

import com.pwc.officepresence.presence.ExitDebounce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitDebounceTest {
    private val exitAt = 1_000_000L

    @Test
    fun commitsWhenTheLatestGoodFixIsOutsideAndNoInsideFixArrivedSince() {
        assertTrue(
            ExitDebounce.shouldCommit(
                pendingExitAtMs = exitAt,
                insideFixAtMs = exitAt - 60_000L,
                latestGoodFixAtMs = exitAt + 30_000L,
                latestGoodFixInside = false,
            ),
        )
    }

    @Test
    fun doesNotCommitWhenAnInsideFixArrivedSince() {
        assertFalse(
            ExitDebounce.shouldCommit(
                pendingExitAtMs = exitAt,
                insideFixAtMs = exitAt,
                latestGoodFixAtMs = exitAt + 30_000L,
                latestGoodFixInside = false,
            ),
        )
        assertFalse(
            ExitDebounce.shouldCommit(
                pendingExitAtMs = exitAt,
                insideFixAtMs = exitAt + 10_000L,
                latestGoodFixAtMs = exitAt + 20_000L,
                latestGoodFixInside = false,
            ),
        )
    }

    @Test
    fun doesNotCommitWhenTheLatestGoodFixIsInside() {
        assertFalse(
            ExitDebounce.shouldCommit(
                pendingExitAtMs = exitAt,
                insideFixAtMs = exitAt - 60_000L,
                latestGoodFixAtMs = exitAt - 60_000L,
                latestGoodFixInside = true,
            ),
        )
    }

    @Test
    fun doesNotCommitWithoutAPendingExitOrAGoodFix() {
        assertFalse(
            ExitDebounce.shouldCommit(
                pendingExitAtMs = 0L,
                insideFixAtMs = 0L,
                latestGoodFixAtMs = exitAt,
                latestGoodFixInside = false,
            ),
        )
        assertFalse(
            ExitDebounce.shouldCommit(
                pendingExitAtMs = exitAt,
                insideFixAtMs = 0L,
                latestGoodFixAtMs = 0L,
                latestGoodFixInside = false,
            ),
        )
    }

    @Test
    fun workNameIsUniquePerOffice() {
        assertEquals("exit-debounce-blr", ExitDebounce.workName("blr"))
        assertEquals("exit-debounce-unknown", ExitDebounce.workName(""))
        assertFalse(ExitDebounce.workName("blr") == ExitDebounce.workName("kol"))
    }
}
