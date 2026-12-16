/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import android.content.Context
import android.view.View
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ContactsController
import org.telegram.messenger.LocaleController.formatPluralString
import org.telegram.messenger.LocaleController.formatString
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView

/**
 * ExteraGram MD3 styled BottomSheet allowing users to choose how to clean up their Telegram contacts:
 * All Contacts, All Non-Mutual Contacts, or Select Contacts Manually.
 */
class FenixContactCleanupSheet(
    private val parentFragment: BaseFragment,
) : BottomSheet(parentFragment.parentActivity, false, parentFragment.resourceProvider) {

    private companion object {
        const val ID_ALL = 1
        const val ID_NON_MUTUAL = 2
        const val ID_MANUAL = 3
    }

    init {
        val context: Context = parentFragment.parentActivity
        fixNavigationBar(getThemedColor(Theme.key_dialogBackground))

        val listView = UniversalRecyclerView(
            context,
            parentFragment.currentAccount,
            parentFragment.classGuid,
            false,
            ::fillItems,
            ::onItemClick,
            null,
            resourcesProvider
        ).apply {
            setSections()
            adapter.setApplyBackground(false)
            setPadding(0, dp(8f), 0, dp(12f))
            clipToPadding = false
        }

        setCustomView(listView)
        setTitle(getString(R.string.FenixContactCleanupTitle), true)
        listView.layoutParams = LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat())
    }

    private fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val allContacts = collectContacts(nonMutualOnly = false)
        val nonMutualContacts = collectContacts(nonMutualOnly = true)

        items.add(
            UItem.asButton(
                ID_ALL,
                R.drawable.msg_contacts,
                getString(R.string.FenixContactCleanupAll),
                formatPluralString("FenixContactCleanupCount", allContacts.size)
            ).red()
        )
        items.add(
            UItem.asButton(
                ID_NON_MUTUAL,
                R.drawable.msg_contact_add,
                getString(R.string.FenixContactCleanupNonMutual),
                formatPluralString("FenixContactCleanupCount", nonMutualContacts.size)
            ).red()
        )
        items.add(
            UItem.asButton(
                ID_MANUAL,
                R.drawable.msg_list,
                getString(R.string.FenixContactCleanupManual)
            )
        )
    }

    private fun onItemClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ID_ALL -> confirmDelete(collectContacts(nonMutualOnly = false))
            ID_MANUAL -> {
                dismiss()
                parentFragment.presentFragment(FenixContactSelectActivity())
            }
            ID_NON_MUTUAL -> confirmDelete(collectContacts(nonMutualOnly = true))
        }
    }

    private fun collectContacts(nonMutualOnly: Boolean): ArrayList<TLRPC.User> {
        val contactsController = ContactsController.getInstance(currentAccount)
        val messagesController = MessagesController.getInstance(currentAccount)
        val snapshot = ArrayList(contactsController.contacts)
        val result = ArrayList<TLRPC.User>(snapshot.size)
        for (c in snapshot) {
            val user = messagesController.getUser(c.user_id) ?: continue
            if (UserObject.isUserSelf(user)) continue
            if (nonMutualOnly && user.mutual_contact) continue
            result.add(user)
        }
        return result
    }

    private fun confirmDelete(users: ArrayList<TLRPC.User>) {
        val activity = parentFragment.parentActivity ?: return
        if (users.isEmpty()) {
            dismiss()
            BulletinFactory.of(parentFragment).createSimpleBulletin(R.raw.info, getString(R.string.FenixNoContactsToClean)).show()
            return
        }
        val dialog = AlertDialog.Builder(activity, resourcesProvider)
            .setTitle(getString(R.string.FenixContactCleanupConfirmTitle))
            .setMessage(formatString(R.string.FenixContactCleanupConfirmMessage, users.size))
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(R.string.Delete)) { _, _ ->
                dismiss()
                ContactsController.getInstance(currentAccount)
                    .deleteContactsUndoable(activity, parentFragment, users)
            }
            .create()
        parentFragment.showDialog(dialog)
        dialog.redPositive()
    }
}
