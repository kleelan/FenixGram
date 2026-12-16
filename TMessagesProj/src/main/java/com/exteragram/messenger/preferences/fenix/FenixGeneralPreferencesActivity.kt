/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.preferences.fenix

import android.os.Bundle
import android.view.View
import com.exteragram.messenger.fenix.FenixConfig
import com.exteragram.messenger.preferences.BasePreferencesActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.GroupCreateActivity
import org.telegram.ui.LaunchActivity
import org.telegram.ui.PrivacyUsersActivity
import java.util.ArrayList

class FenixGeneralPreferencesActivity : BasePreferencesActivity() {

    enum class FenixGeneralItem {
        HIDE_PHONE_IN_PROFILES,
        BLUR_GALLERY_PHOTOS,
        EXCEPTIONS,
        SHOW_CONTACT_CLEANUP,
        SHOW_DELETE_MY_MESSAGES,
        SHOW_READ_ALL_BUTTON;

        val id: Int = ordinal + 1
    }

    override fun getTitle(): String = getString(R.string.General)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asHeader(getString(R.string.FenixPrivacy)))
        items.add(
            uCheck(
                FenixGeneralItem.HIDE_PHONE_IN_PROFILES,
                getString(R.string.FenixHidePhoneNumberInProfiles),
                FenixConfig.hidePhoneNumberInProfiles,
                linkAlias = "fenixHidePhoneNumber"
            )
        )
        items.add(
            uCheck(
                FenixGeneralItem.BLUR_GALLERY_PHOTOS,
                getString(R.string.FenixBlurGalleryPhotos),
                FenixConfig.blurGalleryPhotos,
                subtext = getString(R.string.FenixBlurGalleryPhotosInfo),
                linkAlias = "fenixBlurGalleryPhotos"
            )
        )
        val count = FenixConfig.getPrivacyExceptionCount()
        val exceptionSubtext = if (count <= 0) {
            getString(R.string.FenixTapToChoose)
        } else {
            LocaleController.formatPluralString("Users", count)
        }
        items.add(
            uButton(
                FenixGeneralItem.EXCEPTIONS,
                getString(R.string.FenixExceptions),
                subtext = exceptionSubtext,
                showDivider = false,
                linkAlias = "fenixExceptions"
            )
        )
        items.add(UItem.asShadow())

        items.add(UItem.asHeader(getString(R.string.FenixCleaning)))
        items.add(
            uCheck(
                FenixGeneralItem.SHOW_CONTACT_CLEANUP,
                getString(R.string.FenixShowContactCleanupButton),
                FenixConfig.showContactCleanupButton,
                linkAlias = "fenixContactCleanup"
            )
        )
        items.add(
            uCheck(
                FenixGeneralItem.SHOW_DELETE_MY_MESSAGES,
                getString(R.string.FenixShowDeleteMyMessagesButton),
                FenixConfig.showDeleteMyMessagesButton,
                linkAlias = "fenixDeleteMyMessages"
            )
        )
        items.add(
            uCheck(
                FenixGeneralItem.SHOW_READ_ALL_BUTTON,
                getString(R.string.FenixShowReadAllButton),
                FenixConfig.showReadAllButton,
                linkAlias = "fenixReadAllButton"
            )
        )
        items.add(UItem.asShadow())
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id <= 0 || item.id > FenixGeneralItem.entries.size) return
        when (FenixGeneralItem.entries[item.id - 1]) {
            FenixGeneralItem.HIDE_PHONE_IN_PROFILES -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.hidePhoneNumberInProfiles = it }
                notificationCenter.postNotificationName(NotificationCenter.mainUserInfoChanged)
                parentLayout?.rebuildFragments(0)
            }
            FenixGeneralItem.BLUR_GALLERY_PHOTOS -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.blurGalleryPhotos = it }
            }
            FenixGeneralItem.EXCEPTIONS -> openExceptionsPicker()
            FenixGeneralItem.SHOW_CONTACT_CLEANUP -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.showContactCleanupButton = it }
                parentLayout?.rebuildFragments(0)
            }
            FenixGeneralItem.SHOW_DELETE_MY_MESSAGES -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.showDeleteMyMessagesButton = it }
            }
            FenixGeneralItem.SHOW_READ_ALL_BUTTON -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.showReadAllButton = it }
                (parentActivity as? LaunchActivity)?.drawerLayoutContainer?.drawerContainer?.refreshContents()
                parentLayout?.rebuildFragments(0)
            }
        }
    }

    private fun openExceptionsPicker() {
        val currentIds = FenixConfig.getPrivacyExceptionLongList()
        if (currentIds.isEmpty()) {
            val args = Bundle().apply {
                putBoolean("isNeverShare", true)
                putInt("chatAddType", 1)
            }
            val fragment = GroupCreateActivity(args)
            fragment.setTitle(getString(R.string.FenixExceptions))
            fragment.setShowDiscardConfirm(true)
            fragment.setDelegate { _, _, ids ->
                FenixConfig.setPrivacyExceptionLongList(ids)
                listView.adapter?.update(true)
            }
            presentFragment(fragment)
        } else {
            val fragment = PrivacyUsersActivity(PrivacyUsersActivity.TYPE_PRIVACY, currentIds, false, false)
            fragment.setCustomTitle(getString(R.string.FenixExceptions))
            fragment.setDelegate { ids, _ ->
                FenixConfig.setPrivacyExceptionLongList(ids)
                listView.adapter?.update(true)
            }
            presentFragment(fragment)
        }
    }
}
