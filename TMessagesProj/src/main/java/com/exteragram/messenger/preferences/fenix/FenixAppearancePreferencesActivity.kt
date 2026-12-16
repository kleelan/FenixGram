/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.preferences.fenix

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import com.exteragram.messenger.fenix.FenixConfig
import com.exteragram.messenger.fenix.FenixMonochromeManager
import com.exteragram.messenger.preferences.BasePreferencesActivity
import com.exteragram.messenger.preferences.fenix.components.Md3AvatarShapesPreviewCell
import com.exteragram.messenger.preferences.fenix.components.Md3ChipFoldersPreviewCell
import com.exteragram.messenger.preferences.fenix.components.Md3UnifiedToolbarPreviewCell
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Cells.TextCheckCell2
import org.telegram.ui.Components.ColorPicker
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.util.ArrayList

class FenixAppearancePreferencesActivity : BasePreferencesActivity() {

    enum class FenixAppearanceItem {
        PREVIEW_TOOLBAR,
        MD3_BOTTOM_TOOLBAR,
        MD3_COMPACT_TOOLBAR,
        TAB_FOLDER_GAP,
        PREVIEW_CHIP_FOLDERS,
        MD3_CHIP_FOLDERS,
        MD3_AVATAR_SHAPES,
        PREVIEW_AVATAR_SHAPES,
        MD3_AVATAR_SHAPES_PROFILE_ONLY,
        MONOCHROME_UI,
        MONOCHROME_LINKS,
        MONOCHROME_BUTTONS,
        MONOCHROME_SECONDARY_TEXT,
        MONOCHROME_PROFILE_BG,
        MONOCHROME_PROFILE_ACCENT,
        MONOCHROME_STORY_RINGS,
        MONOCHROME_OTHER_ACCENTS,
        MONOCHROME_CUSTOM_COLOR,
        MONOCHROME_PICK_COLOR,
        RESTORE_EXTERA_NAMES;

        val id: Int = ordinal + 1
    }

    private var unifiedToolbarPreviewCell: Md3UnifiedToolbarPreviewCell? = null
    private var chipFoldersPreviewCell: Md3ChipFoldersPreviewCell? = null
    private var avatarShapesPreviewCell: Md3AvatarShapesPreviewCell? = null
    private var monochromeExpanded = false

    override fun getTitle(): String = getString(R.string.Appearance)

    override fun createView(context: Context): View {
        unifiedToolbarPreviewCell = Md3UnifiedToolbarPreviewCell(context)
        chipFoldersPreviewCell = Md3ChipFoldersPreviewCell(context)
        avatarShapesPreviewCell = Md3AvatarShapesPreviewCell(context) {
            parentLayout?.rebuildFragments(0)
        }
        return super.createView(context)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asHeader(getString(R.string.FenixMd3Expressive)))
        unifiedToolbarPreviewCell?.let {
            items.add(UItem.asCustom(FenixAppearanceItem.PREVIEW_TOOLBAR.id, it))
        }
        items.add(
            uCheck(
                FenixAppearanceItem.MD3_BOTTOM_TOOLBAR,
                getString(R.string.FenixMd3ExpressiveBottomToolbar),
                FenixConfig.md3ExpressiveToolbar,
                linkAlias = "fenixMd3Toolbar"
            )
        )
        items.add(
            uCheck(
                FenixAppearanceItem.MD3_COMPACT_TOOLBAR,
                getString(R.string.FenixMd3CompactToolbar),
                FenixConfig.md3CompactToolbar,
                linkAlias = "fenixMd3CompactToolbar"
            )
        )

        items.add(UItem.asSpace(FenixAppearanceItem.TAB_FOLDER_GAP.id, AndroidUtilities.dp(12f), 0))

        chipFoldersPreviewCell?.let {
            items.add(UItem.asCustom(FenixAppearanceItem.PREVIEW_CHIP_FOLDERS.id, it))
        }
        items.add(
            uCheck(
                FenixAppearanceItem.MD3_CHIP_FOLDERS,
                getString(R.string.FenixMd3ChipFolders),
                FenixConfig.md3ChipFolders,
                linkAlias = "fenixMd3ChipFolders"
            )
        )
        items.add(
            uCheck(
                FenixAppearanceItem.MD3_AVATAR_SHAPES,
                getString(R.string.FenixMd3AvatarShapes),
                FenixConfig.md3AvatarShapes,
                linkAlias = "fenixMd3AvatarShapes"
            )
        )
        if (FenixConfig.md3AvatarShapes) {
            avatarShapesPreviewCell?.let {
                items.add(UItem.asCustom(FenixAppearanceItem.PREVIEW_AVATAR_SHAPES.id, it))
            }
            items.add(
                uCheck(
                    FenixAppearanceItem.MD3_AVATAR_SHAPES_PROFILE_ONLY,
                    getString(R.string.FenixMd3AvatarShapesProfileOnly),
                    FenixConfig.md3AvatarShapesProfileOnly,
                    linkAlias = "fenixMd3AvatarShapesProfileOnly"
                )
            )
        }
        items.add(UItem.asShadow())

        items.add(UItem.asHeader(getString(R.string.General)))

        val monochromeEnabled = FenixConfig.monochromeUi
        val enabledSubCount = countEnabledMonochromeElements()
        val monochromeSwitchItem = UItem.asExteraExpandableSwitch(
            FenixAppearanceItem.MONOCHROME_UI.id,
            getString(R.string.FenixMonochromeUi),
            "${if (monochromeEnabled) enabledSubCount else 0}/7"
        ) { view ->
            onMonochromeSwitchToggle(view)
        }.apply {
            setChecked(monochromeEnabled)
            setCollapsed(!(monochromeEnabled && monochromeExpanded))
            setSearchable(this@FenixAppearancePreferencesActivity)
            setLinkAlias("fenixMonochromeUi", this@FenixAppearancePreferencesActivity)
        }
        items.add(monochromeSwitchItem)

        if (monochromeEnabled && monochromeExpanded) {
            items.add(
                UItem.asRoundCheckbox(FenixAppearanceItem.MONOCHROME_LINKS.id, getString(R.string.FenixMonochromeLinks))
                    .setChecked(FenixConfig.monochromeLinks)
                    .pad()
            )
            items.add(
                UItem.asRoundCheckbox(FenixAppearanceItem.MONOCHROME_BUTTONS.id, getString(R.string.FenixMonochromeButtons))
                    .setChecked(FenixConfig.monochromeButtons)
                    .pad()
            )
            items.add(
                UItem.asRoundCheckbox(FenixAppearanceItem.MONOCHROME_SECONDARY_TEXT.id, getString(R.string.FenixMonochromeSecondaryText))
                    .setChecked(FenixConfig.monochromeSecondaryText)
                    .pad()
            )
            items.add(
                UItem.asRoundCheckbox(FenixAppearanceItem.MONOCHROME_PROFILE_BG.id, getString(R.string.FenixMonochromeProfileBackground))
                    .setChecked(FenixConfig.monochromeProfileBackground)
                    .pad()
            )
            items.add(
                UItem.asRoundCheckbox(FenixAppearanceItem.MONOCHROME_PROFILE_ACCENT.id, getString(R.string.FenixMonochromeProfileAccent))
                    .setChecked(FenixConfig.monochromeProfileAccent)
                    .pad()
            )
            items.add(
                UItem.asRoundCheckbox(FenixAppearanceItem.MONOCHROME_STORY_RINGS.id, getString(R.string.FenixMonochromeStoryRings))
                    .setChecked(FenixConfig.monochromeStoryRings)
                    .pad()
            )
            items.add(
                UItem.asRoundCheckbox(FenixAppearanceItem.MONOCHROME_OTHER_ACCENTS.id, getString(R.string.FenixMonochromeOtherAccents))
                    .setChecked(FenixConfig.monochromeOtherAccents)
                    .pad()
            )
        }

        if (monochromeEnabled) {
            items.add(
                uCheck(
                    FenixAppearanceItem.MONOCHROME_CUSTOM_COLOR,
                    getString(R.string.FenixMonochromeCustomColor),
                    FenixConfig.monochromeCustomColorEnabled,
                    linkAlias = "fenixMonochromeCustomColor"
                )
            )
            if (FenixConfig.monochromeCustomColorEnabled) {
                val colorHex = String.format("#%06X", 0xFFFFFF and FenixConfig.monochromeCustomColor)
                items.add(
                    uButton(
                        FenixAppearanceItem.MONOCHROME_PICK_COLOR,
                        getString(R.string.FenixMonochromePickColor),
                        value = colorHex,
                        linkAlias = "fenixMonochromePickColor"
                    ).onBind { view ->
                        if (view !is TextCell) return@onBind
                        val swatchSize = AndroidUtilities.dp(22f)
                        val swatch = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setSize(swatchSize, swatchSize)
                            setColor(FenixConfig.monochromeCustomColor)
                            setStroke(
                                AndroidUtilities.dp(1f),
                                Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), 0.2f)
                            )
                        }
                        view.valueImageView.visibility = View.VISIBLE
                        view.valueImageView.setImageDrawable(swatch)
                        view.valueImageRight = (view.heightDp - 22) / 2
                    }
                )
            }
        }

        items.add(
            uCheck(
                FenixAppearanceItem.RESTORE_EXTERA_NAMES,
                getString(R.string.FenixRestoreExteraNames),
                FenixConfig.restoreExteraNames,
                linkAlias = "fenixRestoreExteraNames"
            )
        )
        items.add(UItem.asShadow())
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id <= 0 || item.id > FenixAppearanceItem.entries.size) return
        when (FenixAppearanceItem.entries[item.id - 1]) {
            FenixAppearanceItem.MD3_BOTTOM_TOOLBAR -> {
                toggleBooleanSettingAndRefresh(item) { enabled ->
                    FenixConfig.md3ExpressiveToolbar = enabled
                    if (enabled && FenixConfig.md3CompactToolbar) {
                        FenixConfig.md3CompactToolbar = false
                    }
                }
                unifiedToolbarPreviewCell?.syncMode()
                updatePreviewAnimations(true)
                parentLayout?.rebuildFragments(0)
            }
            FenixAppearanceItem.MD3_COMPACT_TOOLBAR -> {
                toggleBooleanSettingAndRefresh(item) { enabled ->
                    FenixConfig.md3CompactToolbar = enabled
                    if (enabled && FenixConfig.md3ExpressiveToolbar) {
                        FenixConfig.md3ExpressiveToolbar = false
                    }
                }
                unifiedToolbarPreviewCell?.syncMode()
                updatePreviewAnimations(true)
                parentLayout?.rebuildFragments(0)
            }
            FenixAppearanceItem.MD3_CHIP_FOLDERS -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.md3ChipFolders = it }
                chipFoldersPreviewCell?.syncMode()
                updatePreviewAnimations(true)
                parentLayout?.rebuildFragments(0)
            }
            FenixAppearanceItem.MD3_AVATAR_SHAPES -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.md3AvatarShapes = it }
                parentLayout?.rebuildFragments(0)
            }
            FenixAppearanceItem.MD3_AVATAR_SHAPES_PROFILE_ONLY -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.md3AvatarShapesProfileOnly = it }
                parentLayout?.rebuildFragments(0)
            }
            FenixAppearanceItem.MONOCHROME_UI -> {
                if (FenixConfig.monochromeUi) {
                    monochromeExpanded = !monochromeExpanded
                    item.setCollapsed(!monochromeExpanded)
                    listView.adapter?.update(true)
                } else {
                    FenixConfig.monochromeUi = true
                    monochromeExpanded = true
                    item.setChecked(true)
                    item.setCollapsed(false)
                    listView.adapter?.update(true)
                    FenixMonochromeManager.applyChanges(parentLayout)
                }
            }
            FenixAppearanceItem.MONOCHROME_LINKS -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeLinks = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_BUTTONS -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeButtons = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_SECONDARY_TEXT -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeSecondaryText = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_PROFILE_BG -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeProfileBackground = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_PROFILE_ACCENT -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeProfileAccent = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_STORY_RINGS -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeStoryRings = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_OTHER_ACCENTS -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeOtherAccents = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_CUSTOM_COLOR -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.monochromeCustomColorEnabled = it }
                FenixMonochromeManager.applyChanges(parentLayout)
            }
            FenixAppearanceItem.MONOCHROME_PICK_COLOR -> showCustomColorPickerDialog()
            FenixAppearanceItem.RESTORE_EXTERA_NAMES -> {
                toggleBooleanSettingAndRefresh(item) { FenixConfig.restoreExteraNames = it }
                notificationCenter.postNotificationName(NotificationCenter.reloadInterface)
                parentLayout?.rebuildFragments(0)
            }
            else -> Unit
        }
    }

    private fun onMonochromeSwitchToggle(view: View) {
        val newEnabled = !FenixConfig.monochromeUi
        FenixConfig.monochromeUi = newEnabled
        if (!newEnabled) {
            monochromeExpanded = false
        }
        val itemId = (view as? TextCheckCell2)?.id ?: FenixAppearanceItem.MONOCHROME_UI.id
        listView.findItemByItemId(itemId)?.apply {
            setChecked(newEnabled)
            setCollapsed(!(newEnabled && monochromeExpanded))
        }
        listView.adapter?.update(true)
        FenixMonochromeManager.applyChanges(parentLayout)
    }

    private fun countEnabledMonochromeElements(): Int {
        var count = 0
        if (FenixConfig.monochromeLinks) count++
        if (FenixConfig.monochromeButtons) count++
        if (FenixConfig.monochromeSecondaryText) count++
        if (FenixConfig.monochromeProfileBackground) count++
        if (FenixConfig.monochromeProfileAccent) count++
        if (FenixConfig.monochromeStoryRings) count++
        if (FenixConfig.monochromeOtherAccents) count++
        return count
    }

    private fun showCustomColorPickerDialog() {
        val activity = parentActivity ?: return
        var selectedColor = FenixConfig.monochromeCustomColor
        val container = FrameLayout(activity)
        val colorPicker = ColorPicker(activity, false, object : ColorPicker.ColorPickerDelegate {
            override fun setColor(color: Int, num: Int, applyNow: Boolean) {
                selectedColor = color
            }
        }).apply {
            setType(0, false, 1, 1, false, 0, false)
            setColor(selectedColor, 0)
        }
        container.addView(
            colorPicker,
            LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat())
        )
        val builder = AlertDialog.Builder(activity, resourceProvider)
        builder.setTitle(getString(R.string.FenixMonochromePickColor))
        builder.setView(container)
        builder.setPositiveButton(getString(R.string.Save)) { _, _ ->
            FenixConfig.monochromeCustomColor = colorPicker.color
            listView.adapter?.update(true)
            FenixMonochromeManager.applyChanges(parentLayout)
        }
        builder.setNegativeButton(getString(R.string.Cancel), null)
        showDialog(builder.create())
    }

    private fun updatePreviewAnimations(resumed: Boolean) {
        unifiedToolbarPreviewCell?.setAnimationsActive(resumed)
        chipFoldersPreviewCell?.setAnimationsActive(resumed)
    }

    override fun onResume() {
        super.onResume()
        updatePreviewAnimations(true)
    }

    override fun onPause() {
        updatePreviewAnimations(false)
        super.onPause()
    }

    override fun onFragmentDestroy() {
        updatePreviewAnimations(false)
        unifiedToolbarPreviewCell = null
        chipFoldersPreviewCell = null
        avatarShapesPreviewCell = null
        super.onFragmentDestroy()
    }
}
