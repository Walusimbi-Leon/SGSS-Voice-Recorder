package org.sgss.voicerecorder.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.fossify.commons.activities.FAQActivity
import org.fossify.commons.activities.LicenseActivity
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.launchViewIntent
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.APP_FAQ
import org.fossify.commons.helpers.APP_ICON_IDS
import org.fossify.commons.helpers.APP_LAUNCHER_NAME
import org.fossify.commons.helpers.APP_LICENSES
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.models.FAQItem
import org.sgss.voicerecorder.BuildConfig
import org.sgss.voicerecorder.R
import org.sgss.voicerecorder.databinding.ActivityAboutBinding

class AboutActivity : SimpleActivity() {
    companion object {
        private const val EASTER_EGG_TIME_LIMIT = 3000L
        private const val EASTER_EGG_REQUIRED_CLICKS = 7
    }

    private val binding by viewBinding(ActivityAboutBinding::inflate)
    private var firstVersionClickTS = 0L
    private var clicksSinceFirstClick = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(aboutNestedScrollview))
            setupMaterialScrollListener(aboutNestedScrollview, aboutAppbar)
            aboutVersionLabel.text = "${getString(R.string.app_name)} · v${BuildConfig.VERSION_NAME}"
        }
        setupSupport()
        setupHelpUs()
        setupSocials()
        setupOther()
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.aboutAppbar, NavigationIcon.Arrow)
        updateTextColors(binding.aboutHolder)
        val primaryColor = getProperPrimaryColor()
        arrayOf(
            binding.aboutSupportSectionLabel,
            binding.aboutHelpUsSectionLabel,
            binding.aboutSocialsSectionLabel,
            binding.aboutOtherSectionLabel
        ).forEach {
            it.setTextColor(primaryColor)
        }
    }

    private fun setupSupport() {
        binding.aboutFaqHolder.setOnClickListener {
            @Suppress("UNCHECKED_CAST")
            val faqItems = intent.getSerializableExtra(APP_FAQ) as? ArrayList<FAQItem> ?: arrayListOf()
            Intent(applicationContext, FAQActivity::class.java).apply {
                putExtra(APP_ICON_IDS, intent.getIntegerArrayListExtra(APP_ICON_IDS) ?: arrayListOf<Int>())
                putExtra(APP_LAUNCHER_NAME, intent.getStringExtra(APP_LAUNCHER_NAME) ?: getString(R.string.app_launcher_name))
                putExtra(APP_FAQ, faqItems)
                startActivity(this)
            }
        }

        binding.aboutEmailHolder.setOnClickListener {
            val email = getString(R.string.my_email)
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:$email")
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.app_name))
            }
            try {
                startActivity(intent)
            } catch (_: Exception) {
                toast(email)
            }
        }
    }

    private fun setupHelpUs() {
        binding.aboutDonateHolder.setOnClickListener {
            launchViewIntent(getString(R.string.donate_url))
        }
    }

    private fun setupSocials() {
        binding.aboutGithubHolder.setOnClickListener {
            launchViewIntent(getString(R.string.github_url))
        }
        binding.aboutAmazonHolder.setOnClickListener {
            launchViewIntent(getString(R.string.amazon_url))
        }
        binding.aboutLinkedinHolder.setOnClickListener {
            launchViewIntent(getString(R.string.linkedin_url))
        }
        binding.aboutSgssLinkedinHolder.setOnClickListener {
            launchViewIntent(getString(R.string.sgss_linkedin_url))
        }
        binding.aboutDiscordHolder.setOnClickListener {
            launchViewIntent(getString(R.string.discord_url))
        }
    }

    private fun setupOther() {
        binding.aboutLicenseHolder.setOnClickListener {
            Intent(applicationContext, LicenseActivity::class.java).apply {
                putExtra(APP_ICON_IDS, intent.getIntegerArrayListExtra(APP_ICON_IDS) ?: arrayListOf<Int>())
                putExtra(APP_LAUNCHER_NAME, intent.getStringExtra(APP_LAUNCHER_NAME) ?: getString(R.string.app_launcher_name))
                putExtra(APP_LICENSES, intent.getLongExtra(APP_LICENSES, 0L))
                startActivity(this)
            }
        }

        binding.aboutVersionHolder.setOnClickListener {
            if (firstVersionClickTS == 0L) {
                firstVersionClickTS = System.currentTimeMillis()
                Handler(Looper.getMainLooper()).postDelayed({
                    firstVersionClickTS = 0L
                    clicksSinceFirstClick = 0
                }, EASTER_EGG_TIME_LIMIT)
            }
            clicksSinceFirstClick++
            if (clicksSinceFirstClick >= EASTER_EGG_REQUIRED_CLICKS) {
                toast(getString(R.string.app_name))
                firstVersionClickTS = 0L
                clicksSinceFirstClick = 0
            }
        }
    }
}
