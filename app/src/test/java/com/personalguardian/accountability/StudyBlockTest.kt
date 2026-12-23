package com.personalguardian.accountability

import com.personalguardian.accountability.util.StudyBlock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyBlockTest {
    @Test
    fun sameDayWindow() {
        assertTrue(StudyBlock.inWindow(1080, 1080, 1260))
        assertFalse(StudyBlock.inWindow(1260, 1080, 1260))
    }

    @Test
    fun windowAcrossMidnight() {
        assertTrue(StudyBlock.inWindow(30, 1320, 60))
        assertFalse(StudyBlock.inWindow(720, 1320, 60))
    }
}
