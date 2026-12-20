/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import android.graphics.Color
import android.os.Build
import android.util.SparseBooleanArray
import android.util.SparseIntArray
import androidx.core.graphics.ColorUtils
import com.exteragram.messenger.utils.ui.MonetUtils
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.INavigationLayout
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeBind
import org.telegram.ui.Stories.StoriesUtilities

/**
 * Central recoloring engine for FenixGram's Monochrome UI.
 *
 * Recolors theme keys, profile backgrounds/accents, and story rings using dedicated per-theme
 * monochrome palettes (or a user-chosen custom color), while enforcing contrast against the actual
 * surface behind message-bubble text (timestamps, reply previews, links, and checks).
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

    private const val SURFACE_APP = 0
    private const val SURFACE_IN_BUBBLE = 1
    private const val SURFACE_OUT_BUBBLE = 2

    private data class MonochromePalette(
        val base: Int,
        val link: Int,
        val button: Int,
        val secondaryTint: Int,
        val profileBg1: Int,
        val profileBg2: Int,
        val profileAccent: Int,
        val storyRing1: Int,
        val storyRing2: Int,
    )

    @Volatile
    @JvmStatic
    var version: Int = 1
        private set

    private val resolvingRaw = ThreadLocal<Boolean>()

    @Volatile
    private var keyMap: SparseIntArray? = null

    @Volatile
    private var surfaceMap: SparseIntArray? = null

    @Volatile
    private var selectedKeyMap: SparseBooleanArray? = null

    private fun ensureMapsInitialized() {
        if (keyMap != null && surfaceMap != null && selectedKeyMap != null) return
        synchronized(this) {
            if (keyMap != null && surfaceMap != null && selectedKeyMap != null) return

            val map = SparseIntArray(144)
            val surfaces = SparseIntArray(64)
            val selected = SparseBooleanArray(16)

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
            map.put(Theme.key_chat_compact_outTimeText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_inReplyMessageText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_inReplyMediaMessageText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_outReplyMessageText, CAT_SECONDARY_TEXT)
            map.put(Theme.key_chat_outReplyMediaMessageText, CAT_SECONDARY_TEXT)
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
                surfaces.put(k, SURFACE_IN_BUBBLE)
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
            map.put(Theme.key_chat_compact_outCheck, CAT_OTHER_ACCENTS)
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
            map.put(Theme.key_chat_compact_outReplyText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_nameMessage, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_nameMessage_threeLines, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_actionMessage, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_messagePanelVoiceBackground, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_emojiPanelIconSelected, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chat_emojiPanelStickerPackSelectorLine, CAT_OTHER_ACCENTS)
            map.put(Theme.key_glass_tabSelected, CAT_OTHER_ACCENTS)
            map.put(Theme.key_glass_tabSelectedText, CAT_OTHER_ACCENTS)
            map.put(Theme.key_chats_unreadCounterText, CAT_ON_BUTTON)

            // Incoming bubble surface keys
            surfaces.put(Theme.key_chat_messageLinkIn, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inReplyMediaMessageSelectedText, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inReplyLine, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_linkSelectBackground, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inTimeText, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inTimeSelectedText, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inReplyMessageText, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inReplyMediaMessageText, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inAudioSeekbarFill, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inVoiceSeekbarFill, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inAudioPerformerText, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inPreviewLine, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inSiteNameText, SURFACE_IN_BUBBLE)
            surfaces.put(Theme.key_chat_inReplyNameText, SURFACE_IN_BUBBLE)

            // Outgoing bubble surface keys
            surfaces.put(Theme.key_chat_messageLinkOut, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outReplyMediaMessageSelectedText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outReplyLine, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outReplyLine2, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_compact_outReplyLine, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outLinkSelectBackground, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outTimeText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outTimeSelectedText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_compact_outTimeText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outReplyMessageText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outReplyMediaMessageText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outSentCheck, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outSentCheckRead, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outSentCheckSelected, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outSentCheckReadSelected, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_compact_outCheck, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outAudioSeekbarFill, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outVoiceSeekbarFill, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outAudioPerformerText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outPreviewLine, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outSiteNameText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_outReplyNameText, SURFACE_OUT_BUBBLE)
            surfaces.put(Theme.key_chat_compact_outReplyText, SURFACE_OUT_BUBBLE)

            // Selected bubble keys (contrast checked against selected bubble background)
            selected.put(Theme.key_chat_inReplyMediaMessageSelectedText, true)
            selected.put(Theme.key_chat_outReplyMediaMessageSelectedText, true)
            selected.put(Theme.key_chat_inTimeSelectedText, true)
            selected.put(Theme.key_chat_outTimeSelectedText, true)
            selected.put(Theme.key_chat_outSentCheckSelected, true)
            selected.put(Theme.key_chat_outSentCheckReadSelected, true)

            keyMap = map
            surfaceMap = surfaces
            selectedKeyMap = selected
        }
    }

    private fun getKeyMap(): SparseIntArray {
        ensureMapsInitialized()
        return keyMap!!
    }

    private fun getSurface(key: Int): Int {
        ensureMapsInitialized()
        return surfaceMap!!.get(key, SURFACE_APP)
    }

    private fun isSelectedBubbleKey(key: Int): Boolean {
        ensureMapsInitialized()
        return selectedKeyMap!!.get(key, false)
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

    private fun getRawColorSafe(key: Int, provider: Theme.ResourcesProvider?): Int {
        val wasResolving = resolvingRaw.get() == true
        resolvingRaw.set(true)
        return try {
            Theme.getColorRawWithoutMonochrome(key, provider)
        } finally {
            resolvingRaw.set(wasResolving)
        }
    }

    private fun getCompactOutBubbleColorSafe(provider: Theme.ResourcesProvider?): Int {
        val wasResolving = resolvingRaw.get() == true
        resolvingRaw.set(true)
        return try {
            Theme.getCompactOutBubbleColor(provider)
        } finally {
            resolvingRaw.set(wasResolving)
        }
    }

    private fun opaqueOrFallback(color: Int, fallback: Int): Int {
        return if (Color.alpha(color) == 0) fallback else ColorUtils.setAlphaComponent(color, 255)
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

    private fun buildCustomPalette(customColor: Int, isDark: Boolean): MonochromePalette {
        val base = ColorUtils.setAlphaComponent(customColor, 255)
        return if (isDark) {
            MonochromePalette(
                base = base,
                link = adaptLightness(base, 0.64f, 0.88f),
                button = adaptLightness(base, 0.36f, 0.78f),
                secondaryTint = adaptLightness(base, 0.56f, 0.76f),
                profileBg1 = adaptLightness(base, 0.20f, 0.34f),
                profileBg2 = adaptLightness(base, 0.12f, 0.24f),
                profileAccent = adaptLightness(base, 0.52f, 0.84f),
                storyRing1 = adaptLightness(base, 0.62f, 0.86f),
                storyRing2 = adaptLightness(base, 0.44f, 0.68f),
            )
        } else {
            MonochromePalette(
                base = base,
                link = adaptLightness(base, 0.25f, 0.48f),
                button = adaptLightness(base, 0.28f, 0.54f),
                secondaryTint = adaptLightness(base, 0.34f, 0.54f),
                profileBg1 = adaptLightness(base, 0.48f, 0.64f),
                profileBg2 = adaptLightness(base, 0.38f, 0.54f),
                profileAccent = adaptLightness(base, 0.26f, 0.56f),
                storyRing1 = adaptLightness(base, 0.32f, 0.56f),
                storyRing2 = adaptLightness(base, 0.22f, 0.44f),
            )
        }
    }

    private fun buildAdaptiveFallbackPalette(provider: Theme.ResourcesProvider?, isDark: Boolean): MonochromePalette {
        val fallbackBg = if (isDark) 0xFF18191D.toInt() else 0xFFFFFFFF.toInt()
        val appBg = opaqueOrFallback(getRawColorSafe(Theme.key_windowBackgroundWhite, provider), fallbackBg)
        val darkSurface = ColorUtils.calculateLuminance(appBg) < 0.42
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(appBg, hsl)
        hsl[1] = hsl[1].coerceAtMost(0.12f)
        fun tone(lightness: Float): Int {
            hsl[2] = lightness.coerceIn(0f, 1f)
            return ColorUtils.HSLToColor(hsl)
        }
        return if (darkSurface) {
            MonochromePalette(
                base = tone(0.76f),
                link = tone(0.84f),
                button = tone(0.66f),
                secondaryTint = tone(0.64f),
                profileBg1 = tone(0.26f),
                profileBg2 = tone(0.18f),
                profileAccent = tone(0.78f),
                storyRing1 = tone(0.84f),
                storyRing2 = tone(0.62f),
            )
        } else {
            MonochromePalette(
                base = tone(0.38f),
                link = tone(0.24f),
                button = tone(0.32f),
                secondaryTint = tone(0.42f),
                profileBg1 = tone(0.46f),
                profileBg2 = tone(0.36f),
                profileAccent = tone(0.28f),
                storyRing1 = tone(0.34f),
                storyRing2 = tone(0.22f),
            )
        }
    }

    private fun resolvePalette(
        provider: Theme.ResourcesProvider? = null,
        isDarkOverride: Boolean? = null,
    ): MonochromePalette {
        val isDark = isDarkOverride ?: isDarkContext(provider)
        if (FenixConfig.monochromeCustomColorEnabled) {
            return buildCustomPalette(FenixConfig.monochromeCustomColor, isDark)
        }

        val activeTheme = Theme.getActiveTheme()
        val themeName = activeTheme?.name
        if (provider == null || activeTheme == null || activeTheme.isDark == isDark) {
            when (themeName) {
                "Blue" -> return MonochromePalette(
                    base = 0xFF5A6572.toInt(),
                    link = 0xFF3E4A59.toInt(),
                    button = 0xFF4F5B69.toInt(),
                    secondaryTint = 0xFF6B7683.toInt(),
                    profileBg1 = 0xFF6A7786.toInt(),
                    profileBg2 = 0xFF54606E.toInt(),
                    profileAccent = 0xFF465260.toInt(),
                    storyRing1 = 0xFF586574.toInt(),
                    storyRing2 = 0xFF3D4754.toInt(),
                )
                "Day" -> return MonochromePalette(
                    base = 0xFF52525B.toInt(),
                    link = 0xFF27272A.toInt(),
                    button = 0xFF3F3F46.toInt(),
                    secondaryTint = 0xFF71717A.toInt(),
                    profileBg1 = 0xFF71717A.toInt(),
                    profileBg2 = 0xFF52525B.toInt(),
                    profileAccent = 0xFF3F3F46.toInt(),
                    storyRing1 = 0xFF52525B.toInt(),
                    storyRing2 = 0xFF27272A.toInt(),
                )
                "Arctic Blue" -> return MonochromePalette(
                    base = 0xFF546472.toInt(),
                    link = 0xFF344350.toInt(),
                    button = 0xFF465664.toInt(),
                    secondaryTint = 0xFF687785.toInt(),
                    profileBg1 = 0xFF647585.toInt(),
                    profileBg2 = 0xFF4C5D6C.toInt(),
                    profileAccent = 0xFF3E4E5C.toInt(),
                    storyRing1 = 0xFF526373.toInt(),
                    storyRing2 = 0xFF364553.toInt(),
                )
                "Dark Blue" -> return MonochromePalette(
                    base = 0xFFB4C2D0.toInt(),
                    link = 0xFFC8D5E2.toInt(),
                    button = 0xFF8FA2B5.toInt(),
                    secondaryTint = 0xFF8C9EB0.toInt(),
                    profileBg1 = 0xFF364554.toInt(),
                    profileBg2 = 0xFF263340.toInt(),
                    profileAccent = 0xFFB8C7D6.toInt(),
                    storyRing1 = 0xFFC8D5E2.toInt(),
                    storyRing2 = 0xFF8FA2B5.toInt(),
                )
                "Night" -> return MonochromePalette(
                    base = 0xFFD4D4D8.toInt(),
                    link = 0xFFE4E4E7.toInt(),
                    button = 0xFFA1A1AA.toInt(),
                    secondaryTint = 0xFF9CA3AF.toInt(),
                    profileBg1 = 0xFF3F3F46.toInt(),
                    profileBg2 = 0xFF27272A.toInt(),
                    profileAccent = 0xFFD4D4D8.toInt(),
                    storyRing1 = 0xFFE4E4E7.toInt(),
                    storyRing2 = 0xFFA1A1AA.toInt(),
                )
                "Monet Light" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    return MonochromePalette(
                        base = MonetUtils.getColor("n2_700"),
                        link = MonetUtils.getColor("n1_800"),
                        button = MonetUtils.getColor("n2_700"),
                        secondaryTint = MonetUtils.getColor("n2_600"),
                        profileBg1 = MonetUtils.getColor("n2_500"),
                        profileBg2 = MonetUtils.getColor("n2_600"),
                        profileAccent = MonetUtils.getColor("n1_700"),
                        storyRing1 = MonetUtils.getColor("n2_600"),
                        storyRing2 = MonetUtils.getColor("n1_800"),
                    )
                }
                "Monet Dark" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    return MonochromePalette(
                        base = MonetUtils.getColor("n2_200"),
                        link = MonetUtils.getColor("n1_100"),
                        button = MonetUtils.getColor("n2_300"),
                        secondaryTint = MonetUtils.getColor("n2_300"),
                        profileBg1 = MonetUtils.getColor("n2_800"),
                        profileBg2 = MonetUtils.getColor("n1_800"),
                        profileAccent = MonetUtils.getColor("n1_200"),
                        storyRing1 = MonetUtils.getColor("n1_200"),
                        storyRing2 = MonetUtils.getColor("n2_400"),
                    )
                }
                "Monet Black" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    return MonochromePalette(
                        base = MonetUtils.getColor("n1_100"),
                        link = MonetUtils.getColor("n1_50"),
                        button = MonetUtils.getColor("n2_200"),
                        secondaryTint = MonetUtils.getColor("n2_300"),
                        profileBg1 = MonetUtils.getColor("n1_800"),
                        profileBg2 = MonetUtils.getColor("n1_900"),
                        profileAccent = MonetUtils.getColor("n1_100"),
                        storyRing1 = MonetUtils.getColor("n1_100"),
                        storyRing2 = MonetUtils.getColor("n2_300"),
                    )
                }
            }
        }
        return buildAdaptiveFallbackPalette(provider, isDark)
    }

    private fun resolveSurfaceStops(
        surface: Int,
        selected: Boolean,
        provider: Theme.ResourcesProvider?,
    ): IntArray {
        val fallbackBg = if (isDarkContext(provider)) 0xFF18191D.toInt() else 0xFFFFFFFF.toInt()
        val appBg = opaqueOrFallback(getRawColorSafe(Theme.key_windowBackgroundWhite, provider), fallbackBg)
        return when (surface) {
            SURFACE_IN_BUBBLE -> {
                val primaryKey = if (selected) Theme.key_chat_inBubbleSelected else Theme.key_chat_inBubble
                var raw = getRawColorSafe(primaryKey, provider)
                if (Color.alpha(raw) == 0 && selected) {
                    raw = getRawColorSafe(Theme.key_chat_inBubble, provider)
                }
                intArrayOf(opaqueOrFallback(raw, appBg))
            }
            SURFACE_OUT_BUBBLE -> {
                val isCompact = provider?.isCompactMode == true || (provider == null && SharedConfig.compactMode)
                if (isCompact) {
                    return intArrayOf(opaqueOrFallback(getCompactOutBubbleColorSafe(provider), appBg))
                }
                val primaryKey = if (selected) Theme.key_chat_outBubbleSelected else Theme.key_chat_outBubble
                var raw = getRawColorSafe(primaryKey, provider)
                if (Color.alpha(raw) == 0 && selected) {
                    raw = getRawColorSafe(Theme.key_chat_outBubble, provider)
                }
                val baseBubble = opaqueOrFallback(raw, appBg)
                val g1 = getRawColorSafe(Theme.key_chat_outBubbleGradient1, provider)
                if (g1 != 0 && Color.alpha(g1) > 0) {
                    val stops = ArrayList<Int>(4)
                    stops.add(baseBubble)
                    stops.add(ColorUtils.setAlphaComponent(g1, 255))
                    val g2 = getRawColorSafe(Theme.key_chat_outBubbleGradient2, provider)
                    if (g2 != 0 && Color.alpha(g2) > 0) {
                        stops.add(ColorUtils.setAlphaComponent(g2, 255))
                    }
                    val g3 = getRawColorSafe(Theme.key_chat_outBubbleGradient3, provider)
                    if (g3 != 0 && Color.alpha(g3) > 0) {
                        stops.add(ColorUtils.setAlphaComponent(g3, 255))
                    }
                    stops.toIntArray()
                } else {
                    intArrayOf(baseBubble)
                }
            }
            else -> intArrayOf(appBg)
        }
    }

    private fun minContrastWithAlpha(rgb: Int, alpha: Int, surfaceStops: IntArray): Double {
        val color = ColorUtils.setAlphaComponent(rgb, alpha.coerceIn(0, 255))
        var minC = Double.MAX_VALUE
        for (bg in surfaceStops) {
            val composited = if (alpha >= 255) color else ColorUtils.compositeColors(color, bg)
            val c = ColorUtils.calculateContrast(composited, bg)
            if (c < minC) {
                minC = c
            }
        }
        return if (minC == Double.MAX_VALUE) 1.0 else minC
    }

    private fun ensureContrast(
        rgbCandidate: Int,
        alpha: Int,
        surfaceStops: IntArray,
        minContrast: Double,
    ): Int {
        val clampedAlpha = alpha.coerceIn(1, 255)
        if (minContrastWithAlpha(rgbCandidate, clampedAlpha, surfaceStops) >= minContrast) {
            return ColorUtils.setAlphaComponent(rgbCandidate, clampedAlpha)
        }

        var lumSum = 0.0
        for (bg in surfaceStops) {
            lumSum += ColorUtils.calculateLuminance(bg)
        }
        val avgLum = if (surfaceStops.isNotEmpty()) lumSum / surfaceStops.size else 0.0
        val lighten = avgLum < 0.42

        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(ColorUtils.setAlphaComponent(rgbCandidate, 255), hsl)
        if (lighten && hsl[2] > 0.88f) {
            hsl[1] = hsl[1].coerceAtMost(0.25f)
        } else if (!lighten && hsl[2] < 0.12f) {
            hsl[1] = hsl[1].coerceAtMost(0.25f)
        }

        val startL = hsl[2]
        val extremeL = if (lighten) 0.97f else 0.06f

        fun colorAtLightness(lightness: Float): Int {
            val arr = floatArrayOf(hsl[0], hsl[1], lightness.coerceIn(0f, 1f))
            if ((lighten && lightness > 0.88f) || (!lighten && lightness < 0.12f)) {
                arr[1] = arr[1].coerceAtMost(0.25f)
            }
            return ColorUtils.HSLToColor(arr)
        }

        fun solveLightness(a: Int): Int? {
            if (minContrastWithAlpha(colorAtLightness(startL), a, surfaceStops) >= minContrast) {
                return colorAtLightness(startL)
            }
            if (minContrastWithAlpha(colorAtLightness(extremeL), a, surfaceStops) < minContrast) {
                return null
            }
            var lo = if (lighten) startL else extremeL
            var hi = if (lighten) extremeL else startL
            for (i in 0 until 12) {
                val mid = (lo + hi) * 0.5f
                val ok = minContrastWithAlpha(colorAtLightness(mid), a, surfaceStops) >= minContrast
                if (lighten) {
                    if (ok) hi = mid else lo = mid
                } else {
                    if (ok) lo = mid else hi = mid
                }
            }
            return colorAtLightness(if (lighten) hi else lo)
        }

        solveLightness(clampedAlpha)?.let {
            return ColorUtils.setAlphaComponent(it, clampedAlpha)
        }

        // Alpha was too translucent to reach minContrast even at extreme lightness; raise alpha first
        // and then re-solve lightness so we keep a balanced tint instead of jumping straight to white/black.
        val extremeColor = colorAtLightness(extremeL)
        if (clampedAlpha < 255 && minContrastWithAlpha(extremeColor, 255, surfaceStops) >= minContrast) {
            var loA = clampedAlpha
            var hiA = 255
            while (loA < hiA) {
                val midA = (loA + hiA) ushr 1
                if (minContrastWithAlpha(extremeColor, midA, surfaceStops) >= minContrast) {
                    hiA = midA
                } else {
                    loA = midA + 1
                }
            }
            val effectiveAlpha = hiA.coerceIn(clampedAlpha, 255)
            val resolved = solveLightness(effectiveAlpha) ?: extremeColor
            return ColorUtils.setAlphaComponent(resolved, effectiveAlpha)
        }

        // Multi-stop gradient spanning both bright and dark colors: pick whichever extreme maximizes worst-case contrast.
        val fallbackAlpha = clampedAlpha.coerceAtLeast(235)
        val lightExtreme = colorAtLightness(0.96f)
        val darkExtreme = colorAtLightness(0.08f)
        val lightContrast = minContrastWithAlpha(lightExtreme, fallbackAlpha, surfaceStops)
        val darkContrast = minContrastWithAlpha(darkExtreme, fallbackAlpha, surfaceStops)
        val best = if (lightContrast >= darkContrast) lightExtreme else darkExtreme
        return ColorUtils.setAlphaComponent(best, fallbackAlpha)
    }

    @JvmStatic
    fun resolveBaseColor(resourcesProvider: Theme.ResourcesProvider? = null): Int {
        return resolvePalette(resourcesProvider).base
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
        return resolvePalette(isDarkOverride = isDark).profileBg1
    }

    @JvmStatic
    fun getProfileBgColor2(isDark: Boolean): Int {
        return resolvePalette(isDarkOverride = isDark).profileBg2
    }

    @JvmStatic
    fun getProfileAccentColor(isDark: Boolean, slotIndex: Int): Int {
        val base = resolvePalette(isDarkOverride = isDark).profileAccent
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
        ColorUtils.colorToHSL(ColorUtils.setAlphaComponent(base, 255), hsl)
        hsl[2] = (hsl[2] + shift).coerceIn(minL, maxL)
        return ColorUtils.HSLToColor(hsl)
    }

    @JvmStatic
    fun getStoryRingColor1(isDark: Boolean): Int {
        return resolvePalette(isDarkOverride = isDark).storyRing1
    }

    @JvmStatic
    fun getStoryRingColor2(isDark: Boolean): Int {
        return resolvePalette(isDarkOverride = isDark).storyRing2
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

        val surface = getSurface(key)
        val isBubble = surface == SURFACE_IN_BUBBLE || surface == SURFACE_OUT_BUBBLE
        val palette = resolvePalette(provider)

        return when (cat) {
            CAT_LINKS -> {
                val stops = resolveSurfaceStops(surface, isSelectedBubbleKey(key), provider)
                ensureContrast(palette.link, alpha, stops, if (isBubble) 4.5 else 4.2)
            }
            CAT_LINKS_ALPHA -> {
                val stops = resolveSurfaceStops(surface, isSelectedBubbleKey(key), provider)
                val linkRgb = ensureContrast(palette.link, 255, stops, if (isBubble) 4.5 else 4.2)
                val targetAlpha = if (isBubble) alpha.coerceIn(36, 72) else alpha.coerceAtMost(72)
                ColorUtils.setAlphaComponent(linkRgb, targetAlpha)
            }
            CAT_BUTTONS -> {
                val stops = resolveSurfaceStops(surface, isSelectedBubbleKey(key), provider)
                ensureContrast(palette.button, alpha, stops, 3.0)
            }
            CAT_ON_BUTTON -> {
                if (key == Theme.key_chats_unreadCounterText || FenixConfig.monochromeButtons) {
                    ColorUtils.setAlphaComponent(getOnButtonColor(palette.button), alpha)
                } else {
                    originalColor
                }
            }
            CAT_SECONDARY_TEXT -> {
                val blended = ColorUtils.blendARGB(
                    ColorUtils.setAlphaComponent(originalColor, 255),
                    ColorUtils.setAlphaComponent(palette.secondaryTint, 255),
                    0.42f,
                )
                val stops = resolveSurfaceStops(surface, isSelectedBubbleKey(key), provider)
                ensureContrast(blended, alpha, stops, if (isBubble) 3.8 else 3.6)
            }
            CAT_PROFILE_BG -> {
                val bg = if (key == Theme.key_avatar_backgroundActionBarBlue) palette.profileBg2 else palette.profileBg1
                ColorUtils.setAlphaComponent(bg, alpha)
            }
            CAT_PROFILE_ACCENT -> {
                if (isBubble) {
                    val stops = resolveSurfaceStops(surface, isSelectedBubbleKey(key), provider)
                    ensureContrast(palette.profileAccent, alpha, stops, 4.5)
                } else {
                    ColorUtils.setAlphaComponent(palette.profileAccent, alpha)
                }
            }
            CAT_STORY_RINGS -> {
                val ring = if (key == Theme.key_stories_circle2 ||
                    key == Theme.key_stories_circle_dialog2 ||
                    key == Theme.key_stories_circle_closeFriends2 ||
                    key == Theme.key_stories_circle_live2
                ) {
                    palette.storyRing2
                } else {
                    palette.storyRing1
                }
                ColorUtils.setAlphaComponent(ring, alpha)
            }
            CAT_OTHER_ACCENTS -> {
                val isReadCheckOrLinkLike = key == Theme.key_chats_sentReadCheck ||
                    key == Theme.key_chat_outSentCheckRead ||
                    key == Theme.key_chat_outSentCheckReadSelected ||
                    key == Theme.key_chat_compact_outCheck
                val candidate = if (isReadCheckOrLinkLike) palette.link else palette.button
                val stops = resolveSurfaceStops(surface, isSelectedBubbleKey(key), provider)
                ensureContrast(candidate, alpha, stops, if (isBubble) 4.5 else 3.0)
            }
            else -> originalColor
        }
    }
}
