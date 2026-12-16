/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import android.graphics.Color
import android.util.SparseIntArray
import androidx.core.graphics.ColorUtils
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.INavigationLayout
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeBind
import org.telegram.ui.Stories.StoriesUtilities

/**
 * Central recoloring engine for FenixGram's Monochrome UI.
 *
 * Recolors theme keys, profile backgrounds/accents, and story rings based on either the active
 * theme's primary tone or a user-chosen custom color, respecting per-element toggles.
 */
object FenixMonochromeManager {

    private const val CAT_NONE = 0
    private const val CAT_LINKS = 1
    private const val CAT_LINKS_ALPHA = 2
    private const val CAT_BUTTONS = 3
    private const val CAT_ON_BUTTON = 4
    private const val CAT_SECONDARY_TEXT = 5
    private const val CAT_PROFILE_BG = 6
    private const val CAT_PROFILE_ACCENT = 7
    private const val CAT_STORY_RINGS = 8
    private const val CAT_OTHER_ACCENTS = 9

    @Volatile
    @JvmStatic
    var version: Int = 1
        private set

    private val resolvingRaw = ThreadLocal<Boolean>()

    @Volatile
    private var keyMap: SparseIntArray? = null

    private fun getKeyMap(): SparseIntArray {
        keyMap?.let { return it }
        return synchronized(this) {
            keyMap?.let { return it }
            val map = SparseIntArray(128)

            // Links
            map.put(Theme.key_windowBackgroundWhiteLinkText, CAT_LINKS)
            map.put(Theme.key_chat_messageLinkIn, CAT_LINKS)
            map.put(Theme.key_chat_messageLinkOut, CAT_LINKS)
            map.put(Theme.key_chat_serviceLink, CAT_LINKS)
            map.put(Theme.key_dialogTextLink, CAT_LINKS)
            map.put(Theme.key_share_linkText, CAT_LINKS)
            map.put(Theme.key_chat_inReplyMediaMessageSelectedText, CAT_LINKS)
            map.put(Theme.key_chat_outReplyMediaMessageSelectedText, CAT_LINKS)
            map.put(Theme.key_chat_inReplyLine, CAT_LINKS)
            map.put(Theme.key_chat_outReplyLine, CAT_LINKS)
            map.put(Theme.key_chat_outReplyLine2, CAT_LINKS)
            map.put(Theme.key_chat_compact_outReplyLine, CAT_LINKS)
            map.put(Theme.key_windowBackgroundWhiteLinkSelection, CAT_LINKS_ALPHA)
            map.put(Theme.key_dialogLinkSelection, CAT_LINKS_ALPHA)
            map.put(Theme.key_chat_linkSelectBackground, CAT_LINKS_ALPHA)
            map.put(Theme.key_chat_outLinkSelectBackground, CAT_LINKS_ALPHA)

            // Buttons & interactive controls
            map.put(Theme.key_featuredStickers_addButton, CAT_BUTTONS)
            map.put(Theme.key_featuredStickers_addButton2, CAT_BUTTONS)
            map.put(Theme.key_featuredStickers_addButtonPressed, CAT_BUTTONS)
            map.put(Theme.key_featuredStickers_addedIcon, CAT_BUTTONS)
            map.put(Theme.key_chats_actionBackground, CAT_BUTTONS)
            map.put(Theme.key_chats_actionPressedBackground, CAT_BUTTONS)
            map.put(Theme.key_dialogFloatingButton, CAT_BUTTONS)
            map.put(Theme.key_dialogFloatingButtonPressed, CAT_BUTTONS)
            map.put(Theme.key_profile_actionBackground, CAT_BUTTONS)
            map.put(Theme.key_profile_actionPressedBackground, CAT_BUTTONS)
            map.put(Theme.key_location_actionBackground, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueButton, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueIcon, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueText, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueText2, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueText3, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueText4, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueText5, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueText6, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueText7, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteBlueHeader, CAT_BUTTONS)
            map.put(Theme.key_windowBackgroundWhiteValueText, CAT_BUTTONS)
            map.put(Theme.key_dialogTextBlue, CAT_BUTTONS)
            map.put(Theme.key_dialogTextBlue2, CAT_BUTTONS)
            map.put(Theme.key_dialogTextBlue4, CAT_BUTTONS)
            map.put(Theme.key_dialogButton, CAT_BUTTONS)
            map.put(Theme.key_dialogButtonSelector, CAT_BUTTONS)
            map.put(Theme.key_chat_messagePanelSend, CAT_BUTTONS)
            map.put(Theme.key_switchTrackChecked, CAT_BUTTONS)
            map.put(Theme.key_switchTrackBlueChecked, CAT_BUTTONS)
            map.put(Theme.key_switch2TrackChecked, CAT_BUTTONS)
            map.put(Theme.key_checkbox, CAT_BUTTONS)
            map.put(Theme.key_checkboxSquareBackground, CAT_BUTTONS)
            map.put(Theme.key_dialogCheckboxSquareBackground, CAT_BUTTONS)
            map.put(Theme.key_dialogRoundCheckBox, CAT_BUTTONS)
            map.put(Theme.key_radioBackgroundChecked, CAT_BUTTONS)
            map.put(Theme.key_dialogRadioBackgroundChecked, CAT_BUTTONS)
            map.put(Theme.key_chat_attachCheckBoxBackground, CAT_BUTTONS)
            map.put(Theme.key_undo_cancelColor, CAT_BUTTONS)

            // On-button icons/checkmarks
            map.put(Theme.key_featuredStickers_buttonText, CAT_ON_BUTTON)
            map.put(Theme.key_chats_actionIcon, CAT_ON_BUTTON)
            map.put(Theme.key_dialogFloatingIcon, CAT_ON_BUTTON)
            map.put(Theme.key_profile_actionIcon, CAT_ON_BUTTON)
            map.put(Theme.key_location_actionIcon, CAT_ON_BUTTON)
            map.put(Theme.key_checkboxCheck, CAT_ON_BUTTON)
            map.put(Theme.key_checkboxSquareCheck, CAT_ON_BUTTON)
            map.put(Theme.key_dialogCheckboxSquareCheck, CAT_ON_BUTTON)
            map.put(Theme.key_dialogRoundCheckBoxCheck, CAT_ON_BUTTON)
            map.put(Theme.key_chat_attachCheckBoxCheck, CAT_ON_BUTTON)

            // Secondary text & subtitles
            map.put(Theme.key_windowBackgroundWhiteGrayText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteGrayText2, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteGrayText3, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteGrayText4, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteGrayText5, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteGrayText6, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteGrayText7, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteGrayText8, CAT_SECONDARY_TEXT)
            map.put(Theme.key_windowBackgroundWhiteHintText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_dialogTextGray, CAT_SECONDARY_TEXT)
            map.put(Theme.key_dialogTextGray2, CAT_SECONDARY_TEXT)
            map.put(Theme.key_dialogTextGray3, CAT_SECONDARY_TEXT)
            map.put(Theme.key_dialogTextGray4, CAT_SECONDARY_TEXT)
            map.put(Theme.key_dialogTextHint, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chats_message, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chats_messageArchived, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chats_message_threeLines, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chats_date, CAT_SECONDARY_TEXT)
            map.put(Theme.key_actionBarDefaultSubtitle, CAT_SECONDARY_TEXT)
            map.put(Theme.key_profile_status, CAT_SECONDARY_TEXT)
            map.put(Theme.key_avatar_subtitleInProfileBlue, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_inTimeText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_outTimeText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_inTimeSelectedText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_outTimeSelectedText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_groupcreate_hintText, CAT_SECONDARY_TEXT)

            // Profile backgrounds
            map.put(Theme.key_avatar_backgroundActionBarBlue, CAT_PROFILE_BG)
            map.put(Theme.key_avatar_backgroundInProfileBlue, CAT_PROFILE_BG)

            // Profile accents
            map.put(Theme.key_profile_verifiedBackground, CAT_PROFILE_ACCENT)
            map.put(Theme.key_profile_creatorIcon, CAT_PROFILE_ACCENT)
            map.put(Theme.key_profile_tabSelectedLine, CAT_PROFILE_ACCENT)
            map.put(Theme.key_profile_tabSelectedText, CAT_PROFILE_ACCENT)
            for (k in Theme.keys_avatar_nameInMessage) {
                map.put(k, CAT_PROFILE_ACCENT)
            }

            // Story rings & outlines
            map.put(Theme.key_stories_circle1, CAT_STORY_RINGS)
            map.put(Theme.key_stories_circle2, CAT_STORY_RINGS)
            map.put(Theme.key_stories_circle_dialog1, CAT_STORY_RINGS)
            map.put(Theme.key_stories_circle_dialog2, CAT_STORY_RINGS)
            map.put(Theme.key_stories_circle_closeFriends1, CAT_STORY_RINGS)
            map.put(Theme.key_stories_circle_closeFriends2, CAT_STORY_RINGS)
            map.put(Theme.key_stories_circle_live1, CAT_STORY_RINGS)
            map.put(Theme.key_stories_circle_live2, CAT_STORY_RINGS)

            // Other UI accents
            map.put(Theme.key_actionBarTabActiveText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_actionBarTabLine, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_unreadCounter, CAT_OTHER_ACCENTS)
            map.put(Theme.key_topics_unreadCounter, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_sentCheck, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_sentReadCheck, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outSentCheck, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outSentCheckRead, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outSentCheckSelected, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outSentCheckReadSelected, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_onlineCircle, CAT_OTHER_ACCENTS)
            map.put(Theme.key_windowBackgroundWhiteInputFieldActivated, CAT_OTHER_ACCENTS)
            map.put(Theme.key_dialogInputFieldActivated, CAT_OTHER_ACCENTS)
            map.put(Theme.key_progressCircle, CAT_OTHER_ACCENTS)
            map.put(Theme.key_player_progress, CAT_OTHER_ACCENTS)
            map.put(Theme.key_player_buttonActive, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_inAudioSeekbarFill, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outAudioSeekbarFill, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_inVoiceSeekbarFill, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outVoiceSeekbarFill, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_inAudioPerformerText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outAudioPerformerText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_fastScrollActive, CAT_OTHER_ACCENTS)
            map.put(Theme.key_featuredStickers_unread, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_pinnedIcon, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_mentionIcon, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_inPreviewLine, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outPreviewLine, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_inSiteNameText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outSiteNameText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_inReplyNameText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_outReplyNameText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_nameMessage, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_nameMessage_threeLines, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_actionMessage, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_messagePanelVoiceBackground, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_emojiPanelIconSelected, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_emojiPanelStickerPackSelectorLine, CAT_OTHER_ACCENTS)
            map.put(Theme.key_glass_tabSelected, CAT_OTHER_ACCENTS)
            map.put(Theme.key_glass_tabSelectedText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_unreadCounterText, CAT_ON_BUTTON)

            keyMap = map
            map
        }
    }

    @JvmStatic
    fun isActive(): Boolean = FenixConfig.monochromeUi

    @JvmStatic
    fun shouldRecolorProfileBackground(): Boolean =
        FenixConfig.monochromeUi && FenixConfig.monochromeProfileBackground

    @JvmStatic
    fun shouldRecolorProfileAccent(): Boolean =
        FenixConfig.monochromeUi && FenixConfig.monochromeProfileAccent

    @JvmStatic
    fun shouldRecolorStoryRings(): Boolean =
        FenixConfig.monochromeUi && FenixConfig.monochromeStoryRings

    @JvmStatic
    fun invalidateCache() {
        version++
    }

    @JvmStatic
    fun applyChanges(parentLayout: INavigationLayout?) {
        invalidateCache()
        Theme.applyCommonTheme()
        Theme.applyProfileTheme()
        StoriesUtilities.updateColors()
        ThemeBind.updateAll()
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.didSetNewTheme, false, false, true)
        NotificationCenter.getInstance(UserConfig.selectedAccount).postNotificationName(NotificationCenter.didSetNewTheme, false, false, true)
        parentLayout?.rebuildFragments(0)
    }

    @JvmStatic
    fun resolveBaseColor(resourcesProvider: Theme.ResourcesProvider? = null): Int {
        if (FenixConfig.monochromeCustomColorEnabled) {
            return ColorUtils.setAlphaComponent(FenixConfig.monochromeCustomColor, 255)
        }
        val wasResolving = resolvingRaw.get() == true
        resolvingRaw.set(true)
        return try {
            var raw = Theme.getColorRawWithoutMonochrome(Theme.key_featuredStickers_addButton, resourcesProvider)
            if (Color.alpha(raw) == 0) {
                raw = Theme.getColorRawWithoutMonochrome(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider)
            }
            if (Color.alpha(raw) == 0) 0xFF8E8E93.toInt() else ColorUtils.setAlphaComponent(raw, 255)
        } finally {
            resolvingRaw.set(wasResolving)
        }
    }

    private fun adaptLightness(baseColor: Int, minL: Float, maxL: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(ColorUtils.setAlphaComponent(baseColor, 255), hsl)
        hsl[2] = hsl[2].coerceIn(minL, maxL)
        return ColorUtils.HSLToColor(hsl)
    }

    private fun isDarkContext(resourcesProvider: Theme.ResourcesProvider?): Boolean {
        return resourcesProvider?.isDark ?: Theme.isCurrentThemeDark()
    }

    @JvmStatic
    fun getLinkColor(isDark: Boolean, base: Int = resolveBaseColor()): Int {
        return if (isDark) adaptLightness(base, 0.64f, 0.88f) else adaptLightness(base, 0.25f, 0.48f)
    }

    @JvmStatic
    fun getButtonColor(isDark: Boolean, base: Int = resolveBaseColor()): Int {
        return if (isDark) adaptLightness(base, 0.36f, 0.78f) else adaptLightness(base, 0.28f, 0.54f)
    }

    @JvmStatic
    fun getOnButtonColor(buttonColor: Int): Int {
        return if (ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(buttonColor, 255)) > 0.42) {
            0xFF1A1A1D.toInt()
        } else {
            0xFFFFFFFF.toInt()
        }
    }

    @JvmStatic
    fun getSecondaryTextColor(isDark: Boolean, base: Int, originalColor: Int): Int {
        val tint = if (isDark) adaptLightness(base, 0.56f, 0.76f) else adaptLightness(base, 0.34f, 0.54f)
        val blended = ColorUtils.blendARGB(ColorUtils.setAlphaComponent(originalColor, 255), tint, 0.42f)
        return ColorUtils.setAlphaComponent(blended, Color.alpha(originalColor))
    }

    @JvmStatic
    fun getProfileBgColor1(isDark: Boolean): Int {
        val base = resolveBaseColor()
        return if (isDark) adaptLightness(base, 0.20f, 0.34f) else adaptLightness(base, 0.48f, 0.64f)
    }

    @JvmStatic
    fun getProfileBgColor2(isDark: Boolean): Int {
        val base = resolveBaseColor()
        return if (isDark) adaptLightness(base, 0.12f, 0.24f) else adaptLightness(base, 0.38f, 0.54f)
    }

    @JvmStatic
    fun getProfileAccentColor(isDark: Boolean, slotIndex: Int): Int {
        val base = resolveBaseColor()
        val shift = when (slotIndex.coerceIn(0, 5)) {
            0 -> 0.0f
            1 -> 0.08f
            2 -> -0.06f
            3 -> 0.14f
            4 -> -0.10f
            else -> 0.04f
        }
        val minL = if (isDark) 0.52f else 0.26f
        val maxL = if (isDark) 0.84f else 0.56f
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(base, hsl)
        hsl[2] = (hsl[2] + shift).coerceIn(minL, maxL)
        return ColorUtils.HSLToColor(hsl)
    }

    @JvmStatic
    fun getStoryRingColor1(isDark: Boolean): Int {
        val base = resolveBaseColor()
        return if (isDark) adaptLightness(base, 0.62f, 0.86f) else adaptLightness(base, 0.32f, 0.56f)
    }

    @JvmStatic
    fun getStoryRingColor2(isDark: Boolean): Int {
        val base = resolveBaseColor()
        return if (isDark) adaptLightness(base, 0.44f, 0.68f) else adaptLightness(base, 0.22f, 0.44f)
    }

    @JvmStatic
    fun transformColor(key: Int, originalColor: Int, provider: Theme.ResourcesProvider?): Int {
        if (!FenixConfig.monochromeUi || resolvingRaw.get() == true) {
            return originalColor
        }
        val cat = getKeyMap().get(key, CAT_NONE)
        if (cat == CAT_NONE) {
            return originalColor
        }
        val enabled = when (cat) {
            CAT_LINKS, CAT_LINKS_ALPHA -> FenixConfig.monochromeLinks
            CAT_BUTTONS -> FenixConfig.monochromeButtons
            CAT_ON_BUTTON -> FenixConfig.monochromeButtons || FenixConfig.monochromeOtherAccents
            CAT_SECONDARY_TEXT -> FenixConfig.monochromeSecondaryText
            CAT_PROFILE_BG -> FenixConfig.monochromeProfileBackground
            CAT_PROFILE_ACCENT -> FenixConfig.monochromeProfileAccent
            CAT_STORY_RINGS -> FenixConfig.monochromeStoryRings
            CAT_OTHER_ACCENTS -> FenixConfig.monochromeOtherAccents
            else -> false
        }
        if (!enabled) {
            return originalColor
        }

        val alpha = Color.alpha(originalColor)
        if (alpha == 0) {
            return originalColor
        }

        val isDark = isDarkContext(provider)
        val base = resolveBaseColor(provider)
        val recolored = when (cat) {
            CAT_LINKS -> getLinkColor(isDark, base)
            CAT_LINKS_ALPHA -> {
                val link = getLinkColor(isDark, base)
                ColorUtils.setAlphaComponent(link, alpha.coerceAtMost(72))
            }
            CAT_BUTTONS -> getButtonColor(isDark, base)
            CAT_ON_BUTTON -> {
                if (key == Theme.key_chats_unreadCounterText) {
                    getOnButtonColor(getButtonColor(isDark, base))
                } else if (FenixConfig.monochromeButtons) {
                    getOnButtonColor(getButtonColor(isDark, base))
                } else {
                    return originalColor
                }
            }
            CAT_SECONDARY_TEXT -> return getSecondaryTextColor(isDark, base, originalColor)
            CAT_PROFILE_BG -> {
                if (key == Theme.key_avatar_backgroundActionBarBlue) getProfileBgColor2(isDark)
                else getProfileBgColor1(isDark)
            }
            CAT_PROFILE_ACCENT -> getProfileAccentColor(isDark, 0)
            CAT_STORY_RINGS -> {
                if (key == Theme.key_stories_circle2 ||
                    key == Theme.key_stories_circle_dialog2 ||
                    key == Theme.key_stories_circle_closeFriends2 ||
                    key == Theme.key_stories_circle_live2
                ) {
                    getStoryRingColor2(isDark)
                } else {
                    getStoryRingColor1(isDark)
                }
            }
            CAT_OTHER_ACCENTS -> {
                if (key == Theme.key_chats_sentReadCheck ||
                    key == Theme.key_chat_outSentCheckRead ||
                    key == Theme.key_chat_outSentCheckReadSelected
                ) {
                    getLinkColor(isDark, base)
                } else {
                    getButtonColor(isDark, base)
                }
            }
            else -> return originalColor
        }
        return ColorUtils.setAlphaComponent(recolored, alpha)
    }
}
