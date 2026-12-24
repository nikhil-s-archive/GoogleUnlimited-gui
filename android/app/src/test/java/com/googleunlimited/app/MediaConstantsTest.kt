package com.googleunlimited.app

import com.googleunlimited.app.data.MediaConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaConstantsTest {

    @Test
    fun supportedExtensionsCountIsExactly41() {
        assertEquals(41, MediaConstants.SUPPORTED_EXTENSIONS.size)
    }

    @Test
    fun recognizesMediaAndExcludesTempFiles() {
        assertTrue(MediaConstants.isSupportedMediaName("IMG_001.HEIC"))
        assertTrue(MediaConstants.isSupportedMediaName("clip.mp4"))
        assertTrue(MediaConstants.isSupportedMediaName("raw_shot.DNG"))
        assertFalse(MediaConstants.isSupportedMediaName("gphotos.db"))
        assertFalse(MediaConstants.isSupportedMediaName("download.crdownload"))
        assertFalse(MediaConstants.isSupportedMediaName("notes.txt"))
    }

    @Test
    fun formatsBytesAndDuration() {
        assertEquals("512 B", MediaConstants.formatBytes(512L))
        assertEquals("2.0 KB", MediaConstants.formatBytes(2048L))
        assertEquals("5.00 MB", MediaConstants.formatBytes(5L * 1024L * 1024L))
        assertEquals("0:05", MediaConstants.formatDuration(5_000L))
        assertEquals("1:23", MediaConstants.formatDuration(83_000L))
        assertEquals("1:02:05", MediaConstants.formatDuration(3_725_000L))
    }

    @Test
    fun detectsCollectionsCategories() {
        assertTrue(MediaConstants.isScreenshot("/DCIM/Screenshots/Screenshot_2026.png"))
        assertTrue(MediaConstants.isVideo("video.mov"))
        assertTrue(MediaConstants.isRaw("DSC_0001.ARW"))
        assertTrue(MediaConstants.isGif("funny.GIF"))
    }
}
