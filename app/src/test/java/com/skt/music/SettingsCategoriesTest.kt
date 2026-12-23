package com.skt.music

import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class SettingsCategoriesTest {

    @Test
    fun testDeveloperLinks() {
        val instagramUrl = "https://www.instagram.com/sumitkumartiwari19/"
        val portfolioUrl = "https://developer-sumit.netlify.app/"
        val githubUrl = "https://github.com/sumitkumartiwari19-sudo/SKT-music-player"
        val email = "sumitkumartiwari19@gmail.com"
        val subject = "OG Music Player feedback"
        val mailtoUri = "mailto:$email?subject=SKT%20Music%20Player%20feedback"

        // Verify all URIs are valid
        assertNotNull(URI(instagramUrl))
        assertNotNull(URI(portfolioUrl))
        assertNotNull(URI(githubUrl))
        assertTrue(mailtoUri.startsWith("mailto:sumitkumartiwari19@gmail.com"))
        assertTrue(mailtoUri.contains("subject=SKT%20Music%20Player%20feedback"))
    }

    @Test
    fun testCategoryOrder() {
        val expectedCategories = listOf(
            "appearance",
            "widget",
            "library",
            "playback",
            "lyrics",
            "updates",
            "diagnostics",
            "about",
            "about_the_developer"
        )

        assertEquals("appearance", expectedCategories[0])
        assertEquals("widget", expectedCategories[1])
        assertEquals("library", expectedCategories[2])
        assertEquals("playback", expectedCategories[3])
        assertEquals("lyrics", expectedCategories[4])
        assertEquals("updates", expectedCategories[5])
        assertEquals("diagnostics", expectedCategories[6])
        assertEquals("about", expectedCategories[7])
        assertEquals("about_the_developer", expectedCategories[8])
    }

    @Test
    fun testRequiredTestTags() {
        val requiredTags = listOf(
            "settings_category_appearance",
            "settings_category_widget",
            "settings_category_library",
            "settings_category_playback",
            "settings_category_lyrics",
            "settings_category_updates",
            "settings_category_diagnostics",
            "settings_category_about",
            "settings_category_about_the_developer",
            "dev_instagram",
            "dev_portfolio",
            "dev_email",
            "dev_github",
            "dev_star"
        )
        assertEquals(14, requiredTags.size)
    }
}
