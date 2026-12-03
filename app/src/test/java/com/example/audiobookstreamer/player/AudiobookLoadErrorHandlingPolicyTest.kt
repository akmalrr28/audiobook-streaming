package com.example.audiobookstreamer.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

class AudiobookLoadErrorHandlingPolicyTest {

    @Test
    fun treatsAuthAndNotFoundAsPermanentAndNetworkErrorsAsTransient() {
        assertTrue(AudiobookLoadErrorHandlingPolicy.isPermanentHttpStatus(401))
        assertTrue(AudiobookLoadErrorHandlingPolicy.isPermanentHttpStatus(403))
        assertTrue(AudiobookLoadErrorHandlingPolicy.isPermanentHttpStatus(404))
        assertFalse(AudiobookLoadErrorHandlingPolicy.isPermanentHttpStatus(503))
        assertFalse(AudiobookLoadErrorHandlingPolicy.isPermanentHttpStatus(408))

        assertTrue(AudiobookLoadErrorHandlingPolicy.isPermanentError(FileNotFoundException("missing")))
        assertTrue(
            AudiobookLoadErrorHandlingPolicy.isPermanentError(
                RuntimeException(FileNotFoundException("nested missing"))
            )
        )
        assertFalse(AudiobookLoadErrorHandlingPolicy.isPermanentError(IOException("Connection reset")))
    }
}
