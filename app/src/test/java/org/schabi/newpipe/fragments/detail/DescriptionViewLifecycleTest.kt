/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.stream.Description

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DescriptionViewLifecycleTest {
    @Test
    fun viewDestructionClearsBindingAndNextViewCanBeCreated() {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        val activity = controller.get().apply { setTheme(R.style.DarkTheme) }
        controller.setup()
        try {
            val fragment = Fixture()
            val inflater = LayoutInflater.from(activity)
            val first = fragment.onCreateView(inflater, null, null)
            assertSame(first, fragment.boundRoot())
            fragment.onDestroyView()
            assertNull(fragment.boundRoot())
            val second = fragment.onCreateView(inflater, null, null)
            assertNotSame(first, second)
            assertSame(second, fragment.boundRoot())
            fragment.onDestroyView()
            assertNull(fragment.boundRoot())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    class Fixture : BaseDescriptionFragment() {
        fun boundRoot(): View? = binding?.root
        override fun displayDescription(): Description = Description.EMPTY_DESCRIPTION
        override fun getService(): StreamingService = ServiceList.YouTube
        override fun getServiceId(): Int = ServiceList.YouTube.serviceId
        override fun getStreamUrl(): String? = null
        override fun getTags(): List<String> = emptyList()
        override fun setupMetadata(inflater: LayoutInflater, layout: LinearLayout) = Unit
    }
}
