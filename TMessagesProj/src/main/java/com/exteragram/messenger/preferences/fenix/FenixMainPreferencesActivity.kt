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
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController.formatPluralString
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.browser.Browser
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.LaunchActivity
import org.telegram.ui.community.CommunitySheet
import java.util.ArrayList

class FenixMainPreferencesActivity : BasePreferencesActivity(), NotificationCenter.NotificationCenterDelegate {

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
    private var communityRequested = false
    private var waitingToOpenCommunity = false
    private var pendingOpenCommunityDialog: AlertDialog? = null

    override fun getTitle(): String = getString(R.string.FenixPreferences)
    override fun needHideTitle(): Boolean = true

    override fun onFragmentCreate(): Boolean {
        notificationCenter.addWeakObserver(this, NotificationCenter.chatInfoDidLoad)
        notificationCenter.addWeakObserver(this, NotificationCenter.userInfoDidLoad)
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        notificationCenter.removeObserver(this, NotificationCenter.chatInfoDidLoad)
        notificationCenter.removeObserver(this, NotificationCenter.userInfoDidLoad)
        dismissPendingCommunityDialog()
        super.onFragmentDestroy()
    }

    override fun createView(context: Context): View {
        headerSettingsCell = FenixHeaderSettingsCell(context)
        fragmentView = super.createView(context)
        if (parentLayout?.isRightLayout == true) {
            actionBar.setBackButtonImage(R.drawable.ic_ab_close)
        }
        requestCommunity()
        return fragmentView
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asCustomShadow(headerSettingsCell, 198).setId(FenixPreferenceItem.HEADER_CELL.id))

        items.add(UItem.asHeader(getString(R.string.Categories)))
        items.add(uButton(FenixPreferenceItem.GENERAL_CATEGORY, getString(R.string.General), R.drawable.msg_media, linkAlias = "fenixGeneral"))
        items.add(uButton(FenixPreferenceItem.APPEARANCE_CATEGORY, getString(R.string.Appearance), R.drawable.msg_theme, linkAlias = "fenixAppearance"))
        items.add(uButton(FenixPreferenceItem.MUSIC_CATEGORY, getString(R.string.FenixMusic), R.drawable.ic_fenix_music, linkAlias = "fenixMusic"))
        items.add(uButton(FenixPreferenceItem.OTHER_CATEGORY, getString(R.string.LocalOther), R.drawable.msg_fave, linkAlias = "fenixOther"))
        items.add(UItem.asShadow())

        items.add(UItem.asHeader(getString(R.string.Links)))
        val community = findCommunity()
        val linkedPeers = community?.let { messagesController.getChatFull(it.id)?.linked_peers }
        val peer: TLObject? = community ?: findSourcePeer()
        val title = community?.title ?: getString(R.string.FenixCommunity)
        val subtitle = if (!linkedPeers.isNullOrEmpty()) {
            formatPluralString("CommunityWithChats", linkedPeers.size)
        } else {
            getString(R.string.FenixCommunitySubtitle)
        }
        items.add(
            CommunityCardCell.Factory.of(
                FenixPreferenceItem.COMMUNITY.id,
                peer,
                title,
                subtitle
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
            FenixPreferenceItem.COMMUNITY -> openFenixCommunity()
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

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        when (id) {
            NotificationCenter.userInfoDidLoad -> {
                val uid = args.getOrNull(0) as? Long ?: return
                val sourceUser = findSourcePeer() as? TLRPC.User ?: return
                if (uid == sourceUser.id) {
                    onCommunityCandidateUpdated(showUnavailableIfWaiting = true)
                }
            }
            NotificationCenter.chatInfoDidLoad -> {
                val chatFull = args.getOrNull(0) as? TLRPC.ChatFull ?: return
                val sourceChat = findSourcePeer() as? TLRPC.Chat
                val cid = findLinkedCommunityId()
                if ((sourceChat != null && chatFull.id == sourceChat.id) || (cid != 0L && chatFull.id == cid)) {
                    onCommunityCandidateUpdated(showUnavailableIfWaiting = false)
                }
            }
        }
    }

    private fun openFenixCommunity() {
        val community = findCommunity()
        if (community != null) {
            showDialog(CommunitySheet(this, community.id))
            return
        }
        val activity = parentActivity ?: return
        waitingToOpenCommunity = true
        pendingOpenCommunityDialog?.dismiss()
        pendingOpenCommunityDialog = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER).apply {
            setCanCancel(true)
            setOnCancelListener {
                waitingToOpenCommunity = false
                pendingOpenCommunityDialog = null
            }
        }
        pendingOpenCommunityDialog?.showDelayed(180)

        val source = findSourcePeer()
        if (source != null) {
            requestCommunityFromSource(source, forceFullReload = true)
        } else {
            messagesController.userNameResolver.resolve(COMMUNITY_SOURCE_USERNAME) { _ ->
                AndroidUtilities.runOnUIThread {
                    val resolved = findSourcePeer()
                    if (resolved != null) {
                        requestCommunityFromSource(resolved, forceFullReload = true)
                    } else if (waitingToOpenCommunity) {
                        dismissPendingCommunityDialog()
                        showCommunityUnavailableBulletin()
                    }
                }
            }
        }
    }

    private fun findSourcePeer(): TLObject? = messagesController.getUserOrChat(COMMUNITY_SOURCE_USERNAME)

    private fun findLinkedCommunityId(): Long = when (val peer = findSourcePeer()) {
        is TLRPC.User -> peer.linked_community_id
        is TLRPC.Chat -> if (ChatObject.isCommunity(peer)) peer.id else peer.linked_community_id
        else -> 0L
    }

    private fun findCommunity(): TLRPC.Chat? =
        findLinkedCommunityId().takeIf { it != 0L }?.let(messagesController::getChat)

    private fun requestCommunity(forceFullReload: Boolean = false) {
        if (!forceFullReload && communityRequested) return
        communityRequested = true
        val source = findSourcePeer()
        if (source != null) {
            requestCommunityFromSource(source, forceFullReload)
            return
        }
        messagesController.userNameResolver.resolve(COMMUNITY_SOURCE_USERNAME) { _ ->
            AndroidUtilities.runOnUIThread {
                findSourcePeer()?.let { requestCommunityFromSource(it, forceFullReload) }
                listView?.adapter?.update(true)
            }
        }
    }

    private fun requestCommunityFromSource(source: TLObject, forceFullReload: Boolean = false) {
        when (source) {
            is TLRPC.User -> {
                val cid = source.linked_community_id
                val community = if (cid != 0L) messagesController.getChat(cid) else null
                if (community == null || forceFullReload) {
                    messagesController.loadFullUser(source, classGuid, true) { _ ->
                        AndroidUtilities.runOnUIThread {
                            onCommunityCandidateUpdated(showUnavailableIfWaiting = true)
                        }
                    }
                }
                if (community != null) {
                    loadCommunityInfo(community)
                    onCommunityCandidateUpdated(showUnavailableIfWaiting = false)
                }
            }
            is TLRPC.Chat -> {
                if (ChatObject.isCommunity(source)) {
                    loadCommunityInfo(source)
                    onCommunityCandidateUpdated(showUnavailableIfWaiting = false)
                } else {
                    val cid = source.linked_community_id
                    val community = if (cid != 0L) messagesController.getChat(cid) else null
                    if (community == null || forceFullReload) {
                        messagesController.loadFullChat(source.id, classGuid, true)
                    }
                    if (community != null) {
                        loadCommunityInfo(community)
                        onCommunityCandidateUpdated(showUnavailableIfWaiting = false)
                    }
                }
            }
        }
    }

    private fun loadCommunityInfo(community: TLRPC.Chat) {
        if (messagesController.getChatFull(community.id) == null) {
            messagesController.loadFullChat(community.id, classGuid, false)
        }
    }

    private fun onCommunityCandidateUpdated(showUnavailableIfWaiting: Boolean) {
        val community = findCommunity()
        if (community != null) {
            loadCommunityInfo(community)
            if (waitingToOpenCommunity) {
                dismissPendingCommunityDialog()
                showDialog(CommunitySheet(this, community.id))
            }
        } else if (showUnavailableIfWaiting && waitingToOpenCommunity) {
            dismissPendingCommunityDialog()
            showCommunityUnavailableBulletin()
        }
        listView?.adapter?.update(true)
    }

    private fun dismissPendingCommunityDialog() {
        waitingToOpenCommunity = false
        pendingOpenCommunityDialog?.dismiss()
        pendingOpenCommunityDialog = null
    }

    private fun showCommunityUnavailableBulletin() {
        BulletinFactory.of(this)
            .createSimpleBulletin(R.raw.info, getString(R.string.FenixCommunity), "@$COMMUNITY_SOURCE_USERNAME")
            .show()
    }

    override fun getListTopPadding(topInset: Int): Int =
        topInset + ActionBar.getCurrentActionBarHeight() - AndroidUtilities.dp(20f)

    private companion object {
        const val GITHUB_URL = "https://github.com/kleelan/FenixGram"
        const val COMMUNITY_SOURCE_USERNAME = "FenixGramCommunity"
    }
}
