package com.purposegate

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityNavigationTest {
    @Test fun fullScreenRoutesUseSeparateActivityWithoutClearingTheTask() {
        val host = Robolectric.buildActivity(MainActivity::class.java).get()
        Page.entries.filter { it.parent() != null }.forEach { page ->
            PageActivity.open(host, page)
            val launch = shadowOf(host).nextStartedActivity
            assertEquals(PageActivity::class.java.name, launch.component?.className)
            assertEquals(0, launch.flags)
            assertEquals(page, PageActivity.destination(launch))
        }
    }

    @Test fun missingDestinationIsRejected() {
        assertNull(PageActivity.destination(Intent()))
    }
}
