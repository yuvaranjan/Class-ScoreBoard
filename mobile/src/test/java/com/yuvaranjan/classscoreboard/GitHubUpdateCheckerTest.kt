package com.yuvaranjan.classscoreboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateCheckerTest {

    @Test
    fun isNewerVersion_handlesSemverComparisons() {
        assertFalse(GitHubUpdateChecker.isNewerVersion("v2.1", "2.1"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v2.1.0", "2.1"))
        assertFalse(GitHubUpdateChecker.isNewerVersion("v2.0", "2.1"))

        assertTrue(GitHubUpdateChecker.isNewerVersion("v2.2", "2.1"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("v2.1.1", "2.1"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("v3.0", "2.1"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("2.10", "2.2"))
        assertTrue(GitHubUpdateChecker.isNewerVersion("V2.2-beta", "2.1"))
    }
}
