/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.preferences.fenix

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import com.exteragram.messenger.preferences.BasePreferencesActivity
import com.exteragram.messenger.preferences.components.CommunityCardCell
import com.exteragram.messenger.preferences.fenix.components.FenixHeaderSettingsCell
import com.exteragram.messenger.useSystemIconShape
import com.exteragram.messenger.utils.system.VibratorUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildVars
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.browser.Browser
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.LaunchActivity
import java.util.ArrayList

class FenixMainPreferencesActivity : BasePreferencesActivity() {

    enum class FenixPreferenceItem {
        HEADER_CELL,
        GENERAL_CATEGORY,
        APPEARANCE_CATEGORY,
        MUSIC_CATEGORY,
        OTHER_CATEGORY,
        COMMUNITY,
        SOURCE_CODE;

        val id: Int = ordinal + 1
    }

    private lateinit var headerSettingsCell: FenixHeaderSettingsCell

    override fun getTitle(): String = getString(R.string.FenixPreferences)
    override fun needHideTitle(): Boolean = true

    override fun createView(context: Context): View {
        headerSettingsCell = FenixHeaderSettingsCell(context)
        fragmentView = super.createView(context)
        if (parentLayout?.isRightLayout == true) {
            actionBar.setBackButtonImage(R.drawable.ic_ab_close)
        }
        return fragmentView
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asCustomShadow(headerSettingsCell, 198).setId(FenixPreferenceItem.HEADER_CELL.id))

        items.add(UItem.asHeader(getString(R.string.Categories)))
        items.add(uButton(FenixPreferenceItem.GENERAL_CATEGORY, getString(R.string.General), R.drawable.msg_media, linkAlias = "fenixGeneral"))
        items.add(uButton(FenixPreferenceItem.APPEARANCE_CATEGORY, getString(R.string.Appearance), R.drawable.msg_theme, linkAlias = "fenixAppearance"))
        items.add(uButton(FenixPreferenceItem.MUSIC_CATEGORY, getString(R.string.FenixMusic), R.drawable.msg_filled_data_music, linkAlias = "fenixMusic"))
        items.add(uButton(FenixPreferenceItem.OTHER_CATEGORY, getString(R.string.LocalOther), R.drawable.msg_fave, linkAlias = "fenixOther"))
        items.add(UItem.asShadow())

        items.add(UItem.asHeader(getString(R.string.Links)))
        items.add(
            CommunityCardCell.Factory.of(
                FenixPreferenceItem.COMMUNITY.id,
                null,
                getString(R.string.FenixCommunity),
                getString(R.string.FenixCommunitySubtitle)
            ).setLinkAlias("fenixCommunity", this)
        )
        items.add(uButton(FenixPreferenceItem.SOURCE_CODE, getString(R.string.SourceCode), R.drawable.msg_delete, "GitHub", showDivider = false, linkAlias = "fenixSourceCode"))
        items.add(UItem.asShadow())
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id <= 0 || item.id > FenixPreferenceItem.entries.size) return
        when (FenixPreferenceItem.entries[item.id - 1]) {
            FenixPreferenceItem.HEADER_CELL -> if (!BuildVars.PM_BUILD) (parentActivity as? LaunchActivity)?.checkAppUpdate(true)
            FenixPreferenceItem.GENERAL_CATEGORY -> presentFragment(FenixGeneralPreferencesActivity())
            FenixPreferenceItem.APPEARANCE_CATEGORY -> presentFragment(FenixAppearancePreferencesActivity())
            FenixPreferenceItem.MUSIC_CATEGORY,
            FenixPreferenceItem.OTHER_CATEGORY -> {
                BulletinFactory.of(this)
                    .createSimpleBulletin(
                        R.raw.info,
                        getString(R.string.FenixFeatureInAlphaTitle),
                        getString(R.string.FenixFeatureInAlphaInfo)
                    )
                    .show()
            }
            FenixPreferenceItem.COMMUNITY,
            FenixPreferenceItem.SOURCE_CODE -> Browser.openUrl(parentActivity, GITHUB_URL)
        }
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        if (item.id <= 0 || item.id > FenixPreferenceItem.entries.size) return false
        if (FenixPreferenceItem.entries[item.id - 1] == FenixPreferenceItem.HEADER_CELL) {
            useSystemIconShape = !useSystemIconShape
            view.performHapticFeedback(
                VibratorUtils.getType(HapticFeedbackConstants.KEYBOARD_TAP),
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
            view.invalidate()
            return true
        }
        return super.onLongClick(item, view, position, x, y)
    }

    override fun getListTopPadding(topInset: Int): Int =
        topInset + ActionBar.getCurrentActionBarHeight() - AndroidUtilities.dp(20f)

    private companion object {
        const val GITHUB_URL = "https://github.com/kleelan/FenixGram"
    }
}
