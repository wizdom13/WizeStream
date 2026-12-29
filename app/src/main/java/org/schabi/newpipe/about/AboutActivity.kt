package org.schabi.newpipe.about

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.google.android.material.tabs.TabLayoutMediator
import java.math.RoundingMode
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutStatistics.Source
import org.schabi.newpipe.about.changelog.ChangelogActivity
import org.schabi.newpipe.about.changelog.ChangelogPreferences
import org.schabi.newpipe.databinding.ActivityAboutBinding
import org.schabi.newpipe.databinding.FragmentAboutBinding
import org.schabi.newpipe.support.CommunityReviews
import org.schabi.newpipe.support.GitHubStarPromptController
import org.schabi.newpipe.util.EdgeToEdgeHelper
import org.schabi.newpipe.util.TextTabLabelBinder
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.external_communication.ShareUtils

class AboutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeHelper.setTheme(this)
        EdgeToEdgeHelper.enable(this)
        title = getString(R.string.wizestream_about_title)

        val aboutBinding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(aboutBinding.root)
        EdgeToEdgeHelper.applySystemBarPadding(aboutBinding.root)
        setSupportActionBar(aboutBinding.aboutToolbar)
        org.schabi.newpipe.player.ui.AppMuteToolbar.install(this)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        // Create the adapter that will return a fragment for each of the three
        // primary sections of the activity.
        val mAboutStateAdapter = AboutStateAdapter(this)
        // Set up the ViewPager with the sections adapter.
        aboutBinding.aboutViewPager2.adapter = mAboutStateAdapter
        TabLayoutMediator(
            aboutBinding.aboutTabLayout,
            aboutBinding.aboutViewPager2
        ) { tab, position ->
            TextTabLabelBinder.bind(tab, getString(mAboutStateAdapter.getPageTitle(position)))
        }.attach()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /**
     * A placeholder fragment containing a simple view.
     */
    class AboutFragment : Fragment() {
        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            val binding = FragmentAboutBinding.bind(view)
            val app = requireContext().applicationContext
            binding.aboutReviewsBadge.badgeLabel.setText(R.string.community_reviews_title)
            binding.aboutReviewsBadge.root.setOnClickListener { CommunityReviews.openPage(requireContext()) }
            binding.aboutDownloadsBadge.badgeLabel.setText(R.string.about_total_downloads)
            binding.aboutDownloadsBadge.root.setOnClickListener {
                ShareUtils.openUrlInBrowser(requireContext(), AboutStatistics.DOWNLOADS_PAGE)
            }
            for (source in Source.entries) {
                AboutStatistics.cached(app, source)?.let { display(binding, source, it) }
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { AboutStatistics.refresh(app, source) }
                    if (result != null) display(binding, source, result)
                }
            }
        }

        internal fun display(binding: FragmentAboutBinding, source: Source, result: AboutStatistics.Result) {
            val context = binding.root.context
            val count = NumberFormat.getIntegerInstance().format(result.count)
            when (source) {
                Source.STARS -> {
                    binding.aboutStarGithubLink.text = context.getString(R.string.github_star_count, context.getString(R.string.github_star_prompt_action), count)
                }

                Source.DOWNLOADS -> binding.aboutDownloadsBadge.apply {
                    badgeValue.text = count
                    root.visibility = View.VISIBLE
                }

                Source.REVIEWS -> binding.aboutReviewsBadge.apply {
                    val reviews = context.resources.getQuantityString(R.plurals.about_review_count, result.count.toInt(), count)
                    val rating = NumberFormat.getNumberInstance().apply {
                        minimumFractionDigits = 1
                        maximumFractionDigits = 1
                        roundingMode = RoundingMode.HALF_UP
                    }
                    badgeValue.text = result.average?.let {
                        context.getString(R.string.about_rating_count, rating.format(it.toBigDecimal()), reviews)
                    } ?: reviews
                    root.visibility = View.VISIBLE
                }
            }
        }

        private fun Button.openLink(@StringRes url: Int) {
            setOnClickListener {
                ShareUtils.openUrlInApp(context, requireContext().getString(url))
            }
        }

        override fun onCreateView(
            inflater: LayoutInflater,
            container: ViewGroup?,
            savedInstanceState: Bundle?
        ): View {
            FragmentAboutBinding.inflate(inflater, container, false).apply {
                aboutAppVersion.text = getString(
                    R.string.wizestream_version_format,
                    BuildConfig.VERSION_NAME
                )
                aboutChangelogLink.setOnClickListener {
                    startActivity(Intent(requireContext(), ChangelogActivity::class.java))
                }
                aboutCurrentReleaseLink.setOnClickListener {
                    startActivity(ChangelogActivity.currentReleaseIntent(requireContext()))
                }
                val releasePreferences = ChangelogPreferences(requireContext())
                aboutAutoReleaseNotes.isChecked = releasePreferences.autoShow
                aboutAutoReleaseNotes.setOnCheckedChangeListener { _, checked ->
                    releasePreferences.autoShow = checked
                }
                aboutGithubLink.openLink(R.string.github_url)
                aboutStarGithubLink.setOnClickListener {
                    GitHubStarPromptController.openRepository(requireContext())
                }
                aboutWebsiteLink.openLink(R.string.website_url)
                aboutPrivacyPolicyLink.openLink(R.string.privacy_policy_url)
                CommunityReviews.destination(requireContext())
                    ?.let {
                        aboutReviewSection.visibility = View.VISIBLE
                        aboutReviewLink.setOnClickListener {
                            CommunityReviews.openPage(requireContext())
                        }
                    }
                faqLink.openLink(R.string.faq_url)
                return root
            }
        }
    }

    /**
     * A [FragmentStateAdapter] that returns a fragment corresponding to
     * one of the sections/tabs/pages.
     */
    private class AboutStateAdapter(fa: FragmentActivity) : FragmentStateAdapter(fa) {
        private val posAbout = 0
        private val posLicense = 1
        private val totalCount = 2

        override fun createFragment(position: Int): Fragment {
            return when (position) {
                posAbout -> AboutFragment()
                posLicense -> LicenseFragment.newInstance(SOFTWARE_COMPONENTS)
                else -> error("Unknown position for ViewPager2")
            }
        }

        override fun getItemCount(): Int {
            // Show 2 total pages.
            return totalCount
        }

        fun getPageTitle(position: Int): Int {
            return when (position) {
                posAbout -> R.string.tab_about
                posLicense -> R.string.tab_licenses
                else -> error("Unknown position for ViewPager2")
            }
        }
    }

    companion object {
        /**
         * List of all software components.
         */
        private val SOFTWARE_COMPONENTS = arrayListOf(
            SoftwareComponent(
                "RE2/J",
                "2009",
                "The Go Authors and RE2/J contributors",
                "https://github.com/google/re2j",
                License("RE2/J BSD license", "BSD", "re2j-license.html"),
                "1.8"
            ),
            SoftwareComponent(
                "ACRA",
                "2013",
                "Kevin Gaudin",
                "https://github.com/ACRA/acra",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "AndroidX",
                "2005 - 2011",
                "The Android Open Source Project",
                "https://developer.android.com/jetpack",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "ExoPlayer",
                "2014 - 2020",
                "Google, Inc.",
                "https://github.com/google/ExoPlayer",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "GigaGet",
                "2014 - 2015",
                "Peter Cai",
                "https://github.com/PaperAirplane-Dev-Team/GigaGet",
                StandardLicenses.GPL3
            ),
            SoftwareComponent(
                "Groupie",
                "2016",
                "Lisa Wray",
                "https://github.com/lisawray/groupie",
                StandardLicenses.MIT
            ),
            SoftwareComponent(
                "Android-State",
                "2018",
                "Evernote",
                "https://github.com/Evernote/android-state",
                StandardLicenses.EPL1
            ),
            SoftwareComponent(
                "Bridge",
                "2021",
                "Livefront",
                "https://github.com/livefront/bridge",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "Jsoup",
                "2009 - 2020",
                "Jonathan Hedley",
                "https://github.com/jhy/jsoup",
                StandardLicenses.MIT
            ),
            SoftwareComponent(
                "Markwon",
                "2019",
                "Dimitry Ivanov",
                "https://github.com/noties/Markwon",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "Material Components for Android",
                "2016 - 2020",
                "Google, Inc.",
                "https://github.com/material-components/material-components-android",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "NewPipe Extractor",
                "2017 - 2020",
                "Christian Schabesberger",
                "https://github.com/TeamNewPipe/NewPipeExtractor",
                StandardLicenses.GPL3
            ),
            SoftwareComponent(
                "NoNonsense-FilePicker",
                "2016",
                "Jonas Kalderstam",
                "https://github.com/spacecowboy/NoNonsense-FilePicker",
                StandardLicenses.MPL2
            ),
            SoftwareComponent(
                "OkHttp",
                "2019",
                "Square, Inc.",
                "https://square.github.io/okhttp/",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "Coil",
                "2023",
                "Coil Contributors",
                "https://coil-kt.github.io/coil/",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "PrettyTime",
                "2012 - 2020",
                "Lincoln Baxter, III",
                "https://github.com/ocpsoft/prettytime",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "ProcessPhoenix",
                "2015",
                "Jake Wharton",
                "https://github.com/JakeWharton/ProcessPhoenix",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "RxAndroid",
                "2015",
                "The RxAndroid authors",
                "https://github.com/ReactiveX/RxAndroid",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "RxBinding",
                "2015",
                "Jake Wharton",
                "https://github.com/JakeWharton/RxBinding",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "RxJava",
                "2016 - 2020",
                "RxJava Contributors",
                "https://github.com/ReactiveX/RxJava",
                StandardLicenses.APACHE2
            ),
            SoftwareComponent(
                "SearchPreference",
                "2018",
                "ByteHamster",
                "https://github.com/ByteHamster/SearchPreference",
                StandardLicenses.MIT
            )
        ).apply {
            if (BuildConfig.NATIVE_MP3_CANDIDATE) {
                add(
                    SoftwareComponent(
                        "LAME MP3 encoder",
                        "1998 - 2017",
                        "LAME contributors",
                        "https://lame.sourceforge.io/",
                        License("GNU Lesser General Public License", "LGPL", "native-mp3/license.html"),
                        "3.100"
                    )
                )
            }
        }
    }
}
