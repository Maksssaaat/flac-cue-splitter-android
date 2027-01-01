package com.flaccuesplitter.app

import com.flaccuesplitter.app.data.SplitJobPhase
import com.flaccuesplitter.app.data.SplitJobState
import com.flaccuesplitter.app.data.SplitTrackResult
import com.flaccuesplitter.app.data.TrackResultStatus
import com.flaccuesplitter.flac.FlacErrorCode
import org.junit.Assert.assertEquals
import org.junit.Test

class SplitJobStateTest {

    @Test
    fun aggregatesBatchTrackCountsAndTotalBytes() {
        val state = SplitJobState(
            phase = SplitJobPhase.FINISHED,
            isBatch = true,
            totalAlbums = 2,
            totalTracks = 4,
            completedTracks = 4,
            results = listOf(
                SplitTrackResult("a1", "Album 1", 0, 1, "T1", "01 - T1.flac", TrackResultStatus.SUCCEEDED, bytesWritten = 10_000L),
                SplitTrackResult("a1", "Album 1", 1, 2, "T2", "02 - T2.flac", TrackResultStatus.SKIPPED, bytesWritten = 0L),
                SplitTrackResult("a2", "Album 2", 0, 1, "X1", "01 - X1.flac", TrackResultStatus.FAILED, FlacErrorCode.CORRUPT_FLAC, "CRC mismatch"),
                SplitTrackResult("a2", "Album 2", 1, 2, "X2", "02 - X2.flac", TrackResultStatus.SUCCEEDED, bytesWritten = 25_000L),
            ),
        )

        assertEquals(2, state.succeededCount)
        assertEquals(1, state.skippedCount)
        assertEquals(1, state.failedCount)
        assertEquals(0, state.cancelledCount)
        assertEquals(35_000L, state.totalBytesWritten)
    }
}
