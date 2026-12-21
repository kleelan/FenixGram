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

    private const val PAL_BASE = 0
    private const val PAL_LINK = 1
    private const val PAL_BUTTON = 2
    private const val PAL_SECONDARY_TINT = 3
    private const val PAL_PROFILE_BG_1 = 4
    private const val PAL_PROFILE_BG_2 = 5
    private const val PAL_PROFILE_ACCENT = 6
    private const val PAL_STORY_RING_1 = 7
    private const val PAL_STORY_RING_2 = 8

    /**
     * Thread-local O(1) open-addressed primitive cache for `transformColor` (0 locks, 0 allocations).
     * Invalidated automatically whenever the `(version, theme, flags, customColor)` signature changes.
     */
    private class ColorCacheTable {
        var signature: Long = Long.MIN_VALUE
        var count: Int = 0
        val keys = LongArray(1024)
        val values = IntArray(1024)
        val used = BooleanArray(1024)

        fun reset(newSig: Long) {
            signature = newSig
            count = 0
            java.util.Arrays.fill(used, false)
        }

        fun get(k: Long, fallbackSentinel: Int): Int {
            var idx = (((k ushr 32) xor k).toInt() * -1640531527) ushr 22
            while (used[idx]) {
                if (keys[idx] == k) return values[idx]
                idx = (idx + 1) and 1023
            }
            return fallbackSentinel
        }

        fun put(k: Long, v: Int) {
            if (count >= 768) {
                reset(signature)
            }
            var idx = (((k ushr 32) xor k).toInt() * -1640531527) ushr 22
            while (used[idx]) {
                if (keys[idx] == k) {
                    values[idx] = v
                    return
                }
                idx = (idx + 1) and 1023
            }
            used[idx] = true
            keys[idx] = k
            values[idx] = v
            count++
        }
    }

    private class StopScratch {
        var s0 = 0
        var s1 = 0
        var s2 = 0
        var s3 = 0
        var count = 0
    }

    @Volatile
    @JvmStatic
    var version: Int = 1
        private set

    private val resolvingDepth = object : ThreadLocal<IntArray>() {
        override fun initialValue(): IntArray = IntArray(1)
    }

    private val colorCache = object : ThreadLocal<ColorCacheTable>() {
        override fun initialValue(): ColorCacheTable = ColorCacheTable()
    }

    private val paletteScratch = object : ThreadLocal<IntArray>() {
        override fun initialValue(): IntArray = IntArray(FenixNativeBridge.PALETTE_SIZE)
    }

    private val stopScratch = object : ThreadLocal<StopScratch>() {
        override fun initialValue(): StopScratch = StopScratch()
    }

    private val hslScratch = object : ThreadLocal<FloatArray>() {
        override fun initialValue(): FloatArray = FloatArray(3)
    }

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
        val depth = resolvingDepth.get()!!
        depth[0]++
        return try {
            Theme.getColorRawWithoutMonochrome(key, provider)
        } finally {
            depth[0]--
        }
    }

    private fun getCompactOutBubbleColorSafe(provider: Theme.ResourcesProvider?): Int {
        val depth = resolvingDepth.get()!!
        depth[0]++
        return try {
            Theme.getCompactOutBubbleColor(provider)
        } finally {
            depth[0]--
        }
    }

    private fun opaqueOrFallback(color: Int, fallback: Int): Int {
        return if (Color.alpha(color) == 0) fallback else ColorUtils.setAlphaComponent(color, 255)
    }

    private fun adaptLightness(baseColor: Int, minL: Float, maxL: Float): Int {
        val hsl = hslScratch.get()!!
        ColorUtils.colorToHSL(ColorUtils.setAlphaComponent(baseColor, 255), hsl)
        hsl[2] = hsl[2].coerceIn(minL, maxL)
        return ColorUtils.HSLToColor(hsl)
    }

    private fun isDarkContext(resourcesProvider: Theme.ResourcesProvider?): Boolean {
        return resourcesProvider?.isDark ?: Theme.isCurrentThemeDark()
    }

    private fun fillPaletteArray(
        out: IntArray,
        base: Int,
        link: Int,
        button: Int,
        secondaryTint: Int,
        profileBg1: Int,
        profileBg2: Int,
        profileAccent: Int,
        storyRing1: Int,
        storyRing2: Int,
    ): IntArray {
        out[PAL_BASE] = base
        out[PAL_LINK] = link
        out[PAL_BUTTON] = button
        out[PAL_SECONDARY_TINT] = secondaryTint
        out[PAL_PROFILE_BG_1] = profileBg1
        out[PAL_PROFILE_BG_2] = profileBg2
        out[PAL_PROFILE_ACCENT] = profileAccent
        out[PAL_STORY_RING_1] = storyRing1
        out[PAL_STORY_RING_2] = storyRing2
        return out
    }

    private fun resolvePaletteInto(
        out: IntArray,
        provider: Theme.ResourcesProvider? = null,
        isDarkOverride: Boolean? = null,
    ): IntArray {
        val isDark = isDarkOverride ?: isDarkContext(provider)
        if (FenixConfig.monochromeCustomColorEnabled) {
            FenixNativeBridge.buildCustomPalette(FenixConfig.monochromeCustomColor, isDark, out)
            return out
        }

        val activeTheme = Theme.getActiveTheme()
        val themeName = activeTheme?.name
        if (provider == null || activeTheme == null || activeTheme.isDark == isDark) {
            when (themeName) {
                "Blue" -> return fillPaletteArray(
                    out,
                    0xFF5A6572.toInt(), 0xFF3E4A59.toInt(), 0xFF4F5B69.toInt(),
                    0xFF6B7683.toInt(), 0xFF6A7786.toInt(), 0xFF54606E.toInt(),
                    0xFF465260.toInt(), 0xFF586574.toInt(), 0xFF3D4754.toInt(),
                )
                "Day" -> return fillPaletteArray(
                    out,
                    0xFF52525B.toInt(), 0xFF27272A.toInt(), 0xFF3F3F46.toInt(),
                    0xFF71717A.toInt(), 0xFF71717A.toInt(), 0xFF52525B.toInt(),
                    0xFF3F3F46.toInt(), 0xFF52525B.toInt(), 0xFF27272A.toInt(),
                )
                "Arctic Blue" -> return fillPaletteArray(
                    out,
                    0xFF546472.toInt(), 0xFF344350.toInt(), 0xFF465664.toInt(),
                    0xFF687785.toInt(), 0xFF647585.toInt(), 0xFF4C5D6C.toInt(),
                    0xFF3E4E5C.toInt(), 0xFF526373.toInt(), 0xFF364553.toInt(),
                )
                "Dark Blue" -> return fillPaletteArray(
                    out,
                    0xFFB4C2D0.toInt(), 0xFFC8D5E2.toInt(), 0xFF8FA2B5.toInt(),
                    0xFF8C9EB0.toInt(), 0xFF364554.toInt(), 0xFF263340.toInt(),
                    0xFFB8C7D6.toInt(), 0xFFC8D5E2.toInt(), 0xFF8FA2B5.toInt(),
                )
                "Night" -> return fillPaletteArray(
                    out,
                    0xFFD4D4D8.toInt(), 0xFFE4E4E7.toInt(), 0xFFA1A1AA.toInt(),
                    0xFF9CA3AF.toInt(), 0xFF3F3F46.toInt(), 0xFF27272A.toInt(),
                    0xFFD4D4D8.toInt(), 0xFFE4E4E7.toInt(), 0xFFA1A1AA.toInt(),
                )
                "Monet Light" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    return fillPaletteArray(
                        out,
                        MonetUtils.getColor("n2_700"), MonetUtils.getColor("n1_800"), MonetUtils.getColor("n2_700"),
                        MonetUtils.getColor("n2_600"), MonetUtils.getColor("n2_500"), MonetUtils.getColor("n2_600"),
                        MonetUtils.getColor("n1_700"), MonetUtils.getColor("n2_600"), MonetUtils.getColor("n1_800"),
                    )
                }
                "Monet Dark" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    return fillPaletteArray(
                        out,
                        MonetUtils.getColor("n2_200"), MonetUtils.getColor("n1_100"), MonetUtils.getColor("n2_300"),
                        MonetUtils.getColor("n2_300"), MonetUtils.getColor("n2_800"), MonetUtils.getColor("n1_800"),
                        MonetUtils.getColor("n1_200"), MonetUtils.getColor("n1_200"), MonetUtils.getColor("n2_400"),
                    )
                }
                "Monet Black" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    return fillPaletteArray(
                        out,
                        MonetUtils.getColor("n1_100"), MonetUtils.getColor("n1_50"), MonetUtils.getColor("n2_200"),
                        MonetUtils.getColor("n2_300"), MonetUtils.getColor("n1_800"), MonetUtils.getColor("n1_900"),
                        MonetUtils.getColor("n1_100"), MonetUtils.getColor("n1_100"), MonetUtils.getColor("n2_300"),
                    )
                }
            }
        }

        val fallbackBg = if (isDark) 0xFF18191D.toInt() else 0xFFFFFFFF.toInt()
        val appBg = opaqueOrFallback(getRawColorSafe(Theme.key_windowBackgroundWhite, provider), fallbackBg)
        FenixNativeBridge.buildAdaptivePalette(appBg, out)
        return out
    }

    private fun resolveSurfaceStopsInto(
        stops: StopScratch,
        surface: Int,
        selected: Boolean,
        provider: Theme.ResourcesProvider?,
    ) {
        val fallbackBg = if (isDarkContext(provider)) 0xFF18191D.toInt() else 0xFFFFFFFF.toInt()
        val appBg = opaqueOrFallback(getRawColorSafe(Theme.key_windowBackgroundWhite, provider), fallbackBg)
        when (surface) {
            SURFACE_IN_BUBBLE -> {
                val primaryKey = if (selected) Theme.key_chat_inBubbleSelected else Theme.key_chat_inBubble
                var raw = getRawColorSafe(primaryKey, provider)
                if (Color.alpha(raw) == 0 && selected) {
                    raw = getRawColorSafe(Theme.key_chat_inBubble, provider)
                }
                stops.s0 = opaqueOrFallback(raw, appBg)
                stops.count = 1
            }
            SURFACE_OUT_BUBBLE -> {
                val isCompact = provider?.isCompactMode == true || (provider == null && SharedConfig.compactMode)
                if (isCompact) {
                    stops.s0 = opaqueOrFallback(getCompactOutBubbleColorSafe(provider), appBg)
                    stops.count = 1
                    return
                }
                val primaryKey = if (selected) Theme.key_chat_outBubbleSelected else Theme.key_chat_outBubble
                var raw = getRawColorSafe(primaryKey, provider)
                if (Color.alpha(raw) == 0 && selected) {
                    raw = getRawColorSafe(Theme.key_chat_outBubble, provider)
                }
                stops.s0 = opaqueOrFallback(raw, appBg)
                var cnt = 1
                val g1 = getRawColorSafe(Theme.key_chat_outBubbleGradient1, provider)
                if (g1 != 0 && Color.alpha(g1) > 0) {
                    stops.s1 = ColorUtils.setAlphaComponent(g1, 255)
                    cnt = 2
                    val g2 = getRawColorSafe(Theme.key_chat_outBubbleGradient2, provider)
                    if (g2 != 0 && Color.alpha(g2) > 0) {
                        stops.s2 = ColorUtils.setAlphaComponent(g2, 255)
                        cnt = 3
                    }
                    val g3 = getRawColorSafe(Theme.key_chat_outBubbleGradient3, provider)
                    if (g3 != 0 && Color.alpha(g3) > 0) {
                        if (cnt == 2) stops.s2 = ColorUtils.setAlphaComponent(g3, 255)
                        else stops.s3 = ColorUtils.setAlphaComponent(g3, 255)
                        cnt++
                    }
                }
                stops.count = cnt
            }
            else -> {
                stops.s0 = appBg
                stops.count = 1
            }
        }
    }

    private fun ensureContrast(
        rgbCandidate: Int,
        alpha: Int,
        stops: StopScratch,
        minContrastMilli: Int,
    ): Int {
        return FenixNativeBridge.ensureContrast(
            rgbCandidate,
            alpha,
            stops.s0,
            stops.s1,
            stops.s2,
            stops.s3,
            stops.count,
            minContrastMilli,
        )
    }

    @JvmStatic
    fun resolveBaseColor(resourcesProvider: Theme.ResourcesProvider? = null): Int {
        return resolvePaletteInto(paletteScratch.get()!!, resourcesProvider)[PAL_BASE]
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
        return resolvePaletteInto(paletteScratch.get()!!, isDarkOverride = isDark)[PAL_PROFILE_BG_1]
    }

    @JvmStatic
    fun getProfileBgColor2(isDark: Boolean): Int {
        return resolvePaletteInto(paletteScratch.get()!!, isDarkOverride = isDark)[PAL_PROFILE_BG_2]
    }

    @JvmStatic
    fun getProfileAccentColor(isDark: Boolean, slotIndex: Int): Int {
        val base = resolvePaletteInto(paletteScratch.get()!!, isDarkOverride = isDark)[PAL_PROFILE_ACCENT]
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
        val hsl = hslScratch.get()!!
        ColorUtils.colorToHSL(ColorUtils.setAlphaComponent(base, 255), hsl)
        hsl[2] = (hsl[2] + shift).coerceIn(minL, maxL)
        return ColorUtils.HSLToColor(hsl)
    }

    @JvmStatic
    fun getStoryRingColor1(isDark: Boolean): Int {
        return resolvePaletteInto(paletteScratch.get()!!, isDarkOverride = isDark)[PAL_STORY_RING_1]
    }

    @JvmStatic
    fun getStoryRingColor2(isDark: Boolean): Int {
        return resolvePaletteInto(paletteScratch.get()!!, isDarkOverride = isDark)[PAL_STORY_RING_2]
    }

    private fun computeDefaultSignature(): Long {
        val activeTheme = Theme.getActiveTheme()
        val themeHash = activeTheme?.name?.hashCode() ?: 0
        var flags = 0
        if (Theme.isCurrentThemeDark()) flags = flags or 1
        if (SharedConfig.compactMode) flags = flags or 2
        if (FenixConfig.monochromeCustomColorEnabled) flags = flags or 4
        if (FenixConfig.monochromeLinks) flags = flags or 8
        if (FenixConfig.monochromeButtons) flags = flags or 16
        if (FenixConfig.monochromeSecondaryText) flags = flags or 32
        if (FenixConfig.monochromeProfileBackground) flags = flags or 64
        if (FenixConfig.monochromeProfileAccent) flags = flags or 128
        if (FenixConfig.monochromeStoryRings) flags = flags or 256
        if (FenixConfig.monochromeOtherAccents) flags = flags or 512
        val lo = (version * 31 + flags) xor (themeHash * 16777619)
        val hi = if (FenixConfig.monochromeCustomColorEnabled) FenixConfig.monochromeCustomColor else 0
        return (hi.toLong() shl 32) or (lo.toLong() and 0xFFFF_FFFFL)
    }

    @JvmStatic
    fun transformColor(key: Int, originalColor: Int, provider: Theme.ResourcesProvider?): Int {
        if (!FenixConfig.monochromeUi || resolvingDepth.get()!![0] > 0) {
            return originalColor
        }
        val cat = getKeyMap().get(key, CAT_NONE)
        if (cat == CAT_NONE) {
            return originalColor
        }
        val alpha = Color.alpha(originalColor)
        if (alpha == 0) {
            return originalColor
        }

        // Fast O(1) lock-free thread-local cache path for default theme calls.
        val cacheKey = (key.toLong() shl 32) or (originalColor.toLong() and 0xFFFF_FFFFL)
        val table = if (provider == null) {
            val t = colorCache.get()!!
            val sig = computeDefaultSignature()
            if (t.signature != sig) {
                t.reset(sig)
            } else {
                val sentinel = originalColor xor Int.MIN_VALUE
                val cached = t.get(cacheKey, sentinel)
                if (cached != sentinel) {
                    return cached
                }
            }
            t
        } else {
            null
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
            table?.put(cacheKey, originalColor)
            return originalColor
        }

        val surface = getSurface(key)
        val isBubble = surface == SURFACE_IN_BUBBLE || surface == SURFACE_OUT_BUBBLE
        val palette = resolvePaletteInto(paletteScratch.get()!!, provider)
        val stops = stopScratch.get()!!

        val resolved = when (cat) {
            CAT_LINKS -> {
                resolveSurfaceStopsInto(stops, surface, isSelectedBubbleKey(key), provider)
                ensureContrast(palette[PAL_LINK], alpha, stops, if (isBubble) 4500 else 4200)
            }
            CAT_LINKS_ALPHA -> {
                resolveSurfaceStopsInto(stops, surface, isSelectedBubbleKey(key), provider)
                val linkRgb = ensureContrast(palette[PAL_LINK], 255, stops, if (isBubble) 4500 else 4200)
                val targetAlpha = if (isBubble) alpha.coerceIn(36, 72) else alpha.coerceAtMost(72)
                ColorUtils.setAlphaComponent(linkRgb, targetAlpha)
            }
            CAT_BUTTONS -> {
                resolveSurfaceStopsInto(stops, surface, isSelectedBubbleKey(key), provider)
                ensureContrast(palette[PAL_BUTTON], alpha, stops, 3000)
            }
            CAT_ON_BUTTON -> {
                if (key == Theme.key_chats_unreadCounterText || FenixConfig.monochromeButtons) {
                    ColorUtils.setAlphaComponent(getOnButtonColor(palette[PAL_BUTTON]), alpha)
                } else {
                    originalColor
                }
            }
            CAT_SECONDARY_TEXT -> {
                val blended = ColorUtils.blendARGB(
                    ColorUtils.setAlphaComponent(originalColor, 255),
                    ColorUtils.setAlphaComponent(palette[PAL_SECONDARY_TINT], 255),
                    0.42f,
                )
                resolveSurfaceStopsInto(stops, surface, isSelectedBubbleKey(key), provider)
                ensureContrast(blended, alpha, stops, if (isBubble) 3800 else 3600)
            }
            CAT_PROFILE_BG -> {
                val bg = if (key == Theme.key_avatar_backgroundActionBarBlue) {
                    palette[PAL_PROFILE_BG_2]
                } else {
                    palette[PAL_PROFILE_BG_1]
                }
                ColorUtils.setAlphaComponent(bg, alpha)
            }
            CAT_PROFILE_ACCENT -> {
                if (isBubble) {
                    resolveSurfaceStopsInto(stops, surface, isSelectedBubbleKey(key), provider)
                    ensureContrast(palette[PAL_PROFILE_ACCENT], alpha, stops, 4500)
                } else {
                    ColorUtils.setAlphaComponent(palette[PAL_PROFILE_ACCENT], alpha)
                }
            }
            CAT_STORY_RINGS -> {
                val ring = if (key == Theme.key_stories_circle2 ||
                    key == Theme.key_stories_circle_dialog2 ||
                    key == Theme.key_stories_circle_closeFriends2 ||
                    key == Theme.key_stories_circle_live2
                ) {
                    palette[PAL_STORY_RING_2]
                } else {
                    palette[PAL_STORY_RING_1]
                }
                ColorUtils.setAlphaComponent(ring, alpha)
            }
            CAT_OTHER_ACCENTS -> {
                val isReadCheckOrLinkLike = key == Theme.key_chats_sentReadCheck ||
                    key == Theme.key_chat_outSentCheckRead ||
                    key == Theme.key_chat_outSentCheckReadSelected ||
                    key == Theme.key_chat_compact_outCheck
                val candidate = if (isReadCheckOrLinkLike) palette[PAL_LINK] else palette[PAL_BUTTON]
                resolveSurfaceStopsInto(stops, surface, isSelectedBubbleKey(key), provider)
                ensureContrast(candidate, alpha, stops, if (isBubble) 4500 else 3000)
            }
            else -> originalColor
        }

        table?.put(cacheKey, resolved)
        return resolved
    }
}
