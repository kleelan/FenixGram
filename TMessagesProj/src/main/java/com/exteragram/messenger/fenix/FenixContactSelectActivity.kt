/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ContactsController
import org.telegram.messenger.LocaleController.formatString
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.UserCell
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.Stories.recorder.ButtonWithCounterView

/**
 * MD3 ExteraGram screen for manually picking contacts to delete in bulk.
 */
class FenixContactSelectActivity : BaseFragment() {

    private companion object {
        const val ID_SEARCH = 1
        const val ID_SELECT_ALL = 2
    }

    private lateinit var listView: UniversalRecyclerView
    private lateinit var deleteButton: ButtonWithCounterView
    private val selectedUserIds = HashSet<Long>()
    private var searchQuery = ""

    override fun createView(context: Context): View {
        actionBar.apply {
            setBackButtonImage(R.drawable.ic_ab_back)
            setAllowOverlayTitle(true)
            setTitle(getString(R.string.FenixSelectContactsTitle))
            setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
                override fun onItemClick(id: Int) {
                    when (id) {
                        -1 -> finishFragment()
                        ID_SELECT_ALL -> toggleSelectAll()
                    }
                }
            })
            val menu = createMenu()
            menu.addItem(ID_SEARCH, R.drawable.outline_header_search)
                .setIsSearchField(true)
                .setActionBarMenuItemSearchListener(object : ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    override fun onSearchCollapse() {
                        searchQuery = ""
                        listView.adapter?.update(true)
                    }

                    override fun onTextChanged(editText: EditText) {
                        searchQuery = editText.text.toString().trim().lowercase()
                        listView.adapter?.update(true)
                    }
                })
            menu.addItem(ID_SELECT_ALL, R.drawable.msg_select)
        }

        val container = FrameLayout(context).apply {
            setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray))
        }

        listView = UniversalRecyclerView(this, ::fillItems, ::onClick, null).apply {
            setSections()
            adapter.setApplyBackground(false)
            setPadding(0, dp(4f), 0, dp(84f))
            clipToPadding = false
        }
        container.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        val bottomBar = FrameLayout(context).apply {
            setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray))
            setPadding(dp(16f), dp(8f), dp(16f), dp(14f))
        }
        deleteButton = ButtonWithCounterView(context, resourceProvider).apply {
            setRound()
            setColor(getThemedColor(Theme.key_text_RedBold))
            setOnClickListener { confirmAndDeleteSelected() }
        }
        bottomBar.addView(deleteButton, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48f))
        container.addView(bottomBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM))

        updateBottomButton()
        fragmentView = container
        return fragmentView
    }

    private fun getFilteredContacts(): List<TLRPC.User> {
        val snapshot = ArrayList(contactsController.contacts)
        val users = ArrayList<TLRPC.User>(snapshot.size)
        for (c in snapshot) {
            val u = messagesController.getUser(c.user_id) ?: continue
            if (UserObject.isUserSelf(u)) continue
            if (searchQuery.isNotEmpty()) {
                val name = UserObject.getUserName(u).lowercase()
                val username = (UserObject.getPublicUsername(u) ?: "").lowercase()
                if (!name.contains(searchQuery) && !username.contains(searchQuery)) {
                    continue
                }
            }
            users.add(u)
        }
        users.sortBy { UserObject.getUserName(it).lowercase() }
        return users
    }

    private fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val contacts = getFilteredContacts()
        for (user in contacts) {
            val status = if (user.mutual_contact) getString(R.string.FenixMutualBadge) else getString(R.string.FenixNonMutualBadge)
            items.add(
                SelectableUserFactory.of(user, status, selectedUserIds.contains(user.id))
            )
        }
    }

    private fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val user = item.`object` as? TLRPC.User ?: return
        val nowSelected = if (selectedUserIds.contains(user.id)) {
            selectedUserIds.remove(user.id)
            false
        } else {
            selectedUserIds.add(user.id)
            true
        }
        (view as? UserCell)?.setChecked(nowSelected, true)
        item.checked = nowSelected
        updateBottomButton()
    }

    private fun toggleSelectAll() {
        val visible = getFilteredContacts()
        val allVisibleSelected = visible.isNotEmpty() && visible.all { selectedUserIds.contains(it.id) }
        if (allVisibleSelected) {
            for (u in visible) selectedUserIds.remove(u.id)
        } else {
            for (u in visible) selectedUserIds.add(u.id)
        }
        listView.adapter?.update(true)
        updateBottomButton()
    }

    private fun updateBottomButton() {
        val count = selectedUserIds.size
        deleteButton.setText(formatString(R.string.FenixDeleteSelectedContacts, count), true)
        deleteButton.isEnabled = count > 0
        deleteButton.alpha = if (count > 0) 1f else 0.5f
    }

    private fun confirmAndDeleteSelected() {
        val activity = parentActivity ?: return
        if (selectedUserIds.isEmpty()) return
        val users = ArrayList<TLRPC.User>(selectedUserIds.size)
        for (id in selectedUserIds) {
            messagesController.getUser(id)?.let { users.add(it) }
        }
        if (users.isEmpty()) return

        val dialog = AlertDialog.Builder(activity, resourceProvider)
            .setTitle(getString(R.string.FenixContactCleanupConfirmTitle))
            .setMessage(formatString(R.string.FenixContactCleanupConfirmMessage, users.size))
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(R.string.Delete)) { _, _ ->
                ContactsController.getInstance(currentAccount)
                    .deleteContactsUndoable(activity, this, users)
                finishFragment()
            }
            .create()
        showDialog(dialog)
        dialog.redPositive()
    }

    private class SelectableUserFactory : UItem.UItemFactory<UserCell>() {
        override fun createView(
            context: Context,
            listView: org.telegram.ui.Components.RecyclerListView?,
            currentAccount: Int,
            classGuid: Int,
            resourcesProvider: Theme.ResourcesProvider?,
        ): UserCell = UserCell(context, 12, 2, false, resourcesProvider)

        override fun bindView(
            view: View,
            item: UItem,
            divider: Boolean,
            adapter: UniversalAdapter?,
            listView: UniversalRecyclerView?,
        ) {
            val cell = view as UserCell
            val user = item.`object` as? TLRPC.User ?: return
            cell.setData(user, null, item.subtext, 0, divider)
            cell.setChecked(item.checked, false)
        }

        override fun equals(a: UItem, b: UItem): Boolean = a.dialogId == b.dialogId

        override fun contentsEquals(a: UItem, b: UItem): Boolean =
            a.dialogId == b.dialogId && a.checked == b.checked && a.subtext == b.subtext

        companion object {
            init {
                setup(SelectableUserFactory())
            }

            fun of(user: TLRPC.User, status: CharSequence, checked: Boolean): UItem =
                UItem.ofFactory(SelectableUserFactory::class.java).apply {
                    this.dialogId = user.id
                    this.`object` = user
                    this.subtext = status
                    this.checked = checked
                }
        }
    }
}
