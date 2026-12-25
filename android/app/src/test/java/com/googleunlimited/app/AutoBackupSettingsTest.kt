package com.googleunlimited.app

import com.googleunlimited.app.data.CollectionFilter
import com.googleunlimited.app.data.GalleryBuilder
import com.googleunlimited.app.model.AppSettings
import com.googleunlimited.app.model.LocalMediaItem
import com.googleunlimited.app.model.MediaSortOrder
import com.googleunlimited.app.model.MediaStatusFilter
import com.googleunlimited.app.model.SelectedFolder
import com.googleunlimited.app.model.UploadRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupSettingsTest {

    @Test
    fun androidDefaultsEnableAllMediaBackgroundAutoBackup() {
        val defaults = AppSettings()
        assertTrue(defaults.backupAllMedia)
        assertTrue(defaults.autoStartWatch)
        assertTrue(defaults.realtimeContentTrigger)
        assertTrue(defaults.hasBackupSource())
    }

    @Test
    fun folderScopedModeRequiresEnabledFolder() {
        val folderModeEmpty = AppSettings(backupAllMedia = false, selectedFolders = emptyList())
        assertFalse(folderModeEmpty.hasBackupSource())

        val folderModeEnabled = AppSettings(
            backupAllMedia = false,
            selectedFolders = listOf(SelectedFolder(path = "DCIM/Camera", displayName = "Camera", enabled = true))
        )
        assertTrue(folderModeEnabled.hasBackupSource())
    }

    @Test
    fun galleryStatusFilterAndSortOrderWork() {
        val uploads = listOf(
            UploadRecord("/p/a.jpg", "MK1", "2026-12-20 10:00:00", "a.jpg", 100L, "h1")
        )
        val locals = listOf(
            LocalMediaItem("/p/b.mp4", "content://1", "b.mp4", 5000L, "2026-12-22 10:00:00", "/p", "p", "video/mp4"),
            LocalMediaItem("/p/c.jpg", "content://2", "c.jpg", 2000L, "2026-12-21 10:00:00", "/p", "p", "image/jpeg")
        )

        val unbacked = GalleryBuilder.buildItems(uploads, locals, CollectionFilter.All, "", MediaStatusFilter.NOT_BACKED_UP)
        assertEquals(2, unbacked.size)
        assertTrue(unbacked.none { it.uploaded })

        val backed = GalleryBuilder.buildItems(uploads, locals, CollectionFilter.All, "", MediaStatusFilter.BACKED_UP)
        assertEquals(1, backed.size)
        assertEquals("a.jpg", backed[0].fileName)

        val videos = GalleryBuilder.buildItems(uploads, locals, CollectionFilter.All, "", MediaStatusFilter.VIDEOS_ONLY)
        assertEquals(1, videos.size)
        assertEquals("b.mp4", videos[0].fileName)

        val largest = GalleryBuilder.buildItems(uploads, locals, CollectionFilter.All, "", MediaStatusFilter.ALL, MediaSortOrder.LARGEST)
        assertEquals("b.mp4", largest[0].fileName)
        assertEquals("c.jpg", largest[1].fileName)
        assertEquals("a.jpg", largest[2].fileName)

        val oldest = GalleryBuilder.buildItems(uploads, locals, CollectionFilter.All, "", MediaStatusFilter.ALL, MediaSortOrder.OLDEST)
        assertEquals("a.jpg", oldest[0].fileName)

        val skippedSet = setOf("/p/c.jpg")
        val skippedOnly = GalleryBuilder.buildItems(uploads, locals, CollectionFilter.All, "", MediaStatusFilter.SKIPPED, MediaSortOrder.NEWEST, skippedSet)
        assertEquals(1, skippedOnly.size)
        assertEquals("c.jpg", skippedOnly[0].fileName)
        assertTrue(skippedOnly[0].skipped)

        val unbackedExcludingSkipped = GalleryBuilder.buildItems(uploads, locals, CollectionFilter.All, "", MediaStatusFilter.NOT_BACKED_UP, MediaSortOrder.NEWEST, skippedSet)
        assertEquals(1, unbackedExcludingSkipped.size)
        assertEquals("b.mp4", unbackedExcludingSkipped[0].fileName)
    }
}
